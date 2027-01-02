package io.github.michealsizemore1.beyondstride.run

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.util.Locale

/**
 * 🚴 Stride Spin rides → Activities (Jan 1 2027, indoor-bike cross-training). Reads the app's finished rides
 * (only if it's signed with the Sizemore key) and adds each one once as a "Ride", so training load and
 * New Years Resolutions see it. A ride deleted from Activities stays deleted.
 */
object SpinLink {
    private const val PKG = "com.sizemore.spin"

    /** Adds rides not added before. Returns how many. Call off the main thread. */
    @Synchronized
    fun sync(ctx: Context): Int {
        val authority = "$PKG.rides"
        if (!SizemoreSig.trusted(ctx, PKG, authority)) return 0
        val rides = try {
            ctx.contentResolver.query(Uri.parse("content://$authority"), null, null, null, null)
                ?.use { c -> if (c.moveToFirst()) JSONArray(c.getString(0)) else null }
        } catch (e: Exception) { null } ?: return 0
        val prefs = ctx.getSharedPreferences("spinlink", 0)
        val seen = prefs.getStringSet("ids", emptySet())!!.toMutableSet()
        val oldest = LocalDate.now().minusDays(90).toString()
        var added = 0
        val existing by lazy { ActivityStore.list(ctx) }
        for (i in 0 until rides.length()) {
            val r = rides.optJSONObject(i) ?: continue
            val id = r.optLong("id"); val date = r.optString("date"); val sec = r.optInt("sec")
            if (id <= 0 || sec < 60 || date < oldest || id.toString() in seen) continue
            seen += id.toString()
            // Already there (e.g. the watch also recorded it): a ride that day of about the same length.
            if (existing.any { ActivityStore.str(it, "date").take(10) == date && ActivityStore.str(it, "type") == "Ride" &&
                    Math.abs(seconds(ActivityStore.str(it, "duration")) - sec) < sec * 0.15 }) continue
            val a = JSONObject().put("id", id + 0.5).put("source", "stridespin").put("date", date)
                .put("title", r.optString("title", "Stride Spin")).put("type", "Ride").put("distance", r.optDouble("miles", 0.0))
                .put("duration", String.format(Locale.US, "%d:%02d:%02d", sec / 3600, sec / 60 % 60, sec % 60))
            if (r.optInt("avgHr") > 0) a.put("heartRate", r.optInt("avgHr"))
            if (r.optInt("rpe") > 0) a.put("rpe", r.optInt("rpe"))
            a.put("notes", "Indoor bike (Stride Spin)" + (if (r.optInt("maxHr") > 0) ", max HR ${r.optInt("maxHr")}" else ""))
            ActivityStore.save(ctx, a, emptyList()); added++
        }
        prefs.edit().putStringSet("ids", seen).apply()
        return added
    }

    private fun seconds(t: String) = t.split(":").fold(0.0) { s, x -> s * 60 + (x.trim().toDoubleOrNull() ?: 0.0) }
}
