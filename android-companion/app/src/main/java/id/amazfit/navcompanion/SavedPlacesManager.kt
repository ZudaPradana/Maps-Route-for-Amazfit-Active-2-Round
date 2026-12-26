package id.amazfit.navcompanion

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.osmdroid.util.GeoPoint

data class SavedPlace(
    val name: String,
    val subtitle: String,
    val lat: Double,
    val lon: Double
) {
    fun toGeoPoint(): GeoPoint = GeoPoint(lat, lon)

    fun toJson(): JSONObject = JSONObject().apply {
        put("name", name)
        put("sub", subtitle)
        put("lat", lat)
        put("lon", lon)
    }

    companion object {
        fun fromJson(o: JSONObject): SavedPlace = SavedPlace(
            name = o.optString("name", "Tempat"),
            subtitle = o.optString("sub", ""),
            lat = o.getDouble("lat"),
            lon = o.getDouble("lon")
        )
    }
}

object SavedPlacesManager {

    private const val PREF_NAME = "amazfit_nav_prefs"
    private const val KEY_HOME = "place_home"
    private const val KEY_WORK = "place_work"
    private const val KEY_FAVS = "place_favorites"
    private const val KEY_SPEED_LIMIT = "speed_limit_mode" // -1 = Auto OSM, 0 = Off, >0 = custom km/h

    // Z-Navigation (Amazfit Active 2 Round) riding settings
    private const val KEY_GMAPS_SYNC = "gmaps_sync_enabled"
    private const val KEY_ALWAYS_ON_DARK = "always_on_dark_enabled"
    private const val KEY_WAKE_ALL_TURNS = "wake_all_turns_enabled"
    private const val KEY_WAKE_DIST_PRIMARY = "wake_distance_primary_m"
    private const val KEY_WAKE_DIST_FINAL = "wake_distance_final_m"
    private const val KEY_WAKE_DURATION_SEC = "wake_duration_sec"
    private const val KEY_WAKE_BACKUP_NOTIF = "wake_backup_notif_enabled"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun getHome(ctx: Context): SavedPlace? {
        val raw = prefs(ctx).getString(KEY_HOME, null) ?: return null
        return try { SavedPlace.fromJson(JSONObject(raw)) } catch (_: Exception) { null }
    }

    fun setHome(ctx: Context, place: SavedPlace?) {
        prefs(ctx).edit().apply {
            if (place == null) remove(KEY_HOME) else putString(KEY_HOME, place.toJson().toString())
        }.apply()
    }

    fun getWork(ctx: Context): SavedPlace? {
        val raw = prefs(ctx).getString(KEY_WORK, null) ?: return null
        return try { SavedPlace.fromJson(JSONObject(raw)) } catch (_: Exception) { null }
    }

    fun setWork(ctx: Context, place: SavedPlace?) {
        prefs(ctx).edit().apply {
            if (place == null) remove(KEY_WORK) else putString(KEY_WORK, place.toJson().toString())
        }.apply()
    }

    fun getFavorites(ctx: Context): List<SavedPlace> {
        val raw = prefs(ctx).getString(KEY_FAVS, "[]") ?: "[]"
        val out = mutableListOf<SavedPlace>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                out.add(SavedPlace.fromJson(arr.getJSONObject(i)))
            }
        } catch (_: Exception) {}
        return out
    }

    fun addFavorite(ctx: Context, place: SavedPlace) {
        val list = getFavorites(ctx).filterNot { it.name.equals(place.name, ignoreCase = true) }.toMutableList()
        list.add(0, place)
        saveFavorites(ctx, list.take(20))
    }

    fun removeFavorite(ctx: Context, name: String) {
        val list = getFavorites(ctx).filterNot { it.name.equals(name, ignoreCase = true) }
        saveFavorites(ctx, list)
    }

    fun isFavorite(ctx: Context, name: String): Boolean {
        return getFavorites(ctx).any { it.name.equals(name, ignoreCase = true) }
    }

    private fun saveFavorites(ctx: Context, list: List<SavedPlace>) {
        val arr = JSONArray()
        for (p in list) arr.put(p.toJson())
        prefs(ctx).edit().putString(KEY_FAVS, arr.toString()).apply()
    }

    /** -1 = Auto (OSM/Valhalla), 0 = Off, >0 = fixed km/h limit (40, 50, 60, 80, 100) */
    fun getSpeedLimitSetting(ctx: Context): Int = prefs(ctx).getInt(KEY_SPEED_LIMIT, -1)

    fun setSpeedLimitSetting(ctx: Context, value: Int) {
        prefs(ctx).edit().putInt(KEY_SPEED_LIMIT, value).apply()
    }

    /** Primary mode: sync Google Maps notification turn-by-turn with live OSM watch map */
    fun isGmapsSyncEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_GMAPS_SYNC, true)

    fun setGmapsSyncEnabled(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_GMAPS_SYNC, enabled).apply()
    }

    /** Optional watch display mode: keep AMOLED dark screen always on during active nav */
    fun isAlwaysOnDarkEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_ALWAYS_ON_DARK, false)

    fun setAlwaysOnDarkEnabled(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_ALWAYS_ON_DARK, enabled).apply()
    }

    /** Optional: wake screen for all turns (default false = wake only on narrow alleys; 200/100/50m & reroute vibrate only) */
    fun isWakeAllTurnsEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_WAKE_ALL_TURNS, false)

    fun setWakeAllTurnsEnabled(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_WAKE_ALL_TURNS, enabled).apply()
    }

    /** First auto-wake distance threshold before turn (meters). Default 200m. */
    fun getWakeDistancePrimaryM(ctx: Context): Int =
        prefs(ctx).getInt(KEY_WAKE_DIST_PRIMARY, 200).coerceIn(100, 500)

    fun setWakeDistancePrimaryM(ctx: Context, meters: Int) {
        prefs(ctx).edit().putInt(KEY_WAKE_DIST_PRIMARY, meters.coerceIn(100, 500)).apply()
    }

    /** Final auto-wake distance threshold right before turn (meters). Default 50m. */
    fun getWakeDistanceFinalM(ctx: Context): Int =
        prefs(ctx).getInt(KEY_WAKE_DIST_FINAL, 50).coerceIn(20, 120)

    fun setWakeDistanceFinalM(ctx: Context, meters: Int) {
        prefs(ctx).edit().putInt(KEY_WAKE_DIST_FINAL, meters.coerceIn(20, 120)).apply()
    }

    /** How long watch screen stays awake after a turn wake trigger (seconds). Default 12s. */
    fun getWakeDurationSec(ctx: Context): Int =
        prefs(ctx).getInt(KEY_WAKE_DURATION_SEC, 12).coerceIn(5, 30)

    fun setWakeDurationSec(ctx: Context, seconds: Int) {
        prefs(ctx).edit().putInt(KEY_WAKE_DURATION_SEC, seconds.coerceIn(5, 30)).apply()
    }

    /** Optional backup high-priority notification to wake deeply sleeping watch screen */
    fun isWakeBackupNotifEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_WAKE_BACKUP_NOTIF, false)

    fun setWakeBackupNotifEnabled(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_WAKE_BACKUP_NOTIF, enabled).apply()
    }
}
