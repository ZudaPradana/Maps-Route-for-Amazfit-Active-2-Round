package id.amazfit.navcompanion

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import org.json.JSONArray
import org.json.JSONObject
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.MapTileProviderArray
import org.osmdroid.tileprovider.tilesource.XYTileSource
import org.osmdroid.tileprovider.util.SimpleRegisterReceiver
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.util.MapTileIndex
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity(), LocationListener, TextToSpeech.OnInitListener {

    companion object {
        private const val WAKE_CHANNEL_ID = "znav_auto_wake_channel"
        private const val WAKE_NOTIF_ID = 2002
    }

    private lateinit var mapView: MapView
    private lateinit var etSearch: EditText
    private lateinit var btnClearSearch: TextView
    private lateinit var lvSuggestions: ListView
    private lateinit var searchCard: View
    private lateinit var quickPlacesBar: View
    private lateinit var btnQuickHome: TextView
    private lateinit var btnQuickWork: TextView
    private lateinit var btnQuickFavs: TextView
    private lateinit var navTopBanner: View
    private lateinit var tvNavArrow: TextView
    private lateinit var tvNavDistance: TextView
    private lateinit var tvNavInstruction: TextView
    private lateinit var tvPhoneSpeedLimit: TextView
    private lateinit var btnVoiceToggle: TextView
    private lateinit var btnMapTheme: TextView
    private lateinit var btnSettings: TextView
    private lateinit var idleBottomBar: View
    private lateinit var tvIdleStatus: TextView
    private lateinit var routePreviewSheet: View
    private lateinit var tvPreviewTitle: TextView
    private lateinit var btnSavePlace: TextView
    private lateinit var btnDownloadRouteOffline: Button
    private lateinit var tvPreviewSummary: TextView
    private lateinit var tvPreviewNote: TextView
    private lateinit var cbAvoidTolls: CheckBox
    private lateinit var altRoutesContainer: LinearLayout
    private lateinit var chipCar: TextView
    private lateinit var chipMotor: TextView
    private lateinit var chipWalk: TextView
    private lateinit var chipBus: TextView
    private lateinit var activeNavBottomBar: View
    private lateinit var tvActiveEta: TextView
    private lateinit var tvActiveMeta: TextView

    private lateinit var locationManager: LocationManager
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    @Volatile private var voiceEnabled = true
    private var lastSpokenKey = ""
    @Volatile private var lastWakeKey = ""
    @Volatile private var lastOverspeedSpeakMs: Long = 0L

    @Volatile private var currentLocation: GeoPoint = GeoPoint(-6.200000, 106.816666)
    @Volatile private var hasLocationFix: Boolean = false
    @Volatile private var hasValidBearing: Boolean = false
    @Volatile private var currentHeading: Double = 0.0
    @Volatile private var currentSpeedKmh: Int = 0

    @Volatile private var selectedMode: VehicleMode = VehicleMode.MOTORCYCLE
    @Volatile private var avoidTolls: Boolean = true
    @Volatile private var darkMapMode: Boolean = true
    @Volatile private var watchZoom: Int = 18

    // Preview vs Active Navigation state
    @Volatile private var previewDest: GeoPoint? = null
    @Volatile private var previewLabel: String = ""
    @Volatile private var previewRoutes: List<RouteResult> = emptyList()
    @Volatile private var selectedRouteIdx: Int = 0

    @Volatile private var isNavigating: Boolean = false
    @Volatile private var activeRoute: RouteResult? = null
    @Volatile private var activeDestination: GeoPoint? = null
    @Volatile private var activeDestLabel: String = ""
    @Volatile private var currentStepIndex: Int = 0
    @Volatile private var lastRerouteMs: Long = 0L
    @Volatile private var rerouteAlertSeq: Int = 0
    @Volatile private var lastWokeAlleyBaseKey: String = ""
    @Volatile private var lastWakeVibrateKey: String = ""
    @Volatile private var lastWakeScreenResult: Boolean = false

    @Volatile private var lastMapRenderMs: Long = 0L
    @Volatile private var lastMapPos: GeoPoint? = null
    @Volatile private var lastMapHeading: Double = -999.0
    @Volatile private var lastMapZoom: Int = -1
    @Volatile private var lastMapDark: Boolean = true
    @Volatile private var lastMapManeuver: String = ""
    @Volatile private var isRenderingMap: Boolean = false
    @Volatile private var pendingForcedRender: Boolean = false

    private val routeLines = mutableListOf<Polyline>()
    private var userMarker: Marker? = null
    private var destMarker: Marker? = null

    private val suggestions = mutableListOf<PlaceSuggestion>()
    private lateinit var suggestionAdapter: SuggestionAdapter
    private var searchRequestSeq = 0
    private var pendingSearchRunnable: Runnable? = null

    private val uiHandler = Handler(Looper.getMainLooper())
    private val statusTicker = object : Runnable {
        override fun run() {
            refreshStatusLabels()
            uiHandler.postDelayed(this, 2000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val osmBase = File(filesDir, "osmdroid").apply { mkdirs() }
        val osmTiles = File(cacheDir, "osmdroid_tiles").apply { mkdirs() }
        Configuration.getInstance().apply {
            osmdroidBasePath = osmBase
            osmdroidTileCache = osmTiles
            userAgentValue = "$packageName/3.0.1"
        }
        NavMapRenderer.init(this)
        createWakeNotificationChannel()

        val handleWatchZoom: (Int) -> Unit = { newZoom ->
            if (newZoom != watchZoom) {
                watchZoom = newZoom
                uiHandler.post {
                    if (!isFinishing && !isDestroyed) {
                        pushPayload(active = isNavigating, forceMapRender = true)
                    }
                }
            }
        }
        NavLocalServer.onZoomRequested = handleWatchZoom
        NavLocalServer.start()

        GmapsNavState.onUpdate = {
            uiHandler.post {
                if (!isFinishing && !isDestroyed) {
                    pushPayload(active = isNavigating, forceMapRender = false)
                    refreshStatusLabels()
                }
            }
        }

        setContentView(R.layout.activity_main)

        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        val topOverlay = findViewById<View>(R.id.topOverlay)
        val bottomOverlay = findViewById<View>(R.id.bottomOverlay)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.rootLayout)) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            topOverlay.setPadding(dp(12), bars.top + dp(8), dp(12), 0)
            bottomOverlay.setPadding(0, 0, 0, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }

        bindViews()
        setupMap()
        setupSearch()
        setupQuickPlaces()
        setupVehicleControls()
        setupActionButtons()

        tts = TextToSpeech(this, this)

        requestPermissionsAndStart()
        uiHandler.post(statusTicker)
        handleIncomingShareIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingShareIntent(intent)
    }

    private fun handleIncomingShareIntent(intent: Intent?) {
        if (intent == null) return
        val raw = when (intent.action) {
            Intent.ACTION_SEND -> if (intent.type?.startsWith("text/") == true) {
                intent.getStringExtra(Intent.EXTRA_TEXT)
            } else null
            Intent.ACTION_VIEW -> intent.dataString
            else -> null
        } ?: return

        // Clear action so rotating screen doesn't re-trigger preview
        intent.action = Intent.ACTION_MAIN
        Toast.makeText(this, "Membaca titik tujuan dari Google Maps...", Toast.LENGTH_SHORT).show()

        thread(isDaemon = true, name = "GmapsShareResolver") {
            val resolved = GoogleMapsLinkParser.resolveSharedText(raw)
            if (resolved == null) {
                runOnUiThread {
                    Toast.makeText(this, "Link lokasi tidak dikenali", Toast.LENGTH_LONG).show()
                }
                return@thread
            }

            if (resolved.point != null) {
                runOnUiThread {
                    openRoutePreview(resolved.point, resolved.label.ifBlank { "Tujuan Google Maps" })
                }
            } else if (resolved.searchQuery.isNotBlank()) {
                val results = OsmRouter.searchSuggestions(resolved.searchQuery, biasLocation = currentLocation)
                val top = results.firstOrNull()
                runOnUiThread {
                    if (top != null) {
                        openRoutePreview(top.location, top.name)
                    } else {
                        Toast.makeText(this, "Lokasi tidak ditemukan: ${resolved.searchQuery}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun bindViews() {
        mapView = findViewById(R.id.mapView)
        etSearch = findViewById(R.id.etSearch)
        btnClearSearch = findViewById(R.id.btnClearSearch)
        lvSuggestions = findViewById(R.id.lvSuggestions)
        searchCard = findViewById(R.id.searchCard)
        quickPlacesBar = findViewById(R.id.quickPlacesBar)
        btnQuickHome = findViewById(R.id.btnQuickHome)
        btnQuickWork = findViewById(R.id.btnQuickWork)
        btnQuickFavs = findViewById(R.id.btnQuickFavs)
        navTopBanner = findViewById(R.id.navTopBanner)
        tvNavArrow = findViewById(R.id.tvNavArrow)
        tvNavDistance = findViewById(R.id.tvNavDistance)
        tvNavInstruction = findViewById(R.id.tvNavInstruction)
        tvPhoneSpeedLimit = findViewById(R.id.tvPhoneSpeedLimit)
        btnVoiceToggle = findViewById(R.id.btnVoiceToggle)
        btnMapTheme = findViewById(R.id.btnMapTheme)
        btnSettings = findViewById(R.id.btnSettings)
        idleBottomBar = findViewById(R.id.idleBottomBar)
        tvIdleStatus = findViewById(R.id.tvIdleStatus)
        routePreviewSheet = findViewById(R.id.routePreviewSheet)
        tvPreviewTitle = findViewById(R.id.tvPreviewTitle)
        btnSavePlace = findViewById(R.id.btnSavePlace)
        btnDownloadRouteOffline = findViewById(R.id.btnDownloadRouteOffline)
        tvPreviewSummary = findViewById(R.id.tvPreviewSummary)
        tvPreviewNote = findViewById(R.id.tvPreviewNote)
        cbAvoidTolls = findViewById(R.id.cbAvoidTolls)
        altRoutesContainer = findViewById(R.id.altRoutesContainer)
        chipCar = findViewById(R.id.chipCar)
        chipMotor = findViewById(R.id.chipMotor)
        chipWalk = findViewById(R.id.chipWalk)
        chipBus = findViewById(R.id.chipBus)
        activeNavBottomBar = findViewById(R.id.activeNavBottomBar)
        tvActiveEta = findViewById(R.id.tvActiveEta)
        tvActiveMeta = findViewById(R.id.tvActiveMeta)
    }

    private fun setupMap() {
        // Direct in-process tile provider backed by NavMapRenderer's shared disk cache
        // (filesDir/offline_tiles) + 4-mirror HTTPS fallback. No 127.0.0.1 HTTP loopback or SqlTileWriter!
        val sharedTileSource = XYTileSource(
            "AmazfitSharedOSM",
            0,
            19,
            256,
            ".png",
            arrayOf("https://tile.openstreetmap.org/")
        )
        val directProvider = MapTileProviderArray(
            sharedTileSource,
            SimpleRegisterReceiver(this),
            arrayOf(SharedTileModuleProvider())
        )
        mapView.setTileProvider(directProvider)
        mapView.setUseDataConnection(true)
        mapView.zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
        applyMapTheme()
        mapView.setMultiTouchControls(true)
        mapView.controller.setZoom(16.0)
        mapView.controller.setCenter(currentLocation)

        userMarker = Marker(mapView).apply {
            position = currentLocation
            title = "Posisi Anda"
            icon = createUserDotDrawable()
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
        }
        mapView.overlays.add(userMarker)

        val eventsOverlay = MapEventsOverlay(object : MapEventsReceiver {
            override fun singleTapConfirmedHelper(p: GeoPoint?): Boolean {
                lvSuggestions.visibility = View.GONE
                hideKeyboard()
                return false
            }

            override fun longPressHelper(p: GeoPoint?): Boolean {
                if (p != null && !isNavigating) {
                    lvSuggestions.visibility = View.GONE
                    hideKeyboard()
                    openRoutePreview(p, "Titik di Peta (%.4f, %.4f)".format(p.latitude, p.longitude))
                }
                return true
            }
        })
        mapView.overlays.add(eventsOverlay)
    }

    private fun createUserDotDrawable(): BitmapDrawable {
        val sz = dp(28)
        val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val r = sz / 2f
        c.drawCircle(r, r, r, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#4400E5FF")
        })
        c.drawCircle(r, r, r * 0.56f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
        })
        c.drawCircle(r, r, r * 0.42f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#00E676")
        })
        return BitmapDrawable(resources, bmp)
    }

    private fun applyMapTheme() {
        val overlay = mapView.overlayManager.tilesOverlay
        if (darkMapMode) {
            overlay.setColorFilter(NavMapRenderer.createDarkMapColorFilter())
            // Loading tiles also pass through the invert filter, so pre-invert tones render deep AMOLED dark
            overlay.loadingBackgroundColor = Color.parseColor("#EFECE8")
            overlay.loadingLineColor = Color.parseColor("#DCD7D0")
        } else {
            overlay.setColorFilter(null)
            overlay.loadingBackgroundColor = Color.parseColor("#E8ECEF")
            overlay.loadingLineColor = Color.parseColor("#CFD8DC")
        }
        btnMapTheme.text = if (darkMapMode) "🌙" else "☀️"
        mapView.invalidate()
    }

    private fun setupSearch() {
        suggestionAdapter = SuggestionAdapter()
        lvSuggestions.adapter = suggestionAdapter

        lvSuggestions.setOnItemClickListener { _, _, position, _ ->
            val item = suggestions.getOrNull(position) ?: return@setOnItemClickListener
            lvSuggestions.visibility = View.GONE
            hideKeyboard()
            etSearch.setText(item.name)
            saveRecentPlace(item)
            openRoutePreview(item.location, item.name)
        }

        etSearch.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus && etSearch.text.isNullOrBlank()) {
                showRecentSearches()
            }
        }

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString()?.trim().orEmpty()
                btnClearSearch.visibility = if (q.isNotEmpty()) View.VISIBLE else View.GONE
                pendingSearchRunnable?.let { uiHandler.removeCallbacks(it) }
                if (q.length < 2) {
                    if (etSearch.hasFocus() && q.isEmpty()) showRecentSearches()
                    else lvSuggestions.visibility = View.GONE
                    return
                }
                val r = Runnable { fetchAutocomplete(q) }
                pendingSearchRunnable = r
                uiHandler.postDelayed(r, 350L)
            }
        })

        etSearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                executeDirectSearch()
                true
            } else false
        }

        btnClearSearch.setOnClickListener {
            etSearch.setText("")
            lvSuggestions.visibility = View.GONE
        }

        findViewById<View>(R.id.btnSearchAction).setOnClickListener {
            executeDirectSearch()
        }
    }

    private fun setupVehicleControls() {
        val chips = mapOf(
            VehicleMode.CAR to chipCar,
            VehicleMode.MOTORCYCLE to chipMotor,
            VehicleMode.WALK to chipWalk,
            VehicleMode.BUS to chipBus
        )
        for ((mode, view) in chips) {
            view.setOnClickListener {
                if (selectedMode != mode) {
                    selectedMode = mode
                    if (mode == VehicleMode.MOTORCYCLE) {
                        avoidTolls = true
                        cbAvoidTolls.isChecked = true
                    }
                    updateVehicleChipUI()
                    recalculatePreviewRoute()
                }
            }
        }
        cbAvoidTolls.isChecked = avoidTolls
        cbAvoidTolls.setOnCheckedChangeListener { _, isChecked ->
            avoidTolls = isChecked
            recalculatePreviewRoute()
        }
        updateVehicleChipUI()
    }

    private fun updateVehicleChipUI() {
        val pairs = listOf(
            VehicleMode.CAR to chipCar,
            VehicleMode.MOTORCYCLE to chipMotor,
            VehicleMode.WALK to chipWalk,
            VehicleMode.BUS to chipBus
        )
        for ((mode, chip) in pairs) {
            val active = mode == selectedMode
            chip.setBackgroundResource(if (active) R.drawable.bg_chip_active else R.drawable.bg_chip_idle)
            chip.setTextColor(if (active) Color.parseColor("#0B0F14") else Color.parseColor("#D9E2EC"))
        }
        cbAvoidTolls.visibility = when (selectedMode) {
            VehicleMode.CAR, VehicleMode.BUS -> View.VISIBLE
            else -> View.GONE
        }
    }

    private fun setupQuickPlaces() {
        refreshQuickPlacesUI()

        btnQuickHome.setOnClickListener {
            val home = SavedPlacesManager.getHome(this)
            if (home != null) {
                openRoutePreview(home.toGeoPoint(), home.name)
            } else {
                promptSetHomeOrWork(isHome = true)
            }
        }
        btnQuickHome.setOnLongClickListener {
            promptEditHomeOrWork(isHome = true)
            true
        }

        btnQuickWork.setOnClickListener {
            val work = SavedPlacesManager.getWork(this)
            if (work != null) {
                openRoutePreview(work.toGeoPoint(), work.name)
            } else {
                promptSetHomeOrWork(isHome = false)
            }
        }
        btnQuickWork.setOnLongClickListener {
            promptEditHomeOrWork(isHome = false)
            true
        }

        btnQuickFavs.setOnClickListener {
            showFavoritesDialog()
        }
    }

    private fun refreshQuickPlacesUI() {
        val home = SavedPlacesManager.getHome(this)
        val work = SavedPlacesManager.getWork(this)
        val favCount = SavedPlacesManager.getFavorites(this).size
        btnQuickHome.text = if (home != null) "🏠 Rumah ✓" else "🏠 Rumah"
        btnQuickWork.text = if (work != null) "🏢 Kantor ✓" else "🏢 Kantor"
        btnQuickFavs.text = if (favCount > 0) "⭐ Favorit ($favCount)" else "⭐ Favorit"
    }

    private fun promptSetHomeOrWork(isHome: Boolean) {
        val title = if (isHome) "Rumah" else "Kantor"
        AlertDialog.Builder(this)
            .setTitle("Lokasi $title Belum Disimpan")
            .setMessage("Anda dapat menyimpan posisi GPS saat ini sebagai $title, atau cari alamat di kolom pencarian lalu tekan tombol ☆.")
            .setPositiveButton("Simpan Posisi Saat Ini") { _, _ ->
                val place = SavedPlace(
                    name = title,
                    subtitle = "%.5f, %.5f".format(currentLocation.latitude, currentLocation.longitude),
                    lat = currentLocation.latitude,
                    lon = currentLocation.longitude
                )
                if (isHome) SavedPlacesManager.setHome(this, place) else SavedPlacesManager.setWork(this, place)
                refreshQuickPlacesUI()
                Toast.makeText(this, "Lokasi $title berhasil disimpan", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun promptEditHomeOrWork(isHome: Boolean) {
        val title = if (isHome) "Rumah" else "Kantor"
        val current = if (isHome) SavedPlacesManager.getHome(this) else SavedPlacesManager.getWork(this)
        val options = mutableListOf("Simpan Posisi GPS Saat Ini sebagai $title")
        if (current != null) options.add("Hapus Lokasi $title")
        AlertDialog.Builder(this)
            .setTitle("Kelola Lokasi $title")
            .setItems(options.toTypedArray()) { _, which ->
                if (which == 0) {
                    val place = SavedPlace(
                        name = title,
                        subtitle = "%.5f, %.5f".format(currentLocation.latitude, currentLocation.longitude),
                        lat = currentLocation.latitude,
                        lon = currentLocation.longitude
                    )
                    if (isHome) SavedPlacesManager.setHome(this, place) else SavedPlacesManager.setWork(this, place)
                    refreshQuickPlacesUI()
                    Toast.makeText(this, "Lokasi $title diperbarui", Toast.LENGTH_SHORT).show()
                } else {
                    if (isHome) SavedPlacesManager.setHome(this, null) else SavedPlacesManager.setWork(this, null)
                    refreshQuickPlacesUI()
                    Toast.makeText(this, "Lokasi $title dihapus", Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }

    private fun showFavoritesDialog() {
        val favs = SavedPlacesManager.getFavorites(this)
        if (favs.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("⭐ Tempat Favorit")
                .setMessage("Belum ada tempat favorit tersimpan.\n\nCari lokasi lalu tekan ikon ☆ di panel rute, atau simpan posisi Anda saat ini.")
                .setPositiveButton("+ Simpan Posisi Ini") { _, _ -> showSaveCurrentAsFavoriteDialog() }
                .setNegativeButton("Tutup", null)
                .show()
            return
        }
        val names = favs.map { "⭐ ${it.name}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("⭐ Tempat Favorit (${favs.size})")
            .setItems(names) { _, idx ->
                val chosen = favs[idx]
                openRoutePreview(chosen.toGeoPoint(), chosen.name)
            }
            .setPositiveButton("+ Posisi Ini") { _, _ -> showSaveCurrentAsFavoriteDialog() }
            .setNeutralButton("Hapus...") { _, _ ->
                AlertDialog.Builder(this)
                    .setTitle("Pilih Favorit untuk Dihapus")
                    .setItems(names) { _, idx ->
                        SavedPlacesManager.removeFavorite(this, favs[idx].name)
                        refreshQuickPlacesUI()
                        updateSaveStarUI()
                        Toast.makeText(this, "${favs[idx].name} dihapus", Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("Batal", null)
                    .show()
            }
            .setNegativeButton("Tutup", null)
            .show()
    }

    private fun showSaveCurrentAsFavoriteDialog() {
        val input = EditText(this).apply {
            hint = "Nama tempat (mis. Bengkel, Mall...)"
            setSingleLine(true)
        }
        AlertDialog.Builder(this)
            .setTitle("Simpan Posisi Saat Ini")
            .setView(input)
            .setPositiveButton("Simpan") { _, _ ->
                val name = input.text.toString().trim().ifEmpty { "Favorit" }
                SavedPlacesManager.addFavorite(
                    this,
                    SavedPlace(
                        name = name,
                        subtitle = "%.5f, %.5f".format(currentLocation.latitude, currentLocation.longitude),
                        lat = currentLocation.latitude,
                        lon = currentLocation.longitude
                    )
                )
                refreshQuickPlacesUI()
                Toast.makeText(this, "$name disimpan ke Favorit", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showSavePreviewPlaceDialog() {
        val dest = previewDest ?: return
        val label = previewLabel.ifBlank { "Lokasi Pilihan" }
        val alreadyFav = SavedPlacesManager.isFavorite(this, label)
        val options = arrayOf(
            if (alreadyFav) "🗑️ Hapus dari ⭐ Favorit" else "⭐ Simpan ke Favorit",
            "🏠 Jadikan Alamat Rumah",
            "🏢 Jadikan Alamat Kantor"
        )
        AlertDialog.Builder(this)
            .setTitle("Simpan \"$label\"")
            .setItems(options) { _, which ->
                val place = SavedPlace(
                    name = label,
                    subtitle = "%.5f, %.5f".format(dest.latitude, dest.longitude),
                    lat = dest.latitude,
                    lon = dest.longitude
                )
                when (which) {
                    0 -> {
                        if (alreadyFav) {
                            SavedPlacesManager.removeFavorite(this, label)
                            Toast.makeText(this, "Dihapus dari Favorit", Toast.LENGTH_SHORT).show()
                        } else {
                            SavedPlacesManager.addFavorite(this, place)
                            Toast.makeText(this, "Disimpan ke Favorit ⭐", Toast.LENGTH_SHORT).show()
                        }
                    }
                    1 -> {
                        SavedPlacesManager.setHome(this, place)
                        Toast.makeText(this, "Alamat Rumah disimpan 🏠", Toast.LENGTH_SHORT).show()
                    }
                    2 -> {
                        SavedPlacesManager.setWork(this, place)
                        Toast.makeText(this, "Alamat Kantor disimpan 🏢", Toast.LENGTH_SHORT).show()
                    }
                }
                refreshQuickPlacesUI()
                updateSaveStarUI()
            }
            .show()
    }

    private fun updateSaveStarUI() {
        val label = previewLabel
        val isSaved = label.isNotBlank() && (
            SavedPlacesManager.isFavorite(this, label) ||
                SavedPlacesManager.getHome(this)?.name.equals(label, ignoreCase = true) ||
                SavedPlacesManager.getWork(this)?.name.equals(label, ignoreCase = true)
            )
        btnSavePlace.text = if (isSaved) "★" else "☆"
    }

    private fun setupActionButtons() {
        btnMapTheme.setOnClickListener {
            darkMapMode = !darkMapMode
            applyMapTheme()
            Toast.makeText(
                this,
                if (darkMapMode) "Mode Peta Gelap AMOLED (HP & Jam)" else "Mode Peta Terang (HP & Jam)",
                Toast.LENGTH_SHORT
            ).show()
            pushPayload(active = isNavigating, forceMapRender = true)
        }

        findViewById<View>(R.id.btnMyLocation).setOnClickListener {
            val fine = ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            val coarse = ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
            if (!fine && !coarse) {
                requestPermissionsAndStart()
                return@setOnClickListener
            }

            // Refresh immediately from the newest cached provider fix without resetting active listeners
            try {
                val lm = getSystemService(LOCATION_SERVICE) as LocationManager
                val providers = listOf(
                    LocationManager.GPS_PROVIDER,
                    LocationManager.NETWORK_PROVIDER,
                    LocationManager.PASSIVE_PROVIDER
                )
                var freshest: Location? = null
                for (p in providers) {
                    try {
                        val loc = lm.getLastKnownLocation(p)
                        if (loc != null && (freshest == null || loc.time > freshest.time)) {
                            freshest = loc
                        }
                    } catch (_: Exception) {}
                }
                if (freshest != null) {
                    currentLocation = GeoPoint(freshest.latitude, freshest.longitude)
                    hasLocationFix = true
                    userMarker?.position = currentLocation
                } else if (!hasLocationFix) {
                    startLocationUpdates()
                }
            } catch (_: Exception) {}

            mapView.controller.setZoom(17.5)
            mapView.controller.animateTo(currentLocation)
            mapView.invalidate()

            if (!hasLocationFix) {
                Toast.makeText(this, "Mencari sinyal GPS...", Toast.LENGTH_SHORT).show()
            }
        }

        btnSettings.setOnClickListener {
            showSettingsDialog()
        }

        findViewById<View>(R.id.btnGuide).setOnClickListener {
            showGuideDialog()
        }

        btnVoiceToggle.setOnClickListener {
            voiceEnabled = !voiceEnabled
            btnVoiceToggle.text = if (voiceEnabled) "🔊" else "🔇"
            Toast.makeText(this, if (voiceEnabled) "Suara navigasi aktif" else "Suara dibisukan", Toast.LENGTH_SHORT).show()
        }

        btnSavePlace.setOnClickListener {
            showSavePreviewPlaceDialog()
        }

        btnDownloadRouteOffline.setOnClickListener {
            val route = previewRoutes.getOrNull(selectedRouteIdx)
            if (route == null || route.geometry.isEmpty()) {
                Toast.makeText(this, "Tunggu rute selesai dihitung", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            startOfflineDownloadDialog("Unduh Peta Sepanjang Rute") { onProgress ->
                NavMapRenderer.downloadOfflineRoute(route.geometry, onProgress = onProgress)
            }
        }

        findViewById<View>(R.id.btnClosePreview).setOnClickListener {
            closePreview()
        }

        findViewById<Button>(R.id.btnStartNav).setOnClickListener {
            startActiveNavigation()
        }

        findViewById<Button>(R.id.btnShowSteps).setOnClickListener {
            val route = previewRoutes.getOrNull(selectedRouteIdx) ?: return@setOnClickListener
            val items = route.steps.mapIndexed { idx, s ->
                "${idx + 1}. ${s.instruction} (${formatDistance(s.distanceMeters)})"
            }.toTypedArray()
            AlertDialog.Builder(this)
                .setTitle("Daftar Belokan (${route.mode.label})")
                .setItems(items, null)
                .setPositiveButton("Tutup", null)
                .show()
        }

        findViewById<Button>(R.id.btnStopNav).setOnClickListener {
            stopActiveNavigation()
        }
    }

    private fun speedLimitLabel(setting: Int): String = when {
        setting < 0 -> "Otomatis (Data Jalan)"
        setting == 0 -> "Nonaktif"
        else -> "$setting km/j"
    }

    private fun showInfoTip(title: String, message: String) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton("OK", null)
            .show()
    }

    private fun makeInfoRow(label: String, checked: Boolean, infoTitle: String, infoMsg: String, onToggle: (Boolean) -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        val sw = Switch(this).apply {
            text = label
            isChecked = checked
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnCheckedChangeListener { _, isOn -> onToggle(isOn) }
        }
        val btnInfo = TextView(this).apply {
            text = " ⓘ "
            textSize = 18f
            alpha = 0.75f
            setPadding(dp(8), dp(4), dp(4), dp(4))
            setOnClickListener { showInfoTip(infoTitle, infoMsg) }
        }
        row.addView(sw)
        row.addView(btnInfo)
        return row
    }

    private fun makeDivider(): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)).apply {
            topMargin = dp(10)
            bottomMargin = dp(10)
        }
        setBackgroundColor(Color.parseColor("#2A3A4A"))
    }

    private fun makeSectionLabel(textStr: String): TextView = TextView(this).apply {
        text = textStr
        textSize = 13f
        alpha = 0.7f
        setTypeface(null, android.graphics.Typeface.BOLD)
        setPadding(0, dp(2), 0, dp(4))
    }

    private fun showSettingsDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(12))
        }

        // 1. Google Maps Sync
        val granted = GmapsNavState.isNotificationAccessEnabled(this)
        container.addView(makeSectionLabel("GOOGLE MAPS SYNC"))
        container.addView(
            makeInfoRow(
                label = "Sync Google Maps",
                checked = SavedPlacesManager.isGmapsSyncEnabled(this),
                infoTitle = "Sync Google Maps",
                infoMsg = "Membaca arah & jarak belok dari notifikasi Google Maps sambil menampilkan garis panduan cyan tebal di peta jam. Suara tetap pure dari Google Maps di TWS (TTS aplikasi otomatis dibisukan)."
            ) { checked ->
                SavedPlacesManager.setGmapsSyncEnabled(this, checked)
                pushPayload(active = isNavigating, forceMapRender = false)
                refreshStatusLabels()
            }
        )
        container.addView(Button(this).apply {
            text = if (granted) "Akses Notifikasi: Aktif ✓" else "Aktifkan Akses Notifikasi ⚠️"
            setOnClickListener {
                try {
                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                } catch (_: Exception) {
                    showInfoTip("Akses Notifikasi", "Buka Pengaturan → Aplikasi → Akses khusus → Akses notifikasi → Z-Navigation.")
                }
            }
        })

        container.addView(makeDivider())

        // 2. Watch Display & Auto-Wake
        container.addView(makeSectionLabel("LAYAR JAM (ACTIVE 2)"))
        container.addView(
            makeInfoRow(
                label = "Always-On Dark Mode",
                checked = SavedPlacesManager.isAlwaysOnDarkEnabled(this),
                infoTitle = "Always-On Dark Mode",
                infoMsg = "ON: layar AMOLED gelap tetap menyala terus selama navigasi.\nOFF (default): super hemat — layar hanya menyala otomatis saat masuk gang sempit; 200/100/50 m & reroute cukup getar."
            ) { checked ->
                SavedPlacesManager.setAlwaysOnDarkEnabled(this, checked)
                if (checked) darkMapMode = true
                pushPayload(active = isNavigating, forceMapRender = checked)
            }
        )
        container.addView(
            makeInfoRow(
                label = "Wake Semua Belokan",
                checked = SavedPlacesManager.isWakeAllTurnsEnabled(this),
                infoTitle = "Wake Semua Belokan",
                infoMsg = "OFF (default): layar jam hanya bangun otomatis saat masuk gang kecil / jalan tanpa nama (ID & EN). Titik 200, 100, 50 m & salah jalur (reroute) cukup getar.\nON: layar juga ikut bangun di semua belokan jalan raya."
            ) { checked ->
                SavedPlacesManager.setWakeAllTurnsEnabled(this, checked)
                pushPayload(active = isNavigating, forceMapRender = false)
            }
        )
        container.addView(
            makeInfoRow(
                label = "Backup Wake Notifikasi",
                checked = SavedPlacesManager.isWakeBackupNotifEnabled(this),
                infoTitle = "Backup Wake Notifikasi",
                infoMsg = "Aktifkan hanya jika layar jam tidur dalam dan telat bangun saat belokan. Mengirim notifikasi singkat sekali pakai agar Zepp OS membangunkan layar jam seketika."
            ) { checked ->
                SavedPlacesManager.setWakeBackupNotifEnabled(this, checked)
            }
        )

        val btnWakePrimary = Button(this).apply {
            text = "Wake Utama: ${SavedPlacesManager.getWakeDistancePrimaryM(this@MainActivity)} m"
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnWakeFinal = Button(this).apply {
            text = "Wake Dekat: ${SavedPlacesManager.getWakeDistanceFinalM(this@MainActivity)} m"
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        btnWakePrimary.setOnClickListener {
            val values = intArrayOf(100, 150, 200, 300, 400)
            val labels = values.map { "$it m" }.toTypedArray()
            val cur = values.indexOf(SavedPlacesManager.getWakeDistancePrimaryM(this)).coerceAtLeast(0)
            AlertDialog.Builder(this)
                .setTitle("Jarak Wake Utama")
                .setSingleChoiceItems(labels, cur) { dlg, which ->
                    SavedPlacesManager.setWakeDistancePrimaryM(this, values[which])
                    btnWakePrimary.text = "Wake Utama: ${values[which]} m"
                    pushPayload(active = isNavigating, forceMapRender = false)
                    dlg.dismiss()
                }
                .setNegativeButton("Batal", null)
                .show()
        }
        btnWakeFinal.setOnClickListener {
            val values = intArrayOf(30, 50, 80, 100)
            val labels = values.map { "$it m" }.toTypedArray()
            val cur = values.indexOf(SavedPlacesManager.getWakeDistanceFinalM(this)).coerceAtLeast(0)
            AlertDialog.Builder(this)
                .setTitle("Jarak Wake Dekat")
                .setSingleChoiceItems(labels, cur) { dlg, which ->
                    SavedPlacesManager.setWakeDistanceFinalM(this, values[which])
                    btnWakeFinal.text = "Wake Dekat: ${values[which]} m"
                    pushPayload(active = isNavigating, forceMapRender = false)
                    dlg.dismiss()
                }
                .setNegativeButton("Batal", null)
                .show()
        }
        val wakeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(btnWakePrimary)
            addView(btnWakeFinal)
        }
        container.addView(wakeRow)

        val btnWakeDuration = Button(this).apply {
            text = "Durasi Layar Nyala: ${SavedPlacesManager.getWakeDurationSec(this@MainActivity)} dtk"
        }
        btnWakeDuration.setOnClickListener {
            val values = intArrayOf(8, 12, 15, 20, 30)
            val labels = values.map { "$it detik" }.toTypedArray()
            val cur = values.indexOf(SavedPlacesManager.getWakeDurationSec(this)).coerceAtLeast(0)
            AlertDialog.Builder(this)
                .setTitle("Durasi Layar Menyala")
                .setSingleChoiceItems(labels, cur) { dlg, which ->
                    SavedPlacesManager.setWakeDurationSec(this, values[which])
                    btnWakeDuration.text = "Durasi Layar Nyala: ${values[which]} dtk"
                    pushPayload(active = isNavigating, forceMapRender = false)
                    dlg.dismiss()
                }
                .setNegativeButton("Batal", null)
                .show()
        }
        container.addView(btnWakeDuration)

        container.addView(makeDivider())

        // 3. Cache Peta (auto-capped at 50 MB)
        val (tileCount, sizeMb) = NavMapRenderer.getOfflineCacheStats()
        container.addView(makeSectionLabel("CACHE PETA (AUTO-BATAS ${NavMapRenderer.MAX_CACHE_MB} MB)"))
        val tvCacheRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        val tvOfflineStats = TextView(this).apply {
            text = String.format(Locale.US, "%.1f / %d MB (%d tile)", sizeMb, NavMapRenderer.MAX_CACHE_MB, tileCount)
            textSize = 13f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnCacheInfo = TextView(this).apply {
            text = " ⓘ "
            textSize = 18f
            alpha = 0.75f
            setPadding(dp(8), dp(4), dp(4), dp(4))
            setOnClickListener {
                showInfoTip(
                    "Auto-Cache Peta (${NavMapRenderer.MAX_CACHE_MB} MB)",
                    "Peta disimpan sementara agar cepat dimuat & tetap tampil saat sinyal hilang. Untuk perjalanan jauh (misal 200 km), tile paling lama otomatis dihapus saat melewati ${NavMapRenderer.MAX_CACHE_MB} MB — memori HP tidak akan penuh."
                )
            }
        }
        tvCacheRow.addView(tvOfflineStats)
        tvCacheRow.addView(btnCacheInfo)
        container.addView(tvCacheRow)

        val cacheBtns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val btnDownloadArea = Button(this).apply {
            text = "Unduh 3.5 km"
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnClearCache = Button(this).apply {
            text = "Hapus Cache"
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        cacheBtns.addView(btnDownloadArea)
        cacheBtns.addView(btnClearCache)
        container.addView(cacheBtns)

        val scroll = ScrollView(this).apply { addView(container) }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Pengaturan")
            .setView(scroll)
            .setPositiveButton("Tutup", null)
            .create()

        btnDownloadArea.setOnClickListener {
            dialog.dismiss()
            val center = GeoPoint(mapView.mapCenter.latitude, mapView.mapCenter.longitude)
            startOfflineDownloadDialog("Mengunduh Area Sekitar (3.5 km)") { onProgress ->
                NavMapRenderer.downloadOfflineArea(center, radiusKm = 3.5, onProgress = onProgress)
            }
        }

        btnClearCache.setOnClickListener {
            NavMapRenderer.clearOfflineCache()
            mapView.tileProvider.clearTileCache()
            tvOfflineStats.text = "0.0 / ${NavMapRenderer.MAX_CACHE_MB} MB (0 tile)"
            Toast.makeText(this, "Cache dibersihkan", Toast.LENGTH_SHORT).show()
        }

        dialog.show()
    }

    private fun startOfflineDownloadDialog(
        title: String,
        task: ((Int, Int) -> Unit) -> Pair<Int, Int>
    ) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(8))
        }
        val tvProg = TextView(this).apply {
            text = "Menyiapkan daftar peta offline..."
            textSize = 14f
        }
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = false
            max = 100
            progress = 0
            setPadding(0, dp(10), 0, dp(6))
        }
        box.addView(tvProg)
        box.addView(bar)

        val dlg = AlertDialog.Builder(this)
            .setTitle(title)
            .setView(box)
            .setCancelable(false)
            .setNegativeButton("Batal") { _, _ ->
                NavMapRenderer.cancelOfflineDownload()
            }
            .create()
        dlg.show()

        thread(isDaemon = true, name = "OfflineTileDownloader") {
            val (ok, total) = task { done, tot ->
                runOnUiThread {
                    if (!isFinishing && dlg.isShowing) {
                        val pct = if (tot > 0) (done * 100 / tot) else 0
                        bar.progress = pct
                        tvProg.text = "Mengunduh $done / $tot tile ($pct%)..."
                    }
                }
            }
            runOnUiThread {
                if (dlg.isShowing) dlg.dismiss()
                mapView.invalidate()
                Toast.makeText(
                    this,
                    "Peta offline siap: $ok / $total tile tersimpan (HP & Jam)",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun fetchAutocomplete(query: String) {
        val seq = ++searchRequestSeq
        thread {
            val bias = if (hasLocationFix) currentLocation else null
            val list = OsmRouter.searchSuggestions(query, bias, limit = 6)
            runOnUiThread {
                if (seq != searchRequestSeq || isNavigating) return@runOnUiThread
                suggestions.clear()
                suggestions.addAll(list)
                suggestionAdapter.notifyDataSetChanged()
                lvSuggestions.visibility = if (suggestions.isNotEmpty()) View.VISIBLE else View.GONE
            }
        }
    }

    private fun executeDirectSearch() {
        hideKeyboard()
        val q = etSearch.text.toString().trim()
        if (q.isEmpty()) {
            Toast.makeText(this, "Ketik tujuan terlebih dahulu", Toast.LENGTH_SHORT).show()
            return
        }
        if (suggestions.isNotEmpty()) {
            val first = suggestions[0]
            lvSuggestions.visibility = View.GONE
            saveRecentPlace(first)
            openRoutePreview(first.location, first.name)
            return
        }
        Toast.makeText(this, "Mencari \"$q\"...", Toast.LENGTH_SHORT).show()
        thread {
            val bias = if (hasLocationFix) currentLocation else null
            val list = OsmRouter.searchSuggestions(q, bias, limit = 5)
            runOnUiThread {
                if (list.isEmpty()) {
                    Toast.makeText(this, "Lokasi \"$q\" tidak ditemukan", Toast.LENGTH_SHORT).show()
                } else {
                    lvSuggestions.visibility = View.GONE
                    val first = list[0]
                    saveRecentPlace(first)
                    openRoutePreview(first.location, first.name)
                }
            }
        }
    }

    private fun openRoutePreview(dest: GeoPoint, label: String) {
        previewDest = dest
        previewLabel = label
        tvPreviewTitle.text = label
        updateSaveStarUI()
        tvPreviewSummary.text = "Menghitung rute (${selectedMode.label})..."
        tvPreviewNote.text = if (selectedMode == VehicleMode.MOTORCYCLE) "Menghindari jalan tol otomatis" else "Mencari rute terbaik..."
        altRoutesContainer.removeAllViews()
        idleBottomBar.visibility = View.GONE
        routePreviewSheet.visibility = View.VISIBLE
        recalculatePreviewRoute()
    }

    private fun recalculatePreviewRoute() {
        val dest = previewDest ?: return
        val mode = selectedMode
        val noTolls = avoidTolls || mode == VehicleMode.MOTORCYCLE
        tvPreviewSummary.text = "Menghitung rute ${mode.label}..."
        thread {
            val routes = OsmRouter.fetchRoutes(currentLocation, dest, mode, noTolls)
            runOnUiThread {
                if (previewDest != dest) return@runOnUiThread
                if (routes.isEmpty()) {
                    tvPreviewSummary.text = "Rute tidak ditemukan"
                    tvPreviewNote.text = "Coba ubah titik tujuan atau jenis kendaraan"
                    clearRouteOverlays()
                    return@runOnUiThread
                }
                previewRoutes = routes
                selectedRouteIdx = 0
                renderPreviewRoutesOnMap()
                updatePreviewSummaryUI()
            }
        }
    }

    private fun renderPreviewRoutesOnMap() {
        clearRouteOverlays()
        val dest = previewDest ?: return

        // Draw alternate routes first in muted gray, then selected route on top in bright cyan/blue
        previewRoutes.forEachIndexed { index, r ->
            if (index != selectedRouteIdx) {
                val line = Polyline().apply {
                    setPoints(r.geometry)
                    outlinePaint.color = Color.parseColor("#627D98")
                    outlinePaint.strokeWidth = 9f
                }
                routeLines.add(line)
                mapView.overlays.add(line)
            }
        }
        previewRoutes.getOrNull(selectedRouteIdx)?.let { selected ->
            val line = Polyline().apply {
                setPoints(selected.geometry)
                outlinePaint.color = if (darkMapMode) Color.parseColor("#00E5FF") else Color.parseColor("#1A73E8")
                outlinePaint.strokeWidth = 13f
            }
            routeLines.add(line)
            mapView.overlays.add(line)

            if (selected.geometry.size >= 2) {
                val box = BoundingBox.fromGeoPoints(selected.geometry)
                mapView.zoomToBoundingBox(box, true, 160)
            }
        }

        destMarker?.let { mapView.overlays.remove(it) }
        destMarker = Marker(mapView).apply {
            position = dest
            title = previewLabel
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
        }
        mapView.overlays.add(destMarker)
        mapView.invalidate()
    }

    private fun updatePreviewSummaryUI() {
        val route = previewRoutes.getOrNull(selectedRouteIdx) ?: return
        val etaStr = formatDuration(route.totalDurationSeconds)
        val distStr = formatDistance(route.totalDistanceMeters)
        val arrivalStr = formatArrivalClock(route.totalDurationSeconds)
        tvPreviewSummary.text = "$etaStr  •  $distStr  (Tiba $arrivalStr)"

        val modeHint = when (route.mode) {
            VehicleMode.MOTORCYCLE -> "Rute Motor (Bebas Tol)"
            VehicleMode.CAR -> if (avoidTolls) "Rute Mobil (Hindari Tol)" else "Rute Mobil (Via Jalan Utama/Tol)"
            VehicleMode.WALK -> "Rute Jalan Kaki (Trotoar & Jalur Pejalan)"
            VehicleMode.BUS -> "Koridor Bus / Jalan Arteri Utama"
        }
        tvPreviewNote.text = "$modeHint • ${route.engineUsed}"

        altRoutesContainer.removeAllViews()
        if (previewRoutes.size > 1) {
            previewRoutes.forEachIndexed { idx, r ->
                val chip = TextView(this).apply {
                    text = "Rute ${idx + 1} (${formatDuration(r.totalDurationSeconds)})"
                    textSize = 11f
                    setPadding(dp(10), dp(5), dp(10), dp(5))
                    val isSel = idx == selectedRouteIdx
                    setBackgroundResource(if (isSel) R.drawable.bg_chip_active else R.drawable.bg_chip_idle)
                    setTextColor(if (isSel) Color.parseColor("#0B0F14") else Color.parseColor("#D9E2EC"))
                    val lp = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    if (idx > 0) lp.marginStart = dp(6)
                    layoutParams = lp
                    setOnClickListener {
                        selectedRouteIdx = idx
                        renderPreviewRoutesOnMap()
                        updatePreviewSummaryUI()
                    }
                }
                altRoutesContainer.addView(chip)
            }
        }
    }

    private fun closePreview() {
        previewDest = null
        previewRoutes = emptyList()
        clearRouteOverlays()
        destMarker?.let { mapView.overlays.remove(it) }
        destMarker = null
        mapView.invalidate()
        routePreviewSheet.visibility = View.GONE
        idleBottomBar.visibility = View.VISIBLE
    }

    private fun startActiveNavigation() {
        val route = previewRoutes.getOrNull(selectedRouteIdx) ?: return
        val dest = previewDest ?: return

        activeRoute = route
        activeDestination = dest
        activeDestLabel = previewLabel
        currentStepIndex = 0
        isNavigating = true
        lastSpokenKey = ""
        lastWakeKey = ""

        searchCard.visibility = View.GONE
        quickPlacesBar.visibility = View.GONE
        lvSuggestions.visibility = View.GONE
        routePreviewSheet.visibility = View.GONE
        idleBottomBar.visibility = View.GONE
        navTopBanner.visibility = View.VISIBLE
        activeNavBottomBar.visibility = View.VISIBLE

        renderPreviewRoutesOnMap()
        mapView.controller.setZoom(17.5)
        mapView.controller.animateTo(currentLocation)

        startNavServiceSafely("Navigasi (${route.mode.shortLabel}) ke $activeDestLabel")
        speak("Memulai navigasi ${route.mode.label} menuju $activeDestLabel")
        pushPayload(active = true, forceMapRender = true)
    }

    private fun stopActiveNavigation() {
        isNavigating = false
        activeRoute = null
        activeDestination = null
        activeDestLabel = ""
        previewDest = null
        previewRoutes = emptyList()
        clearRouteOverlays()
        destMarker?.let { mapView.overlays.remove(it) }
        destMarker = null
        mapView.invalidate()

        navTopBanner.visibility = View.GONE
        tvPhoneSpeedLimit.visibility = View.GONE
        activeNavBottomBar.visibility = View.GONE
        routePreviewSheet.visibility = View.GONE
        searchCard.visibility = View.VISIBLE
        quickPlacesBar.visibility = View.VISIBLE
        idleBottomBar.visibility = View.VISIBLE

        pushPayload(active = false, forceMapRender = true)
        NavForegroundService.stop(this)
        NavLocalServer.start()
        refreshStatusLabels()
    }

    private fun clearRouteOverlays() {
        for (line in routeLines) {
            mapView.overlays.remove(line)
        }
        routeLines.clear()
    }

    override fun onLocationChanged(location: Location) {
        val firstFix = !hasLocationFix
        hasLocationFix = true
        currentLocation = GeoPoint(location.latitude, location.longitude)
        val speedMs = if (location.hasSpeed()) location.speed else 0f
        currentSpeedKmh = (speedMs * 3.6).toInt()
        if (location.hasBearing() && speedMs >= 1.5f) {
            currentHeading = location.bearing.toDouble()
            hasValidBearing = true
        }

        userMarker?.position = currentLocation
        if (firstFix || isNavigating) {
            mapView.controller.animateTo(currentLocation)
        }
        if (firstFix && !isNavigating && previewDest == null) {
            mapView.controller.setZoom(16.5)
        }
        mapView.invalidate()

        pushPayload(active = isNavigating, forceMapRender = firstFix)
        refreshStatusLabels()
    }

    private fun computeSpeedLimitKmh(route: RouteResult, currentStep: NavStep): Int {
        val setting = SavedPlacesManager.getSpeedLimitSetting(this)
        if (setting == 0) return 0
        if (setting > 0) return setting
        if (route.mode == VehicleMode.WALK) return 0

        if (currentStep.durationSeconds >= 3.0 && currentStep.distanceMeters >= 30.0) {
            val estKmh = (currentStep.distanceMeters / currentStep.durationSeconds) * 3.6
            val rounded = ((estKmh / 10.0).roundToInt() * 10).coerceIn(40, 100)
            return if (route.mode == VehicleMode.MOTORCYCLE) rounded.coerceAtMost(80) else rounded
        }
        return when (route.mode) {
            VehicleMode.MOTORCYCLE, VehicleMode.BUS -> 60
            VehicleMode.CAR -> 80
            VehicleMode.WALK -> 0
        }
    }

    private data class WakeSignal(
        val wakeScreen: Boolean,
        val vibrateNow: Boolean,
        val key: String,
        val isAlley: Boolean
    )

    private fun isNarrowAlleyTurn(maneuver: String, streetOrInst: String): Boolean {
        val isRealTurn = maneuver == "turn-left" || maneuver == "turn-right" ||
            maneuver == "sharp-left" || maneuver == "sharp-right" || maneuver == "uturn"
        if (!isRealTurn) return false

        val clean = streetOrInst.trim().lowercase(Locale.ROOT)
        if (clean.isEmpty()) return true

        // Supports both Indonesian & English Google Maps notifications
        val alleyRegex = Regex(
            """\b(?:gg\.|gg\b|gang\b|lrg\.|lrg\b|lorong\b|alley\b|lane\b|ln\.|ln\b|path\b|narrow\b|komp\.|komp\b|komplek\b|perum\.|perum\b|blk\.|blk\b|blok\b|rt\b|rw\b|cluster\b|residence\b|unnamed\b|tanpa nama\b)"""
        )
        if (alleyRegex.containsMatchIn(clean)) return true

        // Bare turn instruction with no street name (e.g. "Turn right" or "Belok kanan")
        val bareTurnRegex = Regex(
            """^(turn|sharp|keep|bear|head|continue|belok|agak|tetap|lurus|terus)\b.{0,24}$"""
        )
        if (!clean.contains(" onto ") && !clean.contains(" into ") && !clean.contains(" ke ") &&
            !clean.contains(" menuju ") && !clean.contains(" toward ") && bareTurnRegex.matches(clean)
        ) {
            return true
        }
        return false
    }

    private fun computeWakeSignal(
        maneuver: String,
        streetOrInst: String,
        distanceMeters: Double
    ): WakeSignal {
        val isRealTurn = maneuver != "straight" && maneuver != "slight-left" &&
            maneuver != "slight-right" && maneuver != "idle"
        if (!isRealTurn) return WakeSignal(false, false, "", false)

        val baseKey = "${maneuver}_${streetOrInst.take(24)}"
        val isAlley = isNarrowAlleyTurn(maneuver, streetOrInst)
        val wakeAllTurns = SavedPlacesManager.isWakeAllTurnsEnabled(this)

        val bucketKey = when {
            maneuver == "arrive" && distanceMeters <= 35.0 -> "${baseKey}_arr"
            distanceMeters in 1.0..50.0 -> "${baseKey}_50"
            distanceMeters in 51.0..100.0 -> "${baseKey}_100"
            distanceMeters in 101.0..200.0 -> "${baseKey}_200"
            else -> return WakeSignal(false, false, "", isAlley)
        }

        // Reuse decision while staying inside the same checkpoint bucket so polls stay consistent
        if (bucketKey == lastWakeVibrateKey) {
            return WakeSignal(lastWakeScreenResult, true, bucketKey, isAlley)
        }

        // Screen wakes automatically ONLY when entering a narrow alley (once per alley turn), unless Wake Semua Belokan is ON
        val wakeScreen = when {
            wakeAllTurns -> bucketKey.endsWith("_200") || bucketKey.endsWith("_50") || bucketKey.endsWith("_arr")
            isAlley && baseKey != lastWokeAlleyBaseKey -> true
            else -> false
        }

        lastWakeVibrateKey = bucketKey
        lastWakeScreenResult = wakeScreen
        if (isAlley && wakeScreen) {
            lastWokeAlleyBaseKey = baseKey
        }
        return WakeSignal(wakeScreen = wakeScreen, vibrateNow = true, key = bucketKey, isAlley = isAlley)
    }

    private fun pushPayload(active: Boolean, forceMapRender: Boolean = false, skipMapRender: Boolean = false) {
        val wakePrimaryM = SavedPlacesManager.getWakeDistancePrimaryM(this)
        val wakeFinalM = SavedPlacesManager.getWakeDistanceFinalM(this)
        val wakeDurationMs = SavedPlacesManager.getWakeDurationSec(this) * 1000
        val alwaysOnDark = SavedPlacesManager.isAlwaysOnDarkEnabled(this)

        // Primary Mode: Google Maps Notification Sync (+ precise OSM polyline if user shared route!)
        val gmaps = GmapsNavState.get()
        if (SavedPlacesManager.isGmapsSyncEnabled(this) && gmaps.isFresh()) {
            val idleLimit = SavedPlacesManager.getSpeedLimitSetting(this).coerceAtLeast(0)
            val overspeed = idleLimit > 0 && currentSpeedKmh > idleLimit + 2
            val wakeSig = computeWakeSignal(
                gmaps.maneuver,
                gmaps.streetName.ifBlank { gmaps.instruction },
                gmaps.distanceToTurn.toDouble()
            )
            if (wakeSig.wakeScreen && wakeSig.key.isNotEmpty() && wakeSig.key != lastWakeKey) {
                lastWakeKey = wakeSig.key
                val glyph = maneuverGlyph(gmaps.maneuver)
                sendWakeBackupNotification(
                    "$glyph ${formatDistance(gmaps.distanceToTurn.toDouble())}",
                    gmaps.instruction.ifBlank { gmaps.streetName }
                )
            }

            // If user shared route from Google Maps into Z-Navigation, overlay the exact OSM blue curve!
            val sharedRouteGeom = activeRoute?.geometry
            val sharedDest = activeDestination
            val nowMs = System.currentTimeMillis()
            if (sharedRouteGeom != null && sharedDest != null && (nowMs - lastRerouteMs) > 10000L) {
                val (_, distToShared) = OsmRouter.findClosestPoint(currentLocation, sharedRouteGeom)
                if (distToShared > 40.0) {
                    lastRerouteMs = nowMs
                    rerouteActive(sharedDest)
                }
            }

            val json = JSONObject().apply {
                put("active", true)
                put("source", "gmaps")
                put("maneuver", gmaps.maneuver)
                put("distanceToTurn", gmaps.distanceToTurn)
                put("totalDistance", gmaps.remainingMeters)
                put("etaSeconds", gmaps.etaSeconds)
                put("speedKmh", currentSpeedKmh)
                put("speedLimit", idleLimit)
                put("overspeed", overspeed)
                put("streetName", gmaps.streetName)
                put("nextStreet", gmaps.streetName.ifBlank { gmaps.instruction })
                put("vehicle", "GMaps")
                put("arrivalTime", gmaps.arrivalTime)
                put("zoom", watchZoom)
                put("heading", currentHeading)
                put("mapSeq", NavLocalServer.getMapSeq())
                put("wakeNow", wakeSig.wakeScreen)
                put("vibrateNow", wakeSig.vibrateNow)
                put("isAlley", wakeSig.isAlley)
                put("wakeKey", wakeSig.key)
                put("rerouteSeq", rerouteAlertSeq)
                put("wakeDurationMs", wakeDurationMs)
                put("wakePrimaryM", wakePrimaryM)
                put("wakeFinalM", wakeFinalM)
                put("alwaysOnDark", alwaysOnDark)
                put("routePoints", JSONArray())
            }
            NavLocalServer.updatePayload(json.toString())
            if (!skipMapRender) {
                maybeRenderMapImage(
                    currentLocation,
                    currentHeading,
                    sharedRouteGeom,
                    forceMapRender,
                    maneuver = if (sharedRouteGeom.isNullOrEmpty()) gmaps.maneuver else "",
                    distanceToTurn = gmaps.distanceToTurn
                )
            }
            return
        }

        // Optional Fallback Mode: Built-in OSM/Valhalla Route
        val route = activeRoute
        if (!active || route == null || route.steps.isEmpty()) {
            val idleLimit = SavedPlacesManager.getSpeedLimitSetting(this).coerceAtLeast(0)
            val idleOverspeed = idleLimit > 0 && currentSpeedKmh > idleLimit + 2
            val json = JSONObject().apply {
                put("active", false)
                put("source", "idle")
                put("maneuver", "straight")
                put("distanceToTurn", 0)
                put("totalDistance", 0)
                put("etaSeconds", 0)
                put("speedKmh", currentSpeedKmh)
                put("speedLimit", idleLimit)
                put("overspeed", idleOverspeed)
                put("streetName", "")
                put("nextStreet", "")
                put("vehicle", selectedMode.shortLabel)
                put("arrivalTime", "")
                put("zoom", watchZoom)
                put("heading", currentHeading)
                put("mapSeq", NavLocalServer.getMapSeq())
                put("wakeNow", false)
                put("wakeKey", "")
                put("wakeDurationMs", wakeDurationMs)
                put("wakePrimaryM", wakePrimaryM)
                put("wakeFinalM", wakeFinalM)
                put("alwaysOnDark", alwaysOnDark)
                put("routePoints", JSONArray())
            }
            NavLocalServer.updatePayload(json.toString())
            if (!skipMapRender && (forceMapRender || NavLocalServer.getMapSeq() == 0)) {
                maybeRenderMapImage(currentLocation, currentHeading, null, force = true)
            }
            return
        }

        val (closestIdx, distToRoute) = OsmRouter.findClosestPoint(currentLocation, route.geometry)
        val dest = activeDestination
        val now = System.currentTimeMillis()
        if (distToRoute > 40.0 && dest != null && (now - lastRerouteMs) > 10000L) {
            lastRerouteMs = now
            rerouteActive(dest)
            return
        }

        // Advance step robustly using both polyline progress & physical proximity
        for (idx in (route.steps.size - 1) downTo (currentStepIndex + 1)) {
            val step = route.steps[idx]
            if (closestIdx >= step.shapeIndex || currentLocation.distanceToAsDouble(step.location) < 30.0) {
                currentStepIndex = idx
                break
            }
        }

        val currentStep = route.steps[currentStepIndex]
        val nextStep = route.steps.getOrNull(currentStepIndex + 1) ?: currentStep

        // Accurate single-ruler polyline distance to next turn
        val traveled = route.cumulativeMeters.getOrElse(closestIdx) { 0.0 }
        val nextStepCum = route.cumulativeMeters.getOrElse(nextStep.shapeIndex) { traveled }
        val polyDistToTurn = (nextStepCum - traveled).coerceAtLeast(0.0)
        val directDist = currentLocation.distanceToAsDouble(nextStep.location)
        val distToTurn = if (polyDistToTurn > 1.0) polyDistToTurn else directDist

        val totalGeomDist = route.cumulativeMeters.lastOrNull() ?: route.totalDistanceMeters
        val remainingDist = (totalGeomDist - traveled).coerceAtLeast(directDist)
        val progressRatio = if (totalGeomDist > 1.0) (remainingDist / totalGeomDist).coerceIn(0.0, 1.0) else 0.0
        val remainingTime = route.totalDurationSeconds * progressRatio

        var effectiveHeading = currentHeading
        if (!hasValidBearing && route.geometry.size >= 2) {
            val nextVertexIdx = (closestIdx + 1).coerceAtMost(route.geometry.lastIndex)
            if (nextVertexIdx > closestIdx) {
                effectiveHeading = OsmRouter.bearingDegrees(
                    route.geometry[closestIdx],
                    route.geometry[nextVertexIdx]
                )
            }
        }

        val speedLimitKmh = computeSpeedLimitKmh(route, currentStep)
        val overspeed = speedLimitKmh > 0 && currentSpeedKmh > speedLimitKmh + 2

        if (overspeed && now - lastOverspeedSpeakMs > 20000L) {
            lastOverspeedSpeakMs = now
            speak("Perhatian, kecepatan melebihi batas $speedLimitKmh kilometer per jam")
        }

        val maneuver = nextStep.maneuver
        val arrivalStr = formatArrivalClock(remainingTime)
        val nextStreetLabel = nextStep.streetName.ifBlank { nextStep.instruction }
        val wakeSig = computeWakeSignal(maneuver, nextStreetLabel, distToTurn)
        if (wakeSig.wakeScreen && wakeSig.key.isNotEmpty() && wakeSig.key != lastWakeKey) {
            lastWakeKey = wakeSig.key
            val glyph = maneuverGlyph(maneuver)
            sendWakeBackupNotification(
                "$glyph ${formatDistance(distToTurn)}",
                nextStep.instruction
            )
        }

        val miniMapPoints = OsmRouter.projectNearbyRoutePoints(
            userPos = currentLocation,
            headingDeg = effectiveHeading,
            route = route.geometry
        )

        val json = JSONObject().apply {
            put("active", true)
            put("source", "osm")
            put("maneuver", maneuver)
            put("distanceToTurn", distToTurn.toInt())
            put("totalDistance", remainingDist.toInt())
            put("etaSeconds", remainingTime.toInt())
            put("speedKmh", currentSpeedKmh)
            put("speedLimit", speedLimitKmh)
            put("overspeed", overspeed)
            put("streetName", currentStep.streetName)
            put("nextStreet", nextStreetLabel)
            put("vehicle", route.mode.shortLabel)
            put("arrivalTime", arrivalStr)
            put("zoom", watchZoom)
            put("heading", effectiveHeading)
            put("mapSeq", NavLocalServer.getMapSeq())
            put("wakeNow", wakeSig.wakeScreen)
            put("vibrateNow", wakeSig.vibrateNow)
            put("isAlley", wakeSig.isAlley)
            put("wakeKey", wakeSig.key)
            put("rerouteSeq", rerouteAlertSeq)
            put("wakeDurationMs", wakeDurationMs)
            put("wakePrimaryM", wakePrimaryM)
            put("wakeFinalM", wakeFinalM)
            put("alwaysOnDark", alwaysOnDark)
            put("routePoints", miniMapPoints)
        }
        NavLocalServer.updatePayload(json.toString())

        if (!skipMapRender) {
            maybeRenderMapImage(currentLocation, effectiveHeading, route.geometry, forceMapRender, distanceToTurn = distToTurn.toInt())
        }
        handleTurnAlerts(nextStep, distToTurn)

        runOnUiThread {
            tvNavArrow.text = maneuverGlyph(maneuver)
            tvNavDistance.text = formatDistance(distToTurn)
            tvNavInstruction.text = nextStep.instruction

            if (speedLimitKmh > 0) {
                tvPhoneSpeedLimit.visibility = View.VISIBLE
                tvPhoneSpeedLimit.text = speedLimitKmh.toString()
                tvPhoneSpeedLimit.setTextColor(
                    if (overspeed) Color.parseColor("#D50000") else Color.parseColor("#0B0F14")
                )
            } else {
                tvPhoneSpeedLimit.visibility = View.GONE
            }

            tvActiveEta.text = "${formatDuration(remainingTime)} (${formatDistance(remainingDist)})"
            val watchLabel = if (NavLocalServer.isWatchConnected()) "⌚ Active 2 ✓" else "⌚ Menunggu"
            val speedWarn = if (overspeed) "⚠️ " else ""
            tvActiveMeta.text = "${speedWarn}Tiba $arrivalStr • $currentSpeedKmh km/j • ${route.mode.shortLabel} • $watchLabel"
            tvActiveMeta.setTextColor(
                if (overspeed) Color.parseColor("#FF5252") else Color.parseColor("#9FB3C8")
            )
        }
    }

    private fun rerouteActive(dest: GeoPoint) {
        rerouteAlertSeq++
        val mode = activeRoute?.mode ?: selectedMode
        val noTolls = avoidTolls || mode == VehicleMode.MOTORCYCLE
        speak("Menghitung ulang rute")
        thread {
            val routes = OsmRouter.fetchRoutes(currentLocation, dest, mode, noTolls)
            val best = routes.firstOrNull() ?: return@thread
            activeRoute = best
            currentStepIndex = 0
            previewRoutes = routes
            selectedRouteIdx = 0
            runOnUiThread { renderPreviewRoutesOnMap() }
            pushPayload(active = true, forceMapRender = true)
        }
    }

    private fun handleTurnAlerts(nextStep: NavStep, distToTurn: Double) {
        val baseKey = "${nextStep.shapeIndex}_${nextStep.maneuver}"

        // Indonesian Voice Guidance (TTS) — only for optional OSM route mode
        if (voiceEnabled && ttsReady) {
            when {
                nextStep.maneuver == "arrive" && distToTurn <= 35.0 && lastSpokenKey != "${baseKey}_arr" -> {
                    lastSpokenKey = "${baseKey}_arr"
                    speak("Anda telah tiba di tujuan")
                }
                distToTurn <= 45.0 && lastSpokenKey != "${baseKey}_45" -> {
                    lastSpokenKey = "${baseKey}_45"
                    speak(nextStep.instruction)
                }
                distToTurn in 120.0..180.0 && lastSpokenKey != "${baseKey}_150" && lastSpokenKey != "${baseKey}_45" -> {
                    lastSpokenKey = "${baseKey}_150"
                    speak("Dalam 150 meter, ${nextStep.instruction}")
                }
            }
        }
    }

    private fun createWakeNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                WAKE_CHANNEL_ID,
                "Auto-Wake Belokan (Active 2)",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Notifikasi backup opsional untuk membangunkan layar Amazfit Active 2 sebelum belokan"
                enableVibration(true)
            }
            mgr.createNotificationChannel(channel)
        }
    }

    private fun sendWakeBackupNotification(title: String, body: String) {
        if (!SavedPlacesManager.isWakeBackupNotifEnabled(this)) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ActivityCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        try {
            val mgr = getSystemService(NotificationManager::class.java)
            val notif = NotificationCompat.Builder(this, WAKE_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_directions)
                .setContentTitle(title)
                .setContentText(body)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
                .setOnlyAlertOnce(false)
                .setAutoCancel(true)
                .build()
            mgr.notify(WAKE_NOTIF_ID, notif)
        } catch (_: Exception) {
        }
    }

    private fun speak(text: String) {
        // Never talk over Google Maps TWS guidance when Google Maps Sync is enabled
        if (SavedPlacesManager.isGmapsSyncEnabled(this)) return
        if (!voiceEnabled || !ttsReady) return
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "nav_${System.currentTimeMillis()}")
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val candidates = listOf(Locale("id", "ID"), Locale("in", "ID"), Locale.getDefault())
            for (loc in candidates) {
                val res = tts?.setLanguage(loc)
                if (res != null && res != TextToSpeech.LANG_MISSING_DATA && res != TextToSpeech.LANG_NOT_SUPPORTED) {
                    ttsReady = true
                    return
                }
            }
            ttsReady = false
        }
    }

    private fun maybeRenderMapImage(
        userPos: GeoPoint,
        headingDeg: Double,
        routeGeom: List<GeoPoint>?,
        force: Boolean,
        maneuver: String = "",
        distanceToTurn: Int = 0
    ) {
        if (isRenderingMap) {
            if (force || watchZoom != lastMapZoom) {
                pendingForcedRender = true
            }
            return
        }
        val now = System.currentTimeMillis()
        // Adaptive cadence: sharp 1.5s/10m within 500m of a turn, battery-saving 6s/35m on long straights
        val nearTurn = distanceToTurn in 1..500
        val minDistM = if (nearTurn) 10.0 else 35.0
        val minIntervalMs = if (nearTurn) 1500L else 6000L

        val prevPos = lastMapPos
        val moved = prevPos == null || userPos.distanceToAsDouble(prevPos) >= minDistM
        val rawDiff = abs(headingDeg - lastMapHeading) % 360.0
        val headingDiff = if (rawDiff > 180.0) 360.0 - rawDiff else rawDiff
        val rotated = lastMapHeading < -100.0 || headingDiff >= 18.0
        val zoomChanged = watchZoom != lastMapZoom
        val themeChanged = darkMapMode != lastMapDark
        val maneuverChanged = maneuver != lastMapManeuver
        val elapsed = now - lastMapRenderMs

        if (!force && !zoomChanged && !themeChanged && !maneuverChanged && ((!moved && !rotated) || elapsed < minIntervalMs)) {
            return
        }

        isRenderingMap = true
        lastMapRenderMs = now
        lastMapPos = GeoPoint(userPos.latitude, userPos.longitude)
        lastMapHeading = headingDeg
        lastMapZoom = watchZoom
        lastMapDark = darkMapMode
        lastMapManeuver = maneuver

        val z = watchZoom
        val dark = darkMapMode
        thread(isDaemon = true, name = "NavMapRender") {
            try {
                val png = NavMapRenderer.renderMapPng(
                    userPos,
                    headingDeg,
                    routeGeom,
                    zoom = z,
                    darkMode = dark,
                    maneuver = maneuver,
                    distanceToTurn = distanceToTurn
                )
                if (png != null && png.isNotEmpty()) {
                    NavLocalServer.updateMapPng(png)
                    uiHandler.post {
                        pushPayload(active = isNavigating, forceMapRender = false, skipMapRender = true)
                    }
                }
            } finally {
                isRenderingMap = false
                if (pendingForcedRender) {
                    pendingForcedRender = false
                    uiHandler.post {
                        if (!isFinishing && !isDestroyed) {
                            pushPayload(active = isNavigating, forceMapRender = true)
                        }
                    }
                }
            }
        }
    }

    private fun refreshStatusLabels() {
        val watchBadge = if (NavLocalServer.isWatchConnected()) {
            "⌚ Active 2 ✓"
        } else {
            "⌚ Menunggu Active 2"
        }
        val gmapsBadge = when {
            !SavedPlacesManager.isGmapsSyncEnabled(this) -> "OSM"
            !GmapsNavState.isNotificationAccessEnabled(this) -> "⚠️ Izin GMaps"
            GmapsNavState.get().isFresh() -> "GMaps Live ✓"
            else -> "GMaps Siap"
        }
        val gpsBadge = if (hasLocationFix) "GPS ✓" else "GPS..."
        val tileErr = NavMapRenderer.getLastFetchError()
        val tileHint = if (NavMapRenderer.getLoadedTileCount() == 0 && tileErr.isNotEmpty()) {
            " • ⚠️ Peta: $tileErr"
        } else {
            ""
        }
        tvIdleStatus.text = "$watchBadge • $gmapsBadge • $gpsBadge$tileHint"
    }

    private fun showRecentSearches() {
        val prefs = getSharedPreferences("nav_recent", Context.MODE_PRIVATE)
        val raw = prefs.getString("items", "[]") ?: "[]"
        val arr = try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
        suggestions.clear()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val pt = GeoPoint(o.getDouble("lat"), o.getDouble("lon"))
            suggestions.add(
                PlaceSuggestion(
                    name = o.getString("name"),
                    subtitle = "Riwayat • " + o.optString("sub", ""),
                    location = pt,
                    distanceMeters = if (hasLocationFix) currentLocation.distanceToAsDouble(pt) else null
                )
            )
        }
        suggestionAdapter.notifyDataSetChanged()
        lvSuggestions.visibility = if (suggestions.isNotEmpty()) View.VISIBLE else View.GONE
    }

    private fun saveRecentPlace(item: PlaceSuggestion) {
        val prefs = getSharedPreferences("nav_recent", Context.MODE_PRIVATE)
        val raw = prefs.getString("items", "[]") ?: "[]"
        val old = try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
        val updated = JSONArray()
        updated.put(JSONObject().apply {
            put("name", item.name)
            put("sub", item.subtitle.removePrefix("Riwayat • "))
            put("lat", item.location.latitude)
            put("lon", item.location.longitude)
        })
        for (i in 0 until old.length()) {
            val o = old.getJSONObject(i)
            if (o.optString("name") != item.name && updated.length() < 6) {
                updated.put(o)
            }
        }
        prefs.edit().putString("items", updated.toString()).apply()
    }

    private fun requestPermissionsAndStart() {
        val needed = mutableListOf<String>()
        val fine = ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) {
            needed.add(Manifest.permission.ACCESS_FINE_LOCATION)
            needed.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ActivityCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (needed.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, needed.toTypedArray(), 1001)
        }
        if (fine || coarse) {
            startLocationUpdates()
            startNavServiceSafely("Siap terhubung ke Amazfit Active 2")
        }
    }

    private fun startNavServiceSafely(text: String) {
        try {
            NavForegroundService.start(this, text)
        } catch (_: Exception) {
            NavLocalServer.start()
        }
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {
        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
        try { locationManager.removeUpdates(this) } catch (_: Exception) {}

        val providers = mutableListOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            providers.add(0, LocationManager.FUSED_PROVIDER)
        }

        var bestLast: Location? = null
        for (provider in providers) {
            try {
                if (locationManager.isProviderEnabled(provider)) {
                    locationManager.requestLocationUpdates(provider, 1000L, 2f, this)
                }
                val last = locationManager.getLastKnownLocation(provider)
                if (last != null && (bestLast == null || last.time > bestLast.time)) {
                    bestLast = last
                }
            } catch (_: Exception) {}
        }
        bestLast?.let { onLocationChanged(it) }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1001) {
            val granted = ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
            if (granted) {
                startLocationUpdates()
                startNavServiceSafely("Siap terhubung ke Amazfit Active 2")
            }
        }
    }

    private fun showGuideDialog() {
        AlertDialog.Builder(this)
            .setTitle("Panduan Z-Navigation (Active 2 Round)")
            .setMessage(
                """
                1. Mode Utama (Google Maps Sync): buka ⚙️ Pengaturan → aktifkan Izin Akses Notifikasi Android. Mulai navigasi di Google Maps + TWS seperti biasa — jam otomatis menampilkan peta jalan OSM realtime + panah belok & jarak dari Google Maps (TTS aplikasi dibisukan otomatis).
                2. Auto-Wake Hemat Baterai: secara default layar jam redup/mati di jalan lurus dan otomatis menyala + bergetar (2× kiri, 3× kanan) saat masuk jarak wake (default 200 m & 50 m). Jarak dan durasi nyala bisa diatur di ⚙️ Pengaturan.
                3. Always-On Dark Mode (Opsional): bisa diaktifkan di ⚙️ Pengaturan jika ingin layar dark mode AMOLED tetap menyala selama navigasi.
                4. Mode Cadangan (Routing OSM): cari tujuan di kolom atas, tekan lama peta, atau pakai pintasan 🏠 Rumah / 🏢 Kantor / ⭐ Favorit saat tidak membuka Google Maps.
                5. Peta Offline: tekan "📥 Offline" saat pratinjau rute atau unduh area sekitar (3.5 km) di ⚙️ Pengaturan agar gang/jalan tetap tampil saat sinyal hilang.
                6. Ketuk area peta di jam kapan saja untuk membangunkan layar & menyegarkan posisi.
                """.trimIndent()
            )
            .setPositiveButton("Mengerti", null)
            .show()
    }

    private fun hideKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        currentFocus?.let { imm.hideSoftInputFromWindow(it.windowToken, 0) }
    }

    private fun formatDistance(meters: Double): String {
        return if (meters >= 1000.0) String.format(Locale.US, "%.1f km", meters / 1000.0)
        else "${meters.toInt()} m"
    }

    private fun formatDuration(seconds: Double): String {
        val mins = (seconds / 60.0).toInt().coerceAtLeast(1)
        return if (mins >= 60) "${mins / 60} j ${mins % 60} mnt" else "$mins mnt"
    }

    private fun formatArrivalClock(secondsFromNow: Double): String {
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        return fmt.format(Date(System.currentTimeMillis() + (secondsFromNow * 1000).toLong()))
    }

    private fun maneuverGlyph(m: String): String = when (m) {
        "turn-left" -> "↰"
        "turn-right" -> "↱"
        "sharp-left" -> "↙"
        "sharp-right" -> "↘"
        "slight-left" -> "↖"
        "slight-right" -> "↗"
        "uturn" -> "↶"
        "roundabout" -> "⟲"
        "arrive" -> "⚑"
        else -> "↑"
    }

    inner class SuggestionAdapter : BaseAdapter() {
        override fun getCount(): Int = suggestions.size
        override fun getItem(position: Int): PlaceSuggestion = suggestions[position]
        override fun getItemId(position: Int): Long = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val v = convertView ?: LayoutInflater.from(this@MainActivity)
                .inflate(R.layout.item_suggestion, parent, false)
            val item = suggestions[position]
            v.findViewById<TextView>(R.id.tvPlaceName).text = item.name
            v.findViewById<TextView>(R.id.tvPlaceSub).text = item.subtitle
            val distTv = v.findViewById<TextView>(R.id.tvPlaceDist)
            distTv.text = item.distanceMeters?.let { formatDistance(it) } ?: ""
            return v
        }
    }

    override fun onResume() {
        super.onResume()
        mapView.onResume()
        refreshStatusLabels()
        pushPayload(active = isNavigating, forceMapRender = false)
    }

    override fun onPause() {
        super.onPause()
        mapView.onPause()
    }

    override fun onDestroy() {
        super.onDestroy()
        GmapsNavState.onUpdate = null
        uiHandler.removeCallbacks(statusTicker)
        tts?.stop()
        tts?.shutdown()
        if (::locationManager.isInitialized) {
            locationManager.removeUpdates(this)
        }
        if (!isNavigating) {
            NavForegroundService.stop(this)
            NavLocalServer.stop()
        }
    }
}
