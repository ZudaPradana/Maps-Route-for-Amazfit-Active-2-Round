package id.amazfit.navcompanion

import org.osmdroid.util.GeoPoint
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.util.regex.Pattern

data class SharedLocationResult(
    val point: GeoPoint? = null,
    val label: String = "",
    val searchQuery: String = ""
)

/**
 * Extracts exact destination coordinates (lat/lon) from Google Maps share links
 * (maps.app.goo.gl, goo.gl/maps, google.com/maps, geo: URIs, or plain lat,lon).
 */
object GoogleMapsLinkParser {

    private val URL_PATTERN: Pattern = Pattern.compile("""https?://\S+""")
    private val DIRECT_COORD_PATTERN: Pattern = Pattern.compile("""(-?\d{1,2}\.\d{3,})\s*,\s*(-?\d{1,3}\.\d{3,})""")
    private val BANG_COORD_PATTERN: Pattern = Pattern.compile("""!3d(-?\d{1,2}\.\d{3,})!4d(-?\d{1,3}\.\d{3,})""")
    private val AT_COORD_PATTERN: Pattern = Pattern.compile("""@(-?\d{1,2}\.\d{3,}),(-?\d{1,3}\.\d{3,})""")
    private val QUERY_COORD_PATTERN: Pattern = Pattern.compile("""(?:[?&](?:q|destination|ll|daddr)=)(-?\d{1,2}\.\d{3,}),(-?\d{1,3}\.\d{3,})""")
    private val PLACE_NAME_PATTERN: Pattern = Pattern.compile("""/maps/place/([^/@?]+)""")

    fun resolveSharedText(rawInput: String): SharedLocationResult? {
        val raw = rawInput.trim()
        if (raw.isEmpty()) return null

        // 1. geo: URI (e.g. geo:-6.2146,106.8451?q=-6.2146,106.8451(Label))
        if (raw.startsWith("geo:", ignoreCase = true)) {
            return parseGeoUri(raw)
        }

        // 2. Direct coordinate pair inside text
        val urlMatcher = URL_PATTERN.matcher(raw)
        if (urlMatcher.find()) {
            val url = urlMatcher.group(0)?.trimEnd('.', ',', ')', ']') ?: return null
            val textBeforeUrl = raw.substringBefore(url).trim().trimEnd('\n', '-', '·')

            // Follow redirects for short links (maps.app.goo.gl / goo.gl/maps)
            val resolvedUrl = if (
                url.contains("maps.app.goo.gl", ignoreCase = true) ||
                url.contains("goo.gl/maps", ignoreCase = true) ||
                url.contains("g.co/", ignoreCase = true)
            ) {
                expandRedirects(url)
            } else {
                url
            }

            val parsed = parseMapsUrl(resolvedUrl, fallbackLabel = textBeforeUrl)
            if (parsed != null) return parsed
        }

        // 3. Plain coordinate string (e.g. "-6.2146, 106.8451")
        val coordMatcher = DIRECT_COORD_PATTERN.matcher(raw)
        if (coordMatcher.find()) {
            val lat = coordMatcher.group(1)?.toDoubleOrNull()
            val lon = coordMatcher.group(2)?.toDoubleOrNull()
            if (lat != null && lon != null && isValidCoord(lat, lon)) {
                return SharedLocationResult(point = GeoPoint(lat, lon), label = "Tujuan Google Maps")
            }
        }

        // 4. Fallback: treat cleaned text as search query
        val query = raw.replace(Regex("""https?://\S+"""), "").trim()
        if (query.length >= 3) {
            return SharedLocationResult(searchQuery = query, label = query.take(40))
        }
        return null
    }

