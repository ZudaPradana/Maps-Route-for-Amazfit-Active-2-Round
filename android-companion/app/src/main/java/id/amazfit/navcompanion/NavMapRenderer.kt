package id.amazfit.navcompanion

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.util.LruCache
import org.osmdroid.util.GeoPoint
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.*

object NavMapRenderer {

    private const val WIDTH = 360
    private const val HEIGHT = 360
    private const val TILE_SIZE = 256
    private const val USER_AGENT = "AmazfitNav/3.1 (+https://github.com/just-era/amazfit-balance2-nav)"
    const val MAX_CACHE_MB = 50
    private const val MAX_CACHE_BYTES = MAX_CACHE_MB * 1024L * 1024L
    private const val PRUNE_EVERY_WRITES = 30

    @Volatile private var cacheDir: File? = null
    private val tileCache = object : LruCache<String, Bitmap>(72) {}
    private val cancelDownload = AtomicBoolean(false)
    private val networkPermits = Semaphore(6, true)
    private val osmBlockedUntilMs = AtomicLong(0L)
    private val cartoHosts = arrayOf("a", "b", "c", "d")
    private val loadedTilesCount = AtomicInteger(0)
    private val writesSincePrune = AtomicInteger(0)
    @Volatile private var lastFetchError: String = ""

    fun init(context: Context) {
        val dir = File(context.filesDir, "offline_tiles")
        if (!dir.exists()) dir.mkdirs()
        cacheDir = dir
    }

    fun getLoadedTileCount(): Int = loadedTilesCount.get()

    fun getLastFetchError(): String = lastFetchError

    private fun isValidImage(bytes: ByteArray?): Boolean {
        if (bytes == null || bytes.size < 100) return false
        val isPng = bytes[0] == 0x89.toByte() &&
            bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() &&
            bytes[3] == 0x47.toByte()
        val isJpeg = bytes[0] == 0xFF.toByte() &&
            bytes[1] == 0xD8.toByte() &&
            bytes[2] == 0xFF.toByte()
        return isPng || isJpeg
    }

    fun createDarkMapColorFilter(): ColorMatrixColorFilter {
        // Android Auto AMOLED dark style: deep navy-black land, calm thin muted-gray road outlines
        val invert = ColorMatrix(
            floatArrayOf(
                -0.84f, 0f, 0f, 0f, 224f,
                0f, -0.84f, 0f, 0f, 228f,
                0f, 0f, -0.80f, 0f, 238f,
                0f, 0f, 0f, 1f, 0f
            )
        )
        val desaturate = ColorMatrix().apply { setSaturation(0.22f) }
        invert.postConcat(desaturate)
        return ColorMatrixColorFilter(invert)
    }

    private fun latLonToWorldPx(lat: Double, lon: Double, zoom: Int): Pair<Double, Double> {
        val n = (1 shl zoom).toDouble()
        val x = (lon + 180.0) / 360.0 * n * TILE_SIZE
        val latRad = Math.toRadians(lat.coerceIn(-85.0511, 85.0511))
        val y = (1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) / 2.0 * n * TILE_SIZE
        return x to y
    }

    fun latLonToTile(lat: Double, lon: Double, zoom: Int): Pair<Int, Int> {
        val (wx, wy) = latLonToWorldPx(lat, lon, zoom)
        return floor(wx / TILE_SIZE).toInt() to floor(wy / TILE_SIZE).toInt()
    }

    private fun tileDiskFile(z: Int, x: Int, y: Int): File? {
        val root = cacheDir ?: return null
        return File(root, "$z/$x/$y.png")
    }

