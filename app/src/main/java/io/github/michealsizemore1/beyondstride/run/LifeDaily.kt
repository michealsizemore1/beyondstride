package io.github.michealsizemore1.beyondstride.run

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * 🌱 Stage 2 of the Life tab's independence (Dec 4 2026): Daily — Today's Focus (priority tasks + goals) and the daily
 * checks — read straight from BeyondStride's own copy of the Life data ([LifeStore]), with no Command Center code.
 *
 * The Command Center is still in charge (nothing removed): every change still goes through it. For now this is used to
 * (1) show the Daily cards at once while the Command Center is still starting, and (2) check itself: after each Daily
 * load, [check] compares what it reads with what the Command Center shows and records the result (System health).
 * Once it has matched for a good while, the Daily screen can read from here for good.
 *
 * Data: planner_<yyyy-mm-dd> = {<check key>: ''|green|black|purple|red, reviewCheck/prepJournalCheck: bool,
 * pt0t…dg2t: focus text, pt0c…dg2c: focus state, …}. The list of checks (key, group, label) comes from the page's
 * layout, so it's saved here from the Command Center's own list ([saveDefs]).
 */
object LifeDaily {
    val IDS = listOf("pt0", "pt1", "pt2", "dg0", "dg1", "dg2")
    private val STATES = setOf("green", "black", "purple", "red")
    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences("lifedaily", 0)
    private fun norm(s: String) = when (s) { "orange", "blue" -> "purple"; in STATES -> s; else -> "" }
    fun day(ctx: Context, date: String): JSONObject? = LifeStore.get(ctx, "planner_$date")?.let { try { JSONObject(it) } catch (e: Exception) { null } }
    fun has(ctx: Context) = LifeStore.count(ctx) > 0

    /** Same shape as ccNative.focus(): {date, items:[{id, kind, text, state}]} */
    fun focus(ctx: Context, date: String): JSONObject {
        val d = day(ctx, date) ?: JSONObject()
        return JSONObject().put("date", date).put("items", JSONArray().apply { IDS.forEach { id ->
            put(JSONObject().put("id", id).put("kind", if (id.startsWith("p")) "task" else "goal").put("text", d.optString(id + "t")).put("state", norm(d.optString(id + "c")))) } })
    }

    /** The Command Center's list of daily checks (key/id, group, label), kept for reading without it. */
    fun saveDefs(ctx: Context, checks: JSONArray) {
        val out = JSONArray(); for (i in 0 until checks.length()) checks.optJSONObject(i)?.let { o ->
            out.put(JSONObject().put("key", o.optString("key")).put("id", o.optString("id")).put("group", o.optString("group")).put("label", o.optString("label"))) }
        if (out.length() > 0 && out.toString() != p(ctx).getString("defs", "")) p(ctx).edit().putString("defs", out.toString()).apply()
    }
    /** Same shape as the "checks" in ccNative.all(): [{key, id, group, label, state}], or null before the list is known. */
    fun checks(ctx: Context, date: String): JSONArray? {
        val defs = try { JSONArray(p(ctx).getString("defs", "") ?: "") } catch (e: Exception) { return null }
        val d = day(ctx, date) ?: JSONObject()
        return JSONArray().apply { for (i in 0 until defs.length()) { val o = defs.getJSONObject(i); val id = o.optString("id")
            put(JSONObject(o.toString()).put("state", if (id.isNotEmpty()) (if (d.optBoolean(id)) "green" else "") else norm(d.optString(o.optString("key"))))) } }
    }
    /** focus + checks together, for filling the Daily cards before the Command Center is ready. */
    fun all(ctx: Context, date: String): JSONObject? {
        if (!has(ctx)) return null
        val f = focus(ctx, date); checks(ctx, date)?.let { f.put("checks", it) }
        if (date != java.time.LocalDate.now().toString()) f.put("viewing", date)
        return f
    }

    // ── Self-check against the Command Center ──
    fun lastOk(ctx: Context) = p(ctx).getLong("ok", 0L)
    fun failing(ctx: Context) = p(ctx).getLong("bad", 0L) > lastOk(ctx)
    fun info(ctx: Context) = p(ctx).getString("info", "") ?: ""
    /** After a Daily load: compare BeyondStride's reading with the Command Center's [cc] (waits a moment for the last saves to be copied). */
    fun check(ctx: Context, date: String, cc: JSONObject) {
        val app = ctx.applicationContext
        cc.optJSONArray("checks")?.let { if (date == java.time.LocalDate.now().toString()) saveDefs(app, it) }
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ Thread {
            try {
                val diffs = ArrayList<String>()
                val mine = focus(app, date).getJSONArray("items")
                val theirs = cc.optJSONArray("items") ?: JSONArray()
                for (i in 0 until theirs.length()) { val t = theirs.getJSONObject(i); val id = t.optString("id")
                    val m = (0 until mine.length()).map { mine.getJSONObject(it) }.firstOrNull { it.optString("id") == id } ?: continue
                    if (m.optString("text") != t.optString("text")) diffs += "$id text"
                    if (m.optString("state") != norm(t.optString("state"))) diffs += "$id ${m.optString("state").ifEmpty { "–" }}≠${t.optString("state").ifEmpty { "–" }}" }
                var n = 0
                val mc = checks(app, date); val tc = cc.optJSONArray("checks")
                if (mc != null && tc != null) {
                    val byKey = (0 until mc.length()).map { mc.getJSONObject(it) }.associateBy { it.optString("key") + "|" + it.optString("id") }
                    for (i in 0 until tc.length()) { val t = tc.getJSONObject(i); val m = byKey[t.optString("key") + "|" + t.optString("id")] ?: continue; n++
                        if (m.optString("state") != t.optString("state")) diffs += (t.optString("label").take(24) + " " + m.optString("state").ifEmpty { "–" } + "≠" + t.optString("state").ifEmpty { "–" }) }
                }
                val now = System.currentTimeMillis(); val e = p(app).edit()
                if (diffs.isEmpty()) { val runs = p(app).getInt("runs", 0) + 1
                    e.putLong("ok", now).putInt("runs", runs).putString("info", "Focus + $n checks match ($runs checks in a row)") }
                else e.putLong("bad", now).putInt("runs", 0).putString("info", "Differs: " + diffs.take(3).joinToString(", ") + (if (diffs.size > 3) " +${diffs.size - 3}" else ""))
                e.apply()
            } catch (e: Exception) { }
        }.start() }, 2500L)
    }
}