    private fun parseGeoUri(uri: String): SharedLocationResult? {
        val body = uri.removePrefix("geo:").removePrefix("GEO:")
        val labelMatch = Regex("""\(([^)]+)\)""").find(body)
        val label = labelMatch?.groupValues?.get(1)?.let { decodeSafe(it) }.orEmpty()

        val coordMatcher = DIRECT_COORD_PATTERN.matcher(body)
        if (coordMatcher.find()) {
            val lat = coordMatcher.group(1)?.toDoubleOrNull()
            val lon = coordMatcher.group(2)?.toDoubleOrNull()
            if (lat != null && lon != null && isValidCoord(lat, lon)) {
                return SharedLocationResult(
                    point = GeoPoint(lat, lon),
                    label = label.ifBlank { "Tujuan Google Maps" }
                )
            }
        }

        val qMatch = Regex("""q=([^&]+)""").find(body)
        if (qMatch != null) {
            val q = decodeSafe(qMatch.groupValues[1]).replace('+', ' ').trim()
            if (q.length >= 2) return SharedLocationResult(searchQuery = q, label = label.ifBlank { q.take(40) })
        }
        return null
    }

    private fun parseMapsUrl(url: String, fallbackLabel: String): SharedLocationResult? {
        val decoded = decodeSafe(url)
        val placeLabel = extractPlaceName(decoded).ifBlank { fallbackLabel }.ifBlank { "Tujuan Google Maps" }

        // Highest precision: !3dLAT!4dLON (exact pin location, not map camera center)
        val bang = BANG_COORD_PATTERN.matcher(decoded)
        if (bang.find()) {
            val lat = bang.group(1)?.toDoubleOrNull()
            val lon = bang.group(2)?.toDoubleOrNull()
            if (lat != null && lon != null && isValidCoord(lat, lon)) {
                return SharedLocationResult(point = GeoPoint(lat, lon), label = placeLabel)
            }
        }

        // Next precision: explicit query/destination/ll parameter
        val qp = QUERY_COORD_PATTERN.matcher(decoded)
        if (qp.find()) {
            val lat = qp.group(1)?.toDoubleOrNull()
            val lon = qp.group(2)?.toDoubleOrNull()
            if (lat != null && lon != null && isValidCoord(lat, lon)) {
                return SharedLocationResult(point = GeoPoint(lat, lon), label = placeLabel)
            }
        }

        // Next: @lat,lon camera center
        val at = AT_COORD_PATTERN.matcher(decoded)
        if (at.find()) {
            val lat = at.group(1)?.toDoubleOrNull()
            val lon = at.group(2)?.toDoubleOrNull()
            if (lat != null && lon != null && isValidCoord(lat, lon)) {
                return SharedLocationResult(point = GeoPoint(lat, lon), label = placeLabel)
            }
        }

        // Otherwise extract text query from ?q=... or place name
        val qMatch = Regex("""[?&](?:q|query|destination)=([^&]+)""").find(decoded)
        if (qMatch != null) {
            val q = qMatch.groupValues[1].replace('+', ' ').trim()
            if (q.length >= 2) return SharedLocationResult(searchQuery = q, label = placeLabel.ifBlank { q.take(40) })
        }
        if (placeLabel != "Tujuan Google Maps") {
            return SharedLocationResult(searchQuery = placeLabel, label = placeLabel)
        }
        return null
    }

    private fun extractPlaceName(url: String): String {
        val m = PLACE_NAME_PATTERN.matcher(url)
        if (!m.find()) return ""
        return decodeSafe(m.group(1) ?: "").replace('+', ' ').trim().take(48)
    }

    private fun expandRedirects(startUrl: String): String {
        var current = startUrl
        repeat(6) {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(current).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    requestMethod = "GET"
                    connectTimeout = 4500
                    readTimeout = 4500
                    setRequestProperty("User-Agent", "Mozilla/5.0")
                }
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location") ?: return current
                    current = if (loc.startsWith("http")) loc else URL(URL(current), loc).toString()
                    // Stop early if URL already contains exact !3d...!4d... pin
                    if (BANG_COORD_PATTERN.matcher(current).find()) return current
                } else {
                    return current
                }
            } catch (_: Exception) {
                return current
            } finally {
                conn?.disconnect()
            }
        }
        return current
    }

    private fun decodeSafe(s: String): String = try {
        URLDecoder.decode(s, "UTF-8")
    } catch (_: Exception) {
        s
    }

    private fun isValidCoord(lat: Double, lon: Double): Boolean =
        lat in -90.0..90.0 && lon in -180.0..180.0
}
