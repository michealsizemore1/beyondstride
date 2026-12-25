package io.github.michealsizemore1.beyondstride.run

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/**
 * 🌱 Step 1 of retiring the Command Center code behind the Life tab (owner's go-ahead, Dec 6 2026): the Life screens SHOW
 * values from BeyondStride's own copy ([LifeStore], read by the Life*Data objects) instead of the Command Center's answer.
 *
 * Safety:
 *  · Every change is still made by the Command Center (its saves reach the copy through life-mirror.js).
 *  · Before a screen reads, [wrap] asks the page to send any queued saves (`__bsmFlush`), and the read runs on the copy's
 *    own thread after them ([LifeStore.after]), so a check you just ticked is already in the copy.
 *  · An area uses the copy only when the save listener is installed on this page load (the flush answered), the switch
 *    is on (System health → Options) and that area's 🌱 self-check has matched at least once and isn't failing now; otherwise it shows the Command Center's
 *    answer exactly as before. The self-checks keep comparing the two all the time.
 *  · Only values are swapped (states, texts, numbers, events); the layout data still comes from the Command Center.
 * Library switched Dec 25 2026 (owner, after its 🌱 check matched every load).
 */
object LifeRead {
    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences("liferead", 0)
    fun on(ctx: Context) = p(ctx).getBoolean("on", true)
    fun setOn(ctx: Context, v: Boolean) = p(ctx).edit().putBoolean("on", v).apply()

    enum class Area(val label: String) { DAILY("Daily"), WELL("Wellness"), REVIEWS("Reviews"), CALENDAR("Calendar"), BIBLE("Bible"), HABITS("Habits"), LIBRARY("Library") }
    private fun failing(ctx: Context, a: Area) = when (a) {
        Area.DAILY -> LifeDaily.failing(ctx); Area.WELL -> LifeWellnessData.failing(ctx); Area.REVIEWS -> LifeReviewData.failing(ctx)
        Area.CALENDAR -> LifeCalendarData.failing(ctx); Area.BIBLE -> LifeBibleData.failing(ctx); Area.HABITS -> LifeHabitsData.failing(ctx); Area.LIBRARY -> LifeLibraryData.failing(ctx) }
    private fun okAt(ctx: Context, a: Area) = when (a) {
        Area.DAILY -> LifeDaily.lastOk(ctx); Area.WELL -> LifeWellnessData.lastOk(ctx); Area.REVIEWS -> LifeReviewData.lastOk(ctx)
        Area.CALENDAR -> LifeCalendarData.lastOk(ctx); Area.BIBLE -> LifeBibleData.lastOk(ctx); Area.HABITS -> LifeHabitsData.lastOk(ctx); Area.LIBRARY -> LifeLibraryData.lastOk(ctx) }
    /** Whether [a] may show BeyondStride's copy right now ([hooked] = the flush answered on this page load). */
    // 👑 Dec 25 2026: BeyondStride's copy is the master, so every area shows it once the copy has data (no switch, no 🌱 comparisons).
    fun use(ctx: Context, a: Area, hooked: Boolean) = LifeStore.count(ctx) > 0

    /** JS expression → "1|<value>" (saves flushed, listener present) or "0|<value>"; null stays null. */
    fun wrap(expr: String) = "(function(){var h=0;try{if(window.__bsmFlush){__bsmFlush();h=1;}}catch(e){}var r=($expr);return r==null?null:(h+'|'+r);})()"
    /** Raw evaluateJavascript result of [wrap] → (hooked, value string). */
    fun unwrap(raw: String?): Pair<Boolean, String?> {
        val s = try { JSONTokener(raw ?: "null").nextValue() as? String } catch (e: Exception) { null } ?: return false to null
        val i = s.indexOf('|'); if (i < 0) return false to s
        return (s.substring(0, i) == "1") to s.substring(i + 1)
    }
    /** Reads with [block] after queued saves (only if [ok]), then calls [done] on the main thread (null = use the Command Center's answer). */
    fun <T> read(ctx: Context, ok: Boolean, block: (Context) -> T?, done: (T?) -> Unit) {
        if (!ok) { done(null); return }
        val app = ctx.applicationContext
        LifeStore.after { val v = try { block(app) } catch (e: Exception) { null }; CcEngine.ui.post { done(v) } }
        note(ctx)
    }
    private fun note(ctx: Context) = p(ctx).edit().putLong("at", System.currentTimeMillis()).apply()
    fun lastAt(ctx: Context) = p(ctx).getLong("at", 0L)
    fun info(ctx: Context): String {
        if (!on(ctx)) return "off (Command Center answers)"
        val bad = Area.values().filter { failing(ctx, it) }
        return "Daily, Wellness & Meditation, Reviews, Calendar, Bible, Habits and Library" + (if (bad.isEmpty()) "" else " · back on the Command Center: " + bad.joinToString { it.label })
    }

