package id.amazfit.navcompanion

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference
import java.util.regex.Pattern
import kotlin.math.roundToInt

data class GmapsNavSnapshot(
    val active: Boolean = false,
    val maneuver: String = "straight",
    val distanceToTurn: Int = 0,
    val instruction: String = "",
    val streetName: String = "",
    val etaSeconds: Int = 0,
    val remainingMeters: Int = 0,
    val arrivalTime: String = "",
    val updatedAtMs: Long = 0L
) {
    fun isFresh(maxAgeMs: Long = 35_000L): Boolean {
        return active && updatedAtMs > 0L && (System.currentTimeMillis() - updatedAtMs) <= maxAgeMs
    }
}

object GmapsNavState {
    private val ref = AtomicReference(GmapsNavSnapshot())
    @Volatile var onUpdate: ((GmapsNavSnapshot) -> Unit)? = null

    fun get(): GmapsNavSnapshot = ref.get()

    fun update(snapshot: GmapsNavSnapshot) {
        ref.set(snapshot)
        onUpdate?.invoke(snapshot)
    }

    fun clear() {
        val current = ref.get()
        if (current.active) {
            update(GmapsNavSnapshot(active = false, updatedAtMs = System.currentTimeMillis()))
        }
    }

    fun isNotificationAccessEnabled(context: Context): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners"
        ) ?: return false
        val flat = ComponentName(context, GmapsNotificationListener::class.java).flattenToString()
        val shortFlat = ComponentName(context, GmapsNotificationListener::class.java).flattenToShortString()
        return enabled.split(':').any { it.equals(flat, ignoreCase = true) || it.equals(shortFlat, ignoreCase = true) }
    }
}

class GmapsNotificationListener : NotificationListenerService() {

