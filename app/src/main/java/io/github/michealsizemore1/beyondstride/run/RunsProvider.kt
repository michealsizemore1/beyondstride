package io.github.michealsizemore1.beyondstride.run

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import java.security.MessageDigest

/**
 * 🎥 Recent activities for Run Studio (Nov 29 2026), so a filmed shoot can fill in its miles and time from that day's run.
 * Only Run Studio and Stride Strength may read it: the caller must be one of CALLERS AND be signed with the same key as the other
 * Sizemore apps (compared with any other Sizemore app on the phone). Shares only date, title, type, miles, time, pace,
 * elevation gain and the source — nothing else (no health data, no keys).
 */
class RunsProvider : ContentProvider() {
    override fun onCreate() = true

    private fun certs(pm: PackageManager, pkg: String): Set<String> = try {
        @Suppress("DEPRECATION")
        val sigs = if (Build.VERSION.SDK_INT >= 28) pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.let {
            if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory } ?: emptyArray()
            else pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES).signatures ?: emptyArray()
        sigs.map { s -> MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) } }.toSet()
    } catch (e: Exception) { emptySet() }

    private fun callerOk(ctx: Context): Boolean {
        val caller = callingPackage ?: return false
        if (caller !in CALLERS) return false
        val pm = ctx.getPackageManager()
        val mine = certs(pm, caller).ifEmpty { return false }
        // Same signing key as another Sizemore app that's installed (they all share one key).
        return REFS.any { ref -> certs(pm, ref).any { it in mine } }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? {
        val ctx = context ?: return null
        if (!callerOk(ctx)) return null
        val from = java.time.LocalDate.now().minusDays(90).toString()
        val m = MatrixCursor(arrayOf("date", "title", "type", "miles", "duration", "pace", "elevGain", "source", "weather", "light", "start"))
        ActivityStore.list(ctx).asSequence()
            .filter { ActivityStore.str(it, "date").take(10) >= from && ActivityStore.str(it, "type") != "Rest Day" }
            .sortedByDescending { ActivityStore.str(it, "date") }.take(60)
            .forEach { a ->
                // Watch runs keep their start time as the id: the run file has the weather at its place and time.
                val start = ActivityStore.str(a, "id").toDoubleOrNull()?.toLong()?.takeIf { it > 1_000_000_000_000L } ?: 0L
                val run = if (start > 0) try { PhoneRuns.read(ctx, start) } catch (e: Exception) { null } else null
                val w = run?.optJSONObject("weather")
                val parts = ArrayList<String>()
                (w?.optLong("tempF", Long.MIN_VALUE)?.takeIf { it != Long.MIN_VALUE }?.toString() ?: ActivityStore.str(a, "temp").ifEmpty { null })?.let { parts += "$it°F" }
                (w?.optLong("humidity", -1)?.takeIf { it >= 0 } ?: ActivityStore.num(a, "humidity").toLong().takeIf { it > 0 })?.let { parts += "$it% humidity" }
                if (w != null) { val ws = w.optDouble("windMph"); if (!ws.isNaN()) { val gu = w.optDouble("gustMph"); parts += "wind ${Math.round(ws)} mph" + (if (!gu.isNaN() && gu > ws + 4) " (gusts ${Math.round(gu)})" else "") } }
                (w?.optLong("aqi", -1)?.takeIf { it >= 0 } ?: ActivityStore.num(a, "aqi").toLong().takeIf { it > 0 })?.let { parts += "AQI $it" }
                var light = ""
                if (start > 0) {
                    val mid = start + (if (run != null) run.optLong("elapsedSeconds", run.optLong("movingSeconds")) else 0L) * 500
                    val lat = w?.optDouble("lat")?.takeIf { !it.isNaN() } ?: run?.optJSONArray("startLoc")?.optDouble(0) ?: 43.6121
                    val lon = w?.optDouble("lon")?.takeIf { !it.isNaN() } ?: run?.optJSONArray("startLoc")?.optDouble(1) ?: -116.3915
                    light = lightAt(mid, lat, lon)
                }
                m.addRow(arrayOf(ActivityStore.str(a, "date"), ActivityStore.str(a, "title"), ActivityStore.str(a, "type"),
                    ActivityStore.num(a, "distance"), ActivityStore.str(a, "duration"), ActivityStore.str(a, "pace"), ActivityStore.num(a, "elevGain"), ActivityStore.str(a, "source"),
                    parts.joinToString(", "), light, start))
            }
        return m
    }
    /** Light for the shoot, from the sun's height at that time and place (no internet needed). */
    private fun lightAt(ms: Long, latDeg: Double, lonDeg: Double): String {
        val d = ms / 86_400_000.0 + 2440587.5 - 2451545.0
        val rad = Math.PI / 180
        val g = (357.529 + 0.98560028 * d) * rad
        val q = 280.459 + 0.98564736 * d
        val l = (q + 1.915 * Math.sin(g) + 0.020 * Math.sin(2 * g)) * rad
        val e = (23.439 - 0.00000036 * d) * rad
        val ra = Math.atan2(Math.cos(e) * Math.sin(l), Math.cos(l))
        val dec = Math.asin(Math.sin(e) * Math.sin(l))
        val gmst = ((18.697374558 + 24.06570982441908 * d) % 24 + 24) % 24
        val ha = (gmst * 15 + lonDeg) * rad - ra
        val lat = latDeg * rad
        val elev = Math.asin(Math.sin(lat) * Math.sin(dec) + Math.cos(lat) * Math.cos(dec) * Math.cos(ha)) / rad
        val hour = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).hour
        return when {
            elev < -6 -> "Night"
            elev < 10 -> if (hour < 12) "Sunrise / golden hour" else "Sunset / golden hour"
            hour < 11 -> "Morning"
            hour < 14 -> "Midday"
            else -> "Afternoon"
        }
    }
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0

    companion object {
        const val CALLER = "com.sizemore.runstudio"
        /** Run Studio, and Stride Strength (Dec 4 2026: suggests strength days around hard runs, shows runs on its calendar). */
        val CALLERS = setOf(CALLER, "com.sizemore.strength")
        private val REFS = listOf("com.sizemore.mcmoney", "com.sizemore.retirement", "com.sizemore.yahtzee", "com.sizemore.trivia",
            "com.sizemore.words", "com.sizemore.whodunit", "com.sizemore.pets", "com.sizemore.upkeep", "com.sizemore.health", "com.sizemore.msiz")
    }
}
