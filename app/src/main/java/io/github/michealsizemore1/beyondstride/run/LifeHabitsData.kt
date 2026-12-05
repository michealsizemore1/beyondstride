package io.github.michealsizemore1.beyondstride.run

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/**
 * 🌱 Stage 3 of the Life tab's independence (Dec 4 2026): Habits worked out from BeyondStride's own copy of the Life data
 * ([LifeStore]: habits2_state, activities_data, bs_plan_days) — the same rules as the Command Center's Habits page
 * (h2IsDue / h2IsComplete / h2HabitStats in daily-planner-bible.js), written in Kotlin.
 *
 * The Command Center is still in charge (nothing removed; logging a habit still goes through it). For now [check]
 * compares this reading with the Command Center's Habits page after each load and records the result (System health).
 */
object LifeHabitsData {
    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences("lifehabits", 0)
    private class H(val o: JSONObject) {
        val id = o.optString("id"); val schedule = o.optString("schedule"); val auto = o.optString("autoSource")
        val days = o.optJSONArray("days")?.let { a -> (0 until a.length()).map { a.optInt(it) } } ?: emptyList()
        val target = o.opt("target").let { (it as? Number)?.toDouble() ?: it?.toString()?.toDoubleOrNull() }?.takeIf { it != 0.0 } ?: 1.0
        val weekly = o.opt("weeklyTarget").let { (it as? Number)?.toDouble() ?: it?.toString()?.toDoubleOrNull() }?.takeIf { it != 0.0 } ?: 3.0
        val archived = o.optBoolean("archived"); val created: LocalDate? = created(o.opt("created"))
    }
    /** `new Date(created)` then its local calendar day (a plain "yyyy-mm-dd" is midnight UTC, as in a browser). */
    private fun created(v: Any?): LocalDate? {
        val z = java.time.ZoneId.systemDefault()
        return try { when (v) {
            null, JSONObject.NULL -> null
            is Number -> java.time.Instant.ofEpochMilli(v.toLong()).atZone(z).toLocalDate()
            else -> { val s = v.toString(); if (s.isBlank()) null
                else if (Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(s)) LocalDate.parse(s).atStartOfDay(java.time.ZoneOffset.UTC).withZoneSameInstant(z).toLocalDate()
                else try { java.time.OffsetDateTime.parse(s).atZoneSameInstant(z).toLocalDate() } catch (e: Exception) {
                    try { java.time.Instant.parse(s).atZone(z).toLocalDate() } catch (e2: Exception) { java.time.LocalDateTime.parse(s).toLocalDate() } } }
        } } catch (e: Exception) { null }
    }
    private class S(val habits: List<H>, val logs: JSONObject, val rest: (LocalDate) -> Boolean)
    private fun log(s: S, id: String, d: LocalDate): JSONObject = s.logs.optJSONObject(d.toString())?.optJSONObject(id) ?: JSONObject()
    private fun num(o: JSONObject, k: String) = o.opt(k).let { (it as? Number)?.toDouble() ?: it?.toString()?.toDoubleOrNull() } ?: 0.0
    private fun complete(h: H, l: JSONObject) = l.optString("status") == "done" || num(l, "value") >= h.target
    private fun dow(d: LocalDate) = d.dayOfWeek.value % 7
    private fun weekStart(d: LocalDate) = d.minusDays(dow(d).toLong())   // Sunday weeks in the app
    private fun weekDone(s: S, h: H, d: LocalDate) = (0..6).count { complete(h, log(s, h.id, weekStart(d).plusDays(it.toLong()))) }
    private fun due(h: H, d: LocalDate, s: S): Boolean {
        if (h.archived) return false
        if (h.created != null && d < h.created) return false
        if (h.schedule == "weekdays") return dow(d) != 0 && dow(d) != 6
        if (h.schedule == "custom") {
            if (dow(d) !in h.days) return false
            if (h.auto == "training" && !complete(h, log(s, h.id, d)) && s.rest(d)) return false
            return true
        }
        if (h.schedule == "weekly") {
            val ok = weekDone(s, h, d) < h.weekly; val done = complete(h, log(s, h.id, d))
            if (h.auto == "training" && !done && s.rest(d)) return false
            return ok || done
        }
        return true
    }
    private class St(val rate: Int, val streak: Int, val best: Int)
    private fun stats(s: S, h: H, today: LocalDate): St {
        var due = 0; var done = 0; var best = 0; var cur = 0
        for (i in 0 until 90) { val d = today.minusDays(89).plusDays(i.toLong()); if (!due(h, d, s)) continue; val l = log(s, h.id, d); due++
            if (complete(h, l)) { done++; cur++; best = maxOf(best, cur) } else if (l.optString("status") != "skip") cur = 0 }
        var streak = 0; var c = today
        for (j in 0 until 365) { if (due(h, c, s)) { val l = log(s, h.id, c); if (complete(h, l)) streak++ else if (l.optString("status") != "skip" && c != today) break }; c = c.minusDays(1) }
        return St(if (due > 0) Math.round(done * 100.0 / due).toInt() else 0, streak, best)
    }
    private fun jsRound(x: Double) = Math.floor(x + 0.5).toInt()