    companion object {
        const val GMAPS_PACKAGE = "com.google.android.apps.maps"

        private val DIST_PATTERN: Pattern = Pattern.compile(
            """(\d+(?:[.,]\d+)?)\s*(km|meter|m)\b""",
            Pattern.CASE_INSENSITIVE
        )
        private val ETA_HOUR_MIN_PATTERN: Pattern = Pattern.compile(
            """(\d+)\s*(?:jam|j|hr|h)\s*(\d+)\s*(?:mnt|menit|min|m)\b""",
            Pattern.CASE_INSENSITIVE
        )
        private val ETA_MIN_PATTERN: Pattern = Pattern.compile(
            """(\d+)\s*(?:mnt|menit|min)\b""",
            Pattern.CASE_INSENSITIVE
        )
        private val CLOCK_PATTERN: Pattern = Pattern.compile(
            """\b(\d{1,2}[:.]\d{2})\b"""
        )

        /**
         * Exposed for deterministic parsing tests.
         */
        fun parseFromTexts(
            title: String,
            text: String,
            subText: String = "",
            category: String? = null,
            nowMs: Long = System.currentTimeMillis()
        ): GmapsNavSnapshot? {
            val cleanTitle = title.replace('\u00A0', ' ').replace('\n', ' ').trim()
            val cleanText = text.replace('\u00A0', ' ').replace('\n', ' ').trim()
            val cleanSub = subText.replace('\u00A0', ' ').replace('\n', ' ').trim()

            if (cleanTitle.isEmpty() && cleanText.isEmpty()) return null

            val combined = "$cleanTitle $cleanText".trim()
            val combinedLower = combined.lowercase(Locale.ROOT)
            val isNavCategory = category == Notification.CATEGORY_NAVIGATION
            val distFromTitle = parseDistanceMeters(cleanTitle)
            val distFromText = parseDistanceMeters(cleanText)
            val hasDistance = distFromTitle != null || distFromText != null
            val hasNavKeyword = hasManeuverKeyword(combinedLower)

            // Ignore promotional / traffic summary / location sharing notifications
            if (!isNavCategory && !(hasDistance && hasNavKeyword)) {
                return null
            }

            val distanceToTurn = distFromTitle ?: distFromText ?: 0
            val maneuver = parseManeuver(combinedLower)

            // Prefer street/direction from text; fallback to title with leading distance stripped
            val strippedTitle = cleanTitle
                .replace(Regex("""^\s*\d+(?:[.,]\d+)?\s*(?:km|meter|m)\b[\s\-·•:]*""", RegexOption.IGNORE_CASE), "")
                .trim()
            val instruction = when {
                cleanText.isNotEmpty() -> cleanText
                strippedTitle.isNotEmpty() -> strippedTitle
                else -> cleanTitle
            }
            val streetName = extractStreetName(instruction).ifBlank { instruction }

            val meta = "$cleanSub $cleanText"
            val etaSeconds = parseEtaSeconds(cleanSub) ?: 0
            val remainingMeters = parseRemainingMeters(cleanSub) ?: 0
            val arrivalClock = CLOCK_PATTERN.matcher(meta).let { m ->
                if (m.find()) m.group(1)?.replace('.', ':') ?: "" else ""
            }

            return GmapsNavSnapshot(
                active = true,
                maneuver = maneuver,
                distanceToTurn = distanceToTurn,
                instruction = instruction.take(80),
                streetName = streetName.take(48),
                etaSeconds = etaSeconds,
                remainingMeters = remainingMeters,
                arrivalTime = arrivalClock,
                updatedAtMs = nowMs
            )
        }

        private fun hasManeuverKeyword(lower: String): Boolean {
            return lower.contains("belok") ||
                lower.contains("kiri") ||
                lower.contains("kanan") ||
                lower.contains("lurus") ||
                lower.contains("terus") ||
                lower.contains("putar balik") ||
                lower.contains("balik arah") ||
                lower.contains("bundaran") ||
                lower.contains("tiba") ||
                lower.contains("sampai") ||
                lower.contains("menuju") ||
                lower.contains("turn ") ||
                lower.contains("left") ||
                lower.contains("right") ||
                lower.contains("straight") ||
                lower.contains("head ") ||
                lower.contains("continue") ||
                lower.contains("u-turn") ||
                lower.contains("u turn") ||
                lower.contains("roundabout") ||
                lower.contains("exit") ||
                lower.contains("arrived") ||
                lower.contains("destination")
        }

        private fun parseManeuver(lower: String): String = when {
            lower.contains("tiba di") ||
                lower.contains("telah tiba") ||
                lower.contains("tujuan di") ||
                lower.contains("you have arrived") ||
                lower.contains("arrived at") ||
                lower.contains("arrived") -> "arrive"

            lower.contains("putar balik") ||
                lower.contains("balik arah") ||
                lower.contains("u-turn") ||
                lower.contains("u turn") -> "uturn"

            lower.contains("bundaran") ||
                lower.contains("roundabout") ||
                lower.contains("rotary") -> "roundabout"

            lower.contains("tajam ke kiri") ||
                lower.contains("tajam kiri") ||
                lower.contains("sharp left") -> "sharp-left"

            lower.contains("tajam ke kanan") ||
                lower.contains("tajam kanan") ||
                lower.contains("sharp right") -> "sharp-right"

            lower.contains("agak ke kiri") ||
                lower.contains("agak kiri") ||
                lower.contains("tetap di kiri") ||
                lower.contains("jalur kiri") ||
                lower.contains("slight left") ||
                lower.contains("keep left") ||
                lower.contains("bear left") -> "slight-left"

            lower.contains("agak ke kanan") ||
                lower.contains("agak kanan") ||
                lower.contains("tetap di kanan") ||
                lower.contains("jalur kanan") ||
                lower.contains("slight right") ||
                lower.contains("keep right") ||
                lower.contains("bear right") -> "slight-right"

            lower.contains("belok kiri") ||
                lower.contains("belok ke kiri") ||
                lower.contains("ke kiri") ||
                lower.contains("turn left") ||
                Regex("""\bleft\b""").containsMatchIn(lower) -> "turn-left"

            lower.contains("belok kanan") ||
                lower.contains("belok ke kanan") ||
                lower.contains("ke kanan") ||
                lower.contains("turn right") ||
                Regex("""\bright\b""").containsMatchIn(lower) -> "turn-right"

            else -> "straight"
        }

        private fun parseDistanceMeters(raw: String): Int? {
            if (raw.isBlank()) return null
            val matcher = DIST_PATTERN.matcher(raw)
            if (!matcher.find()) return null
            val numStr = matcher.group(1)?.replace(',', '.') ?: return null
            val unit = matcher.group(2)?.lowercase(Locale.ROOT) ?: return null
            val value = numStr.toDoubleOrNull() ?: return null
            return if (unit == "km") (value * 1000.0).roundToInt() else value.roundToInt()
        }

        private fun parseRemainingMeters(subText: String): Int? {
            if (subText.isBlank()) return null
            val parts = subText.split('·', '•', '|')
            for (part in parts) {
                val d = parseDistanceMeters(part)
                if (d != null) return d
            }
            return null
        }

        private fun parseEtaSeconds(subText: String): Int? {
            if (subText.isBlank()) return null
            val hm = ETA_HOUR_MIN_PATTERN.matcher(subText)
            if (hm.find()) {
                val h = hm.group(1)?.toIntOrNull() ?: 0
                val m = hm.group(2)?.toIntOrNull() ?: 0
                return (h * 3600) + (m * 60)
            }
            val mm = ETA_MIN_PATTERN.matcher(subText)
            if (mm.find()) {
                val m = mm.group(1)?.toIntOrNull() ?: 0
                return m * 60
            }
            return null
        }

        private fun extractStreetName(instruction: String): String {
            val patterns = listOf(
                Regex("""\b(?:ke|menuju|toward|towards|onto|into)\s+(.+)$""", RegexOption.IGNORE_CASE)
            )
            for (p in patterns) {
                val match = p.find(instruction)
                if (match != null) {
                    val candidate = match.groupValues[1].trim()
                    if (candidate.length >= 2) return candidate
                }
            }
            return instruction.trim()
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        scanActiveNotifications()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null || sbn.packageName != GMAPS_PACKAGE) return
        val snapshot = parseNotification(sbn) ?: return
        GmapsNavState.update(snapshot)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null || sbn.packageName != GMAPS_PACKAGE) return
        // Re-check if another active Google Maps nav notification is still showing
        if (!scanActiveNotifications()) {
            GmapsNavState.clear()
        }
    }

    private fun scanActiveNotifications(): Boolean {
        val list = try {
            activeNotifications
        } catch (_: Exception) {
            return false
        } ?: return false

        for (sbn in list) {
            if (sbn.packageName != GMAPS_PACKAGE) continue
            val snapshot = parseNotification(sbn) ?: continue
            GmapsNavState.update(snapshot)
            return true
        }
        return false
    }

    private fun parseNotification(sbn: StatusBarNotification): GmapsNavSnapshot? {
        val n = sbn.notification ?: return null
        val extras = n.extras ?: return null
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val text = bigText.ifBlank { extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty() }
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()

        return parseFromTexts(
            title = title,
            text = text,
            subText = subText,
            category = n.category
        )
    }
}