    private fun fetchTileFromUrl(urlStr: String, isPrimaryOsm: Boolean): ByteArray? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "image/png,image/jpeg,image/*;q=0.9,*/*;q=0.8")
                connectTimeout = 4500
                readTimeout = 6000
            }
            val code = conn.responseCode
            if (code in 200..299) {
                val bytes = conn.inputStream.use { it.readBytes() }
                if (isValidImage(bytes)) {
                    lastFetchError = ""
                    bytes
                } else {
                    lastFetchError = "Invalid image (${bytes.size}B)"
                    null
                }
            } else {
                lastFetchError = "HTTP $code"
                if (isPrimaryOsm && (code == 403 || code == 429 || code == 418)) {
                    osmBlockedUntilMs.set(System.currentTimeMillis() + 5 * 60_000L)
                }
                null
            }
        } catch (e: Exception) {
            lastFetchError = e.javaClass.simpleName + ": " + (e.message?.take(40) ?: "")
            null
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Reads tile bytes from persistent disk cache first; if missing, fetches from 4 public mirrors and caches on disk.
     * Shared directly in-process by BOTH the phone map (SharedTileModuleProvider) and the Watch map renderer!
     */
    fun getOrFetchTileBytes(z: Int, x: Int, y: Int, allowNetwork: Boolean = true): ByteArray? {
        val maxTile = 1 shl z
        if (y < 0 || y >= maxTile) return null
        val wrappedX = ((x % maxTile) + maxTile) % maxTile

        val file = tileDiskFile(z, wrappedX, y)
        if (file != null && file.exists() && file.length() > 100) {
            try {
                val cached = file.readBytes()
                if (isValidImage(cached)) {
                    // Refresh timestamp for LRU eviction
                    try { file.setLastModified(System.currentTimeMillis()) } catch (_: Exception) {}
                    loadedTilesCount.incrementAndGet()
                    return cached
                }
                file.delete()
            } catch (_: Exception) {
            }
        }

        if (!allowNetwork) return null

        val cartoSub = cartoHosts[(wrappedX + y) and 3]
        val now = System.currentTimeMillis()
        val candidates = mutableListOf<Pair<String, Boolean>>()
        if (now >= osmBlockedUntilMs.get()) {
            candidates.add("https://tile.openstreetmap.org/$z/$wrappedX/$y.png" to true)
        }
        candidates.add("https://$cartoSub.basemaps.cartocdn.com/rastertiles/voyager/$z/$wrappedX/$y.png" to false)
        candidates.add("https://tile.openstreetmap.de/$z/$wrappedX/$y.png" to false)
        candidates.add("https://server.arcgisonline.com/ArcGIS/rest/services/World_Street_Map/MapServer/tile/$z/$y/$wrappedX" to false)

        var acquired = false
        return try {
            networkPermits.acquire()
            acquired = true
            for ((urlStr, isOsm) in candidates) {
                val bytes = fetchTileFromUrl(urlStr, isOsm)
                if (bytes != null) {
                    if (file != null) {
                        try {
                            file.parentFile?.mkdirs()
                            file.writeBytes(bytes)
                            if (writesSincePrune.incrementAndGet() >= PRUNE_EVERY_WRITES) {
                                writesSincePrune.set(0)
                                pruneCacheIfNeeded()
                            }
                        } catch (_: Exception) {
                        }
                    }
                    loadedTilesCount.incrementAndGet()
                    return bytes
                }
            }
            null
        } catch (e: Exception) {
            lastFetchError = e.javaClass.simpleName
            null
        } finally {
            if (acquired) networkPermits.release()
        }
    }

    private fun fetchTileBitmap(z: Int, x: Int, y: Int): Bitmap? {
        val maxTile = 1 shl z
        if (y < 0 || y >= maxTile) return null
        val wrappedX = ((x % maxTile) + maxTile) % maxTile
        val key = "$z/$wrappedX/$y"

        synchronized(tileCache) {
            tileCache.get(key)?.let { return it }
        }

        val bytes = getOrFetchTileBytes(z, wrappedX, y, allowNetwork = true) ?: return null
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        synchronized(tileCache) { tileCache.put(key, bmp) }
        return bmp
    }

    /**
     * Downloads offline map tiles for a radius around a center point (zooms 14..16)
     * or along a route geometry (zooms 15..16).
     */
    fun downloadOfflineArea(
        center: GeoPoint,
        radiusKm: Double = 3.5,
        zooms: List<Int> = listOf(14, 15, 16),
        onProgress: (done: Int, total: Int) -> Unit
    ): Pair<Int, Int> {
        cancelDownload.set(false)
        val latDelta = radiusKm / 111.0
        val lonDelta = radiusKm / (111.0 * cos(Math.toRadians(center.latitude)).coerceAtLeast(0.2))
        val tiles = LinkedHashSet<Triple<Int, Int, Int>>()

        for (z in zooms) {
            val (xMin, yMax) = latLonToTile(center.latitude - latDelta, center.longitude - lonDelta, z)
            val (xMax, yMin) = latLonToTile(center.latitude + latDelta, center.longitude + lonDelta, z)
            for (tx in min(xMin, xMax)..max(xMin, xMax)) {
                for (ty in min(yMin, yMax)..max(yMin, yMax)) {
                    tiles.add(Triple(z, tx, ty))
                }
            }
        }
        return downloadTileSet(tiles.toList(), onProgress)
    }

    fun downloadOfflineRoute(
        route: List<GeoPoint>,
        zooms: List<Int> = listOf(15, 16),
        onProgress: (done: Int, total: Int) -> Unit
    ): Pair<Int, Int> {
        cancelDownload.set(false)
        val tiles = LinkedHashSet<Triple<Int, Int, Int>>()
        val step = max(1, route.size / 120)
        for (i in route.indices step step) {
            val pt = route[i]
            for (z in zooms) {
                val (cx, cy) = latLonToTile(pt.latitude, pt.longitude, z)
                for (dx in -1..1) {
                    for (dy in -1..1) {
                        tiles.add(Triple(z, cx + dx, cy + dy))
                    }
                }
            }
        }
        return downloadTileSet(tiles.toList().take(320), onProgress)
    }

    private fun downloadTileSet(
        tiles: List<Triple<Int, Int, Int>>,
        onProgress: (done: Int, total: Int) -> Unit
    ): Pair<Int, Int> {
        val total = tiles.size
        var done = 0
        var ok = 0
        onProgress(0, total)
        for ((z, x, y) in tiles) {
            if (cancelDownload.get()) break
            val file = tileDiskFile(z, x, y)
            val existed = file != null && file.exists() && file.length() > 100
            val bytes = getOrFetchTileBytes(z, x, y, allowNetwork = true)
            if (bytes != null) ok++
            done++
            onProgress(done, total)
            if (!existed) {
                // Be polite to public OSM tile servers
                try { Thread.sleep(70L) } catch (_: Exception) {}
            }
        }
        return ok to total
    }

    fun cancelOfflineDownload() {
        cancelDownload.set(true)
    }

    fun getOfflineCacheStats(): Pair<Int, Double> {
        val root = cacheDir ?: return 0 to 0.0
        var count = 0
        var bytes = 0L
        root.walkTopDown().forEach { f ->
            if (f.isFile && f.name.endsWith(".png")) {
                count++
                bytes += f.length()
            }
        }
        return count to (bytes / (1024.0 * 1024.0))
    }

    fun clearOfflineCache() {
        synchronized(tileCache) { tileCache.evictAll() }
        cacheDir?.deleteRecursively()
        cacheDir?.mkdirs()
    }

    /**
     * Automatically evicts the oldest-used tile files whenever disk cache exceeds MAX_CACHE_BYTES (50 MB).
     * Prevents storage from filling up even during 200+ km rides.
     */
    fun pruneCacheIfNeeded() {
        val root = cacheDir ?: return
        try {
            val files = root.walkTopDown().filter { it.isFile && it.name.endsWith(".png") }.toList()
            var totalBytes = files.sumOf { it.length() }
            if (totalBytes <= MAX_CACHE_BYTES) return

            val targetBytes = (MAX_CACHE_BYTES * 0.85).toLong()
            val sortedOldestFirst = files.sortedBy { it.lastModified() }
            for (f in sortedOldestFirst) {
                if (totalBytes <= targetBytes) break
                val len = f.length()
                if (f.delete()) {
                    totalBytes -= len
                }
            }
        } catch (_: Exception) {
        }
    }

    private const val MAX_NATIVE_TILE_ZOOM = 19
    private const val MAX_ZOOM = 20

    /**
     * Draws a tile at targetZ directly if available, or cleanly overzooms the matching
     * quadrant from a parent tile (z=19/18/17) so zoom 19x-20x never turns blank.
     */
    private fun drawTileOrOverzoom(
        canvas: Canvas,
        targetZ: Int,
        tx: Int,
        ty: Int,
        drawX: Float,
        drawY: Float,
        tilePaint: Paint
    ) {
        val maxTile = 1 shl targetZ
        if (ty < 0 || ty >= maxTile) return
        val wrappedX = ((tx % maxTile) + maxTile) % maxTile

        val startZ = min(targetZ, MAX_NATIVE_TILE_ZOOM)
        val minFallbackZ = max(16, startZ - 2)
        for (candidateZ in startZ downTo minFallbackZ) {
            val diff = targetZ - candidateZ
            val scale = 1 shl diff
            val srcTileX = wrappedX shr diff
            val srcTileY = ty shr diff
            val bmp = fetchTileBitmap(candidateZ, srcTileX, srcTileY) ?: continue
            if (diff == 0) {
                canvas.drawBitmap(bmp, drawX, drawY, tilePaint)
            } else {
                val subX = wrappedX and (scale - 1)
                val subY = ty and (scale - 1)
                val srcW = bmp.width / scale
                val srcH = bmp.height / scale
                val srcRect = Rect(subX * srcW, subY * srcH, (subX + 1) * srcW, (subY + 1) * srcH)
                val dstRect = RectF(drawX, drawY, drawX + TILE_SIZE, drawY + TILE_SIZE)
                canvas.drawBitmap(bmp, srcRect, dstRect, tilePaint)
            }
            return
        }
    }

    fun renderMapPng(
        userPos: GeoPoint,
        headingDeg: Double,
        route: List<GeoPoint>?,
        zoom: Int = 18,
        darkMode: Boolean = true,
        maneuver: String = "",
        distanceToTurn: Int = 0
    ): ByteArray? {
        return try {
            val z = zoom.coerceIn(16, MAX_ZOOM)
            val bmp = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.drawColor(if (darkMode) Color.parseColor("#0A0F18") else Color.parseColor("#E8ECEF"))

            val cx = WIDTH / 2f
            val cy = HEIGHT * 0.67f
            val (userWorldX, userWorldY) = latLonToWorldPx(userPos.latitude, userPos.longitude, z)

            val centerTileX = floor(userWorldX / TILE_SIZE).toInt()
            val centerTileY = floor(userWorldY / TILE_SIZE).toInt()

            canvas.save()
            canvas.rotate(-headingDeg.toFloat(), cx, cy)

            val tilePaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
                if (darkMode) colorFilter = createDarkMapColorFilter()
            }
            for (dx in -1..1) {
                for (dy in -1..1) {
                    val tx = centerTileX + dx
                    val ty = centerTileY + dy
                    val drawX = (tx * TILE_SIZE - userWorldX).toFloat() + cx
                    val drawY = (ty * TILE_SIZE - userWorldY).toFloat() + cy
                    drawTileOrOverzoom(canvas, z, tx, ty, drawX, drawY, tilePaint)
                }
            }

            if (!route.isNullOrEmpty() && route.size >= 2) {
                val path = Path()
                var started = false
                for (pt in route) {
                    val (wx, wy) = latLonToWorldPx(pt.latitude, pt.longitude, z)
                    val sx = (wx - userWorldX).toFloat() + cx
                    val sy = (wy - userWorldY).toFloat() + cy
                    if (abs(sx - cx) > 750f || abs(sy - cy) > 750f) {
                        if (started) {
                            path.lineTo(sx, sy)
                            started = false
                        }
                        continue
                    }
                    if (!started) {
                        path.moveTo(sx, sy)
                        started = true
                    } else {
                        path.lineTo(sx, sy)
                    }
                }

                val casingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    color = if (darkMode) Color.parseColor("#003A70") else Color.parseColor("#0B2545")
                    strokeWidth = 16f
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                }
                val routePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    color = if (darkMode) Color.parseColor("#009EFF") else Color.parseColor("#1A73E8")
                    strokeWidth = 10f
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                }
                canvas.drawPath(path, casingPaint)
                canvas.drawPath(path, routePaint)
            }

            canvas.restore()

            // Google Maps Sync mode: draw bold glowing cyan directional path on top of the road map
            if (route.isNullOrEmpty() && maneuver.isNotBlank() && maneuver != "idle") {
                drawBoldManeuverGuide(canvas, cx, cy, maneuver, distanceToTurn, darkMode)
            }

            // Android Auto style blue oval puck with crisp white directional arrow
            val puckPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = Color.parseColor("#1A73E8")
            }
            val puckRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                color = Color.parseColor("#66B8FF")
                strokeWidth = 2.5f
            }
            val arrowFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = Color.WHITE
            }
            canvas.drawOval(cx - 22f, cy - 15f, cx + 22f, cy + 15f, puckPaint)
            canvas.drawOval(cx - 22f, cy - 15f, cx + 22f, cy + 15f, puckRing)

            val arrow = Path().apply {
                moveTo(cx, cy - 11f)
                lineTo(cx + 9f, cy + 9f)
                lineTo(cx, cy + 4f)
                lineTo(cx - 9f, cy + 9f)
                close()
            }
            canvas.drawPath(arrow, arrowFill)

            val baos = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.PNG, 85, baos)
            bmp.recycle()
            baos.toByteArray()
        } catch (_: Exception) {
            null
        }
    }

    private fun drawBoldManeuverGuide(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        maneuver: String,
        distanceToTurn: Int,
        darkMode: Boolean
    ) {
        val casingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = if (darkMode) Color.parseColor("#003B5C") else Color.parseColor("#0B2545")
            strokeWidth = 18f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = if (darkMode) Color.parseColor("#009EFF") else Color.parseColor("#1A73E8")
            strokeWidth = 11f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val arrowFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = if (darkMode) Color.parseColor("#009EFF") else Color.parseColor("#1A73E8")
        }

        // Visual stem shrinks as the rider gets closer to the turn
        val d = distanceToTurn.coerceIn(0, 350)
        val stemLen = when {
            d <= 30 -> 36f
            d >= 220 -> 92f
            else -> 36f + ((d - 30f) / 190f) * 56f
        }
        val turnY = cy - stemLen

        val path = Path()
        var tipX = cx
        var tipY = cy - 122f
        var tipAngleDeg = -90.0 // pointing up

        when (maneuver) {
            "turn-left" -> {
                path.moveTo(cx, cy)
                path.lineTo(cx, turnY)
                path.lineTo(cx - 66f, turnY)
                tipX = cx - 72f
                tipY = turnY
                tipAngleDeg = 180.0
            }
            "turn-right" -> {
                path.moveTo(cx, cy)
                path.lineTo(cx, turnY)
                path.lineTo(cx + 66f, turnY)
                tipX = cx + 72f
                tipY = turnY
                tipAngleDeg = 0.0
            }
            "slight-left" -> {
                path.moveTo(cx, cy)
                path.lineTo(cx, cy - stemLen * 0.6f)
                path.lineTo(cx - 50f, cy - stemLen * 0.6f - 50f)
                tipX = cx - 54f
                tipY = cy - stemLen * 0.6f - 54f
                tipAngleDeg = -135.0
            }
            "slight-right" -> {
                path.moveTo(cx, cy)
                path.lineTo(cx, cy - stemLen * 0.6f)
                path.lineTo(cx + 50f, cy - stemLen * 0.6f - 50f)
                tipX = cx + 54f
                tipY = cy - stemLen * 0.6f - 54f
                tipAngleDeg = -45.0
            }
            "sharp-left" -> {
                path.moveTo(cx, cy)
                path.lineTo(cx, turnY)
                path.lineTo(cx - 48f, turnY + 48f)
                tipX = cx - 52f
                tipY = turnY + 52f
                tipAngleDeg = 135.0
            }
            "sharp-right" -> {
                path.moveTo(cx, cy)
                path.lineTo(cx, turnY)
                path.lineTo(cx + 48f, turnY + 48f)
                tipX = cx + 52f
                tipY = turnY + 52f
                tipAngleDeg = 45.0
            }
            "uturn" -> {
                path.moveTo(cx, cy)
                path.lineTo(cx, turnY)
                path.lineTo(cx - 42f, turnY)
                path.lineTo(cx - 42f, turnY + 58f)
                tipX = cx - 42f
                tipY = turnY + 64f
                tipAngleDeg = 90.0
            }
            "roundabout" -> {
                path.moveTo(cx, cy)
                path.lineTo(cx, turnY + 26f)
                canvas.drawCircle(cx, turnY, 22f, casingPaint)
                canvas.drawCircle(cx, turnY, 22f, guidePaint)
                val outPath = Path().apply {
                    moveTo(cx, turnY - 22f)
                    lineTo(cx, turnY - 56f)
                }
                canvas.drawPath(outPath, casingPaint)
                canvas.drawPath(outPath, guidePaint)
                tipX = cx
                tipY = turnY - 62f
                tipAngleDeg = -90.0
            }
            "arrive" -> {
                val endY = cy - 72f
                path.moveTo(cx, cy)
                path.lineTo(cx, endY)
                canvas.drawPath(path, casingPaint)
                canvas.drawPath(path, guidePaint)
                val outerDot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    color = Color.parseColor("#FFC107")
                }
                val innerDot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    color = Color.parseColor("#00E676")
                }
                canvas.drawCircle(cx, endY, 14f, outerDot)
                canvas.drawCircle(cx, endY, 7f, innerDot)
                return
            }
            else -> {
                // straight
                path.moveTo(cx, cy)
                path.lineTo(cx, cy - 116f)
                tipX = cx
                tipY = cy - 122f
                tipAngleDeg = -90.0
            }
        }

        if (!path.isEmpty) {
            canvas.drawPath(path, casingPaint)
            canvas.drawPath(path, guidePaint)
        }

        // Crisp arrowhead pointing in the next road direction
        val rad = Math.toRadians(tipAngleDeg)
        val backLeft = rad + Math.toRadians(145.0)
        val backRight = rad - Math.toRadians(145.0)
        val headLen = 22f
        val head = Path().apply {
            moveTo(tipX, tipY)
            lineTo((tipX + cos(backLeft) * headLen).toFloat(), (tipY + sin(backLeft) * headLen).toFloat())
            lineTo((tipX + cos(backRight) * headLen).toFloat(), (tipY + sin(backRight) * headLen).toFloat())
            close()
        }
        canvas.drawPath(head, casingPaint.apply { style = Paint.Style.FILL_AND_STROKE; strokeWidth = 5f })
        canvas.drawPath(head, arrowFill)
    }
}