    /** Same numbers as ccNative.habitsPage(off) (header + each habit's status, streak, rate, best, week and month strips). */
    fun page(ctx: Context, off: Int): JSONObject? {
        val raw = LifeStore.get(ctx, "habits2_state") ?: return null
        val st = try { JSONObject(raw) } catch (e: Exception) { return null }
        val habits = (st.optJSONArray("habits") ?: JSONArray()).let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let { H(it) } } }
        val acts = try { JSONArray(LifeStore.get(ctx, "activities_data") ?: "[]") } catch (e: Exception) { JSONArray() }
        val restActs = (0 until acts.length()).mapNotNull { acts.optJSONObject(it) }.filter { it.optString("type") == "Rest Day" }.map { it.optString("date").take(10) }.toSet() +
            ActivityStore.list(ctx).filter { it.optString("type") == "Rest Day" }.map { it.optString("date").take(10) }
        val plan = try { JSONObject(LifeStore.get(ctx, "bs_plan_days") ?: "{}").optJSONObject("days") } catch (e: Exception) { null }
        val s = S(habits, st.optJSONObject("logs") ?: JSONObject()) { d -> val k = d.toString()
            k in restActs || (plan?.has(k) == true && plan.optString(k).let { it.isBlank() || Regex("rest day|no workout scheduled", RegexOption.IGNORE_CASE).containsMatchIn(it) }) }
        val today = LocalDate.now(); val view = today.plusDays(off.toLong())
        fun code(h: H, d: LocalDate): Char { val l = log(s, h.id, d); return if (!due(h, d, s)) 'n' else if (complete(h, l)) 'd' else when (l.optString("status")) { "partial" -> 'p'; "skip" -> 's'; else -> 'o' } }
        val dueNow = habits.filter { due(it, view, s) }; val doneNow = dueNow.count { complete(it, log(s, it.id, view)) }
        val stats = habits.map { stats(s, it, today) }
        val best = stats.maxOfOrNull { it.streak } ?: 0
        val mom = if (stats.isEmpty()) 0 else jsRound(stats.sumOf { it.rate }.toDouble() / stats.size)
        var perfect = 0
        for (i in 0 until 30) { val d = today.minusDays(i.toLong()); val pd = habits.filter { due(it, d, s) }; if (pd.isNotEmpty() && pd.all { complete(it, log(s, it.id, d)) }) perfect++ }
        val ws = weekStart(view)
        return JSONObject().put("off", off).put("due", dueNow.size).put("done", doneNow).put("momentum", mom).put("best", best).put("perfect", perfect).put("weekStart", ws.toString())
            .put("habits", JSONArray().apply { habits.forEachIndexed { i, h -> val l = log(s, h.id, view)
                put(JSONObject().put("id", h.id).put("name", h.o.optString("name")).put("status", if (complete(h, l)) "d" else when (l.optString("status")) { "partial" -> "p"; "skip" -> "s"; else -> "o" })
                    .put("due", due(h, view, s)).put("streak", stats[i].streak).put("rate", stats[i].rate).put("best", stats[i].best)
                    .put("week", (0..6).joinToString("") { code(h, ws.plusDays(it.toLong())).toString() })
                    .put("month", (29 downTo 0).joinToString("") { code(h, view.minusDays(it.toLong())).toString() })) } })
    }

    // ── Self-check against the Command Center ──
    fun lastOk(ctx: Context) = p(ctx).getLong("ok", 0L)
    fun failing(ctx: Context) = p(ctx).getLong("bad", 0L) > lastOk(ctx)
    fun info(ctx: Context) = p(ctx).getString("info", "") ?: ""
    fun check(ctx: Context, off: Int, cc: JSONObject) {
        val app = ctx.applicationContext
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ Thread {
            try {
                val mine = page(app, off) ?: return@Thread
                val diffs = ArrayList<String>()
                listOf("due", "done", "momentum", "best", "perfect").forEach { k -> if (mine.optInt(k) != cc.optInt(k)) diffs += "$k ${mine.optInt(k)}≠${cc.optInt(k)}" }
                val mh = mine.getJSONArray("habits").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.associateBy { it.optString("id") }
                val th = cc.optJSONArray("habits") ?: JSONArray()
                for (i in 0 until th.length()) { val t = th.getJSONObject(i); val m = mh[t.optString("id")] ?: run { diffs += t.optString("name").take(16) + " missing"; null } ?: continue
                    val bad = listOf("status", "week", "month").filter { m.optString(it) != t.optString(it) } + listOf("streak", "rate", "best").filter { m.optInt(it) != t.optInt(it) } +
                        (if (m.optBoolean("due") != t.optBoolean("due")) listOf("due") else emptyList())
                    if (bad.isNotEmpty()) diffs += t.optString("name").take(16) + " (" + bad.joinToString("/") + ")" }
                val now = System.currentTimeMillis(); val e = p(app).edit()
                if (diffs.isEmpty()) { val runs = p(app).getInt("runs", 0) + 1
                    e.putLong("ok", now).putInt("runs", runs).putString("info", "${th.length()} habits match ($runs checks in a row)") }
                else e.putLong("bad", now).putInt("runs", 0).putString("info", "Differs: " + diffs.take(3).joinToString(", ") + (if (diffs.size > 3) " +${diffs.size - 3}" else ""))
                e.apply()
            } catch (e: Exception) { }
        }.start() }, 2500L)
    }
}
