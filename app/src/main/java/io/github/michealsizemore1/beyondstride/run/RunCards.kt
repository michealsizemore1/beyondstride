package io.github.michealsizemore1.beyondstride.run

import android.content.Context
import org.json.JSONObject

/**
 * Short Activities cards (Dec 13 2026, owner: "one run has 2 sections — combine them", "let me revert if I don't like it").
 * When on (default), a run that has its own run page (recorded by BeyondStride) shows a short card in Activities:
 * key numbers, one conditions line, the execution score; tapping opens the run page, which holds everything else.
 * Off = the old full cards. Runs without a run page (Strava, Health Connect, typed) always show the full card.
 */
object RunCards {
    private fun p(ctx: Context) = ctx.getSharedPreferences("runcards", 0)
    fun short(ctx: Context) = p(ctx).getBoolean("short", true)
    fun setShort(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("short", on).apply()

    private val AUTO = Regex("^(TRAIL|READINESS \\(BEFORE RUN\\)|HEART RATE \\(.*\\)|POWER( \\(CP \\d+\\))?|AEROBIC DECOUPLING|ZONE 2|NEW PERSONAL BESTS|TRAINING LOAD|MILE SPLITS|LAPS|CONDITIONS|FORM)$")
    private val FOOTER = Regex("Recorded on Galaxy Watch \\([^)]*\\)")

    /** What you typed yourself: the notes minus the automatic summary BeyondStride writes (which stays saved for Ask AI and reviews). */
    fun ownNotes(notes: String): String {
        val f = FOOTER.find(notes) ?: return notes.trim()
        val before = notes.substring(0, f.range.first)
        val lines = before.split("\n")
        var cut = before.length; var pos = 0
        for (l in lines) { if (AUTO.matches(l.trim())) { cut = pos; break }; pos += l.length + 1 }
        return (before.substring(0, minOf(cut, before.length)).trim() + "\n\n" + notes.substring(f.range.last + 1).trim()).trim()
    }

    /** One conditions line for the short card. AQI only when it's above 50; heat acclimation only on warm runs (60°F+). */
    fun condLine(a: JSONObject, x: JSONObject, w: JSONObject?): List<Pair<String, Int?>> {
        val out = ArrayList<Pair<String, Int?>>()
        val temp = ActivityStore.str(a, "temp").toDoubleOrNull()?.takeIf { it != 0.0 } ?: w?.takeIf { it.has("tempF") }?.optDouble("tempF")
        temp?.let { out += "${Math.round(it)}°F" to null }
        ActivityStore.num(a, "humidity").takeIf { it > 0 }?.let { out += "${Math.round(it)}% humidity" to null }
        ActivityStore.num(a, "aqi").takeIf { it > 50 }?.let { v -> out += "AQI ${Math.round(v)}" to (if (v <= 100) 0xFFEAB308.toInt() else if (v <= 150) 0xFFF97316.toInt() else 0xFFEF4444.toInt()) }
        if (x.has("ha") && (temp ?: 0.0) >= 60) out += "Heat accl. ${x.optInt("ha")}%" to null
        w?.optJSONObject("sky")?.takeIf { !it.has("none") }?.let { s ->
            val fell = listOfNotNull(s.optDouble("snowIn").takeIf { it >= 0.05 }?.let { "snow" }, s.optDouble("rainIn").takeIf { it >= 0.01 }?.let { "rain" })
            var t = if (s.optInt("code", -1) >= 0) s.optString("label").replaceFirstChar { it.uppercase() } else fell.joinToString(", ").replaceFirstChar { it.uppercase() }
            if (fell.isNotEmpty() && !fell.any { t.lowercase().contains(it) }) t += " (" + fell.joinToString(", ") + ")"
            if (s.optDouble("rainBeforeIn") >= 0.02 || s.optDouble("snowBeforeIn") >= 0.1) t = if (t.isEmpty()) "Wet/slick" else "$t, wet/slick"
            if (t.isNotBlank()) out += t to null
        }
        w?.optJSONObject("windRun")?.takeIf { !it.has("none") }?.let { r -> out += "Into the wind ${r.optInt("pctHead")}%" to null }
        return out
    }
}