    // ── Value swaps (Command Center layout, BeyondStride's values) ──
    private fun byKey(a: JSONArray?, key: (JSONObject) -> String) = a?.let { (0 until it.length()).mapNotNull { i -> it.optJSONObject(i) }.associateBy(key) } ?: emptyMap()

    /** Daily: Focus text/state by id, checks' state by key|id (includes the Bible checks). */
    fun mergeDaily(cc: JSONObject, mine: JSONObject) {
        val mi = byKey(mine.optJSONArray("items")) { it.optString("id") }
        cc.optJSONArray("items")?.let { a -> for (i in 0 until a.length()) { val o = a.getJSONObject(i); val m = mi[o.optString("id")] ?: continue
            o.put("text", m.optString("text")).put("state", m.optString("state")) } }
        val mc = byKey(mine.optJSONArray("checks")) { it.optString("key") + "|" + it.optString("id") }
        cc.optJSONArray("checks")?.let { a -> for (i in 0 until a.length()) { val o = a.getJSONObject(i); val m = mc[o.optString("key") + "|" + o.optString("id")] ?: continue
            o.put("state", m.optString("state")) } }
    }
    /** Wellness: each check's state and its fields' values; Meditation: state, this week's minutes/sessions, scripture. */
    fun mergeWell(cc: JSONObject, well: JSONArray, med: JSONObject) {
        val mw = byKey(well) { it.optString("key") }
        cc.optJSONArray("wellness")?.let { a -> for (i in 0 until a.length()) { val o = a.getJSONObject(i); val m = mw[o.optString("key")] ?: continue
            o.put("state", m.optString("state"))
            val mf = byKey(m.optJSONArray("fields")) { it.optString("id") }
            o.optJSONArray("fields")?.let { f -> for (j in 0 until f.length()) { val x = f.getJSONObject(j); mf[x.optString("id")]?.let { x.put("value", it.optString("value")) } } } } }
        cc.optJSONObject("meditation")?.let { o -> o.put("state", med.optString("state")).put("weekMins", med.optDouble("weekMins")).put("weekSessions", med.optInt("weekSessions")).put("scripture", med.optString("scripture")) }
    }
    /** A review's fields: value by id (Weekly fields you're still typing — "unsaved" — keep the page's text). */
    fun mergeFields(cc: JSONObject?, mine: JSONObject) {
        val f = cc?.optJSONArray("fields") ?: return; val m = byKey(mine.optJSONArray("fields")) { it.optString("id") }
        for (i in 0 until f.length()) { val o = f.getJSONObject(i); if (o.optBoolean("unsaved")) continue; m[o.optString("id")]?.let { o.put("value", it.optString("value")) } }
    }
    /** Bible: the study card (status, label, passages, memory, step, plan, day) and the page's checks + Daily Bread text. */
    fun mergeBible(cc: JSONObject, info: JSONObject, page: JSONObject) {
        cc.optJSONObject("info")?.let { o -> listOf("status", "label", "passages", "memory", "step", "planType", "day", "planLabel").forEach { k -> o.put(k, info.optString(k)) } }
        cc.optJSONObject("page")?.let { o -> o.put("text", page.optString("text"))
            val c = o.optJSONObject("checks") ?: JSONObject().also { o.put("checks", it) }; val mc = page.optJSONObject("checks") ?: JSONObject()
            mc.keys().forEach { k -> c.put(k, mc.optString(k)) } }
    }
    /** Habits: header numbers and each habit's status, due, streak, rate, best, week and month strips. */
    fun mergeHabits(cc: JSONObject, mine: JSONObject) {
        listOf("due", "done", "momentum", "best", "perfect").forEach { k -> cc.put(k, mine.optInt(k)) }
        val mh = byKey(mine.optJSONArray("habits")) { it.optString("id") }
        cc.optJSONArray("habits")?.let { a -> for (i in 0 until a.length()) { val o = a.getJSONObject(i); val m = mh[o.optString("id")] ?: continue
            listOf("status", "week", "month").forEach { k -> o.put(k, m.optString(k)) }; listOf("streak", "rate", "best").forEach { k -> o.put(k, m.optInt(k)) }; o.put("due", m.optBoolean("due")) } }
    }
    /** Library: today's listening, the counts and the books (the week chart and finish-by plan stay the page's). */
    fun mergeLibrary(cc: JSONObject, mine: JSONObject) {
        listOf("state", "text", "time").forEach { k -> cc.put(k, mine.optString(k)) }
        listOf("count", "year").forEach { k -> cc.put(k, mine.optInt(k)) }
        cc.put("books", mine.optJSONArray("books") ?: JSONArray())
    }
    /** Calendar day: the training-plan items from the page, then your events and money dates from the copy. */
    fun mergeEvents(cc: JSONArray, mine: JSONArray): JSONArray {
        val out = JSONArray(); for (i in 0 until cc.length()) cc.optJSONObject(i)?.takeIf { it.optString("kind") == "training" }?.let { out.put(it) }
        for (i in 0 until mine.length()) out.put(mine.get(i)); return out
    }
}
