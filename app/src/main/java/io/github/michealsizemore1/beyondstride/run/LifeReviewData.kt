package io.github.michealsizemore1.beyondstride.run

import android.content.Context
import android.webkit.WebView
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/**
 * 🌱 Stage 5 of the Life tab's independence (Dec 5 2026): Reviews read from BeyondStride's own copy of the Life data
 * ([LifeStore]) — the Daily AI Review for any day (dayreview_<date>), the list of past reviews (with how each was
 * filled: autoDayRev_<date>) and the Weekly Review (review_<Sunday of the week>). Same as ccNative.reviewDay,
 * pastReviews and weekly in daily-planner-native.js.
 *
 * The Command Center is still in charge (nothing removed; typing and ✨ AI Fill still go through it). [check] compares
 * this reading with the Command Center's (at most every 10 minutes, from the Life tab) and records it (System health).
 */
object LifeReviewData {
    val REV = listOf("dayRevWins" to "Wins Today", "dayRevImprove" to "What to Improve", "dayRevFocus" to "Focus for Tomorrow", "dayRevLessons" to "Lessons Learned")
    val WREV = listOf("revWins" to "Wins This Week", "revImprove" to "What to Improve", "revFocus" to "Focus for Next Week", "revLessons" to "Lessons Learned")
    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences("lifereview", 0)
    private fun obj(ctx: Context, k: String) = try { LifeStore.get(ctx, k)?.let { JSONObject(it) } } catch (e: Exception) { null }
    private fun str(o: JSONObject?, k: String) = o?.opt(k)?.takeIf { it != JSONObject.NULL }?.toString() ?: ""

    /** The Daily AI Review of [date]: [{id, label, value}] (ccNative.reviewDay). */
    fun day(ctx: Context, date: String): JSONObject { val v = obj(ctx, "dayreview_$date")
        return JSONObject().put("date", date).put("fields", JSONArray().apply { REV.forEach { (id, l) -> put(JSONObject().put("id", id).put("label", l).put("value", str(v, id))) } }) }
    /** Every earlier day with a saved review, newest first: [{date, how, fields:[{label, value}]}] (ccNative.pastReviews). */
    fun past(ctx: Context): JSONArray {
        val t = LocalDate.now().toString()
        val list = LifeStore.keys(ctx).filter { it.startsWith("dayreview_") }.map { it.removePrefix("dayreview_") }
            .filter { Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(it) && it < t }.mapNotNull { d ->
                val v = obj(ctx, "dayreview_$d") ?: return@mapNotNull null
                val f = REV.map { (id, l) -> l to str(v, id) }; if (f.none { it.second.isNotBlank() }) return@mapNotNull null
                JSONObject().put("date", d).put("how", LifeStore.get(ctx, "autoDayRev_$d") ?: "").put("fields", JSONArray().apply { f.forEach { (l, x) -> put(JSONObject().put("label", l).put("value", x)) } })
            }.sortedByDescending { it.optString("date") }
        return JSONArray(list)
    }
    /** Sunday that starts the week [off] weeks from this one (Sunday weeks in the app). */
    fun weekStart(off: Int) = LocalDate.now().plusWeeks(off.toLong()).let { it.minusDays((it.dayOfWeek.value % 7).toLong()) }
    /** The saved Weekly Review for week [off]: [{id, label, value}]. */
    fun weekly(ctx: Context, off: Int): JSONObject { val ws = weekStart(off); val v = obj(ctx, "review_$ws")
        return JSONObject().put("week", ws.toString()).put("fields", JSONArray().apply { WREV.forEach { (id, l) -> put(JSONObject().put("id", id).put("label", l).put("value", str(v, id))) } }) }

    // ── Self-check against the Command Center ──
    fun lastOk(ctx: Context) = p(ctx).getLong("ok", 0L)
    fun failing(ctx: Context) = p(ctx).getLong("bad", 0L) > lastOk(ctx)
    fun info(ctx: Context) = p(ctx).getString("info", "") ?: ""
    private var at = 0L
    fun check(ctx: Context, web: WebView) {
        val now = System.currentTimeMillis(); if (now - at < 10 * 60_000L) return; at = now
        val app = ctx.applicationContext
        val js = "(function(){try{var t=(function(){var d=new Date();return d.getFullYear()+'-'+String(d.getMonth()+1).padStart(2,'0')+'-'+String(d.getDate()).padStart(2,'0');})();" +
            "var w=JSON.parse(ccNative.weekly());return JSON.stringify({past:JSON.parse(ccNative.pastReviews()),today:JSON.parse(ccNative.reviewDay(t)),week:w});}catch(e){return '';}})()"
        CcEngine.ui.postDelayed({ web.evaluateJavascript(js) { r ->
            val cc = try { JSONObject(LifeUi.str(r)) } catch (e: Exception) { null } ?: return@evaluateJavascript
            Thread { try {
                val diffs = ArrayList<String>()
                val tp = cc.optJSONArray("past") ?: JSONArray(); val mp = past(app)
                val tm = (0 until tp.length()).map { tp.getJSONObject(it) }.associateBy { it.optString("date") }
                val mm = (0 until mp.length()).map { mp.getJSONObject(it) }.associateBy { it.optString("date") }
                (tm.keys - mm.keys).take(2).forEach { diffs += "$it missing" }; (mm.keys - tm.keys).take(2).forEach { diffs += "$it extra" }
                tm.forEach { (d, t) -> val m = mm[d] ?: return@forEach
                    if (m.optString("how") != t.optString("how")) diffs += "$d how"
                    if (m.optJSONArray("fields").toString() != t.optJSONArray("fields").toString()) diffs += "$d text" }
                cc.optJSONObject("today")?.let { t -> if (day(app, t.optString("date")).optJSONArray("fields").toString() != t.optJSONArray("fields").toString()) diffs += "today's review" }
                cc.optJSONObject("week")?.let { w -> val m = weekly(app, w.optInt("off")).getJSONArray("fields")
                    val f = w.optJSONArray("fields") ?: JSONArray()
                    for (i in 0 until f.length()) { val o = f.getJSONObject(i); if (o.optBoolean("unsaved")) continue
                        val mine = (0 until m.length()).map { m.getJSONObject(it) }.firstOrNull { it.optString("id") == o.optString("id") }?.optString("value") ?: ""
                        if (mine != o.optString("value")) diffs += "weekly ${o.optString("label")}" } }
                val e = p(app).edit()
                if (diffs.isEmpty()) { val runs = p(app).getInt("runs", 0) + 1
                    e.putLong("ok", System.currentTimeMillis()).putInt("runs", runs).putString("info", "today's, ${tm.size} past and the weekly review match ($runs checks in a row)") }
                else e.putLong("bad", System.currentTimeMillis()).putInt("runs", 0).putString("info", "Differs: " + diffs.take(3).joinToString(", ") + (if (diffs.size > 3) " +${diffs.size - 3}" else ""))
                e.apply()
            } catch (e: Exception) { } }.start()
        } }, 2500L)
    }
}
