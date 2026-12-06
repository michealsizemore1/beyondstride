package io.github.michealsizemore1.beyondstride.run

import android.content.Context
import android.webkit.WebView
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/**
 * 🌱 Stage 6 of the Life tab's independence (Dec 5 2026): the Calendar's own events (journal_calendar_events) and the
 * money dates (bills, subscriptions, income from meridian_money_data_v5) read from BeyondStride's own copy of the Life
 * data ([LifeStore]) — same rules as journalCalendarEventsAll / journalMoneyCalendarEvents / calEvents in the Command
 * Center. (Training-plan days are BeyondStride's own plan already; habit events are switched off in the Command Center.)
 *
 * The Command Center is still in charge (nothing removed; adding/moving/deleting events still goes through it). [check]
 * compares this month's days with the Command Center's (every 10 minutes at most) and records it (System health).
 */
object LifeCalendarData {
    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences("lifecal", 0)
    private fun num(v: Any?): Double? = when (v) { null, JSONObject.NULL -> null; is Number -> v.toDouble(); else -> v.toString().trim().let { if (it.isEmpty()) 0.0 else it.toDoubleOrNull() } }
    private fun money(x: Double?): String = if (x == null || x.isNaN() || x.isInfinite()) "" else java.text.NumberFormat.getCurrencyInstance(java.util.Locale.US).format(x)
    fun timeLabel(t: String): String { val m = Regex("^(\\d{1,2}):(\\d{2})$").find(t) ?: return t.ifEmpty { "" }
        val h = m.groupValues[1].toInt(); val h12 = if (h % 12 == 0) 12 else h % 12; return "$h12:${m.groupValues[2]} ${if (h >= 12) "PM" else "AM"}" }

    /** Your own events (any date). */
    fun mine(ctx: Context): List<JSONObject> = try { JSONArray(LifeStore.get(ctx, "journal_calendar_events") ?: "[]").let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } } catch (e: Exception) { emptyList() }
    /** Bills, subscriptions and income from M&C Money, last year to next year. */
    fun moneyEvents(ctx: Context): List<JSONObject> {
        val m = try { LifeStore.get(ctx, "meridian_money_data_v5")?.let { JSONObject(it) } } catch (e: Exception) { null } ?: return emptyList()
        val now = LocalDate.now(); val y0 = now.year - 1; val y1 = now.year + 1; val out = ArrayList<JSONObject>()
        fun add(type: String, it: JSONObject, y: Int, mo: Int, day: Any?) {
            val last = java.time.YearMonth.of(y, mo).lengthOfMonth(); val d = (num(day)?.takeIf { it != 0.0 && !it.isNaN() } ?: 1.0).toInt().coerceIn(1, last)
            val key = "%04d-%02d-%02d".format(y, mo, d); val mk = "%04d-%02d".format(y, mo); val amt = money(num(it.opt("amount")))
            val paid = m.optJSONObject("paidBills")?.optJSONObject(mk)?.let { pb -> pb.opt(it.optString("id")).let { v -> v != null && v != JSONObject.NULL && v != false && v != 0 && v != "" } } == true
            out += JSONObject().put("id", "money-$type-${it.optString("id")}-$key").put("date", key).put("time", "")
                .put("title", (it.optString("merchant").ifEmpty { "Money event" }) + (if (amt.isNotEmpty()) " — $amt" else ""))
                .put("note", (if (paid) "Paid · " else "Due · ") + it.optString("category").ifEmpty { type }).put("noReminder", true).put("moneyEvent", true)
        }
        fun subDue(it: JSONObject, y: Int, mo: Int): Boolean {
            val cad = it.optString("cadence").ifEmpty { "Monthly" }; if (cad == "Monthly") return true
            val h = it.optJSONArray("priceHistory"); val last = if (h != null && h.length() > 0) h.optJSONObject(h.length() - 1)?.optString("date").orEmpty() else ""
            if (last.isEmpty()) return true
            val parts = last.split("-").map { it.toIntOrNull() ?: 0 }; val iv = when (cad) { "Quarterly" -> 3; "Semi-Annual" -> 6; else -> 12 }
            val diff = (y - parts.getOrElse(0) { 0 }) * 12 + (mo - parts.getOrElse(1) { 0 }); return ((diff % iv) + iv) % iv == 0
        }
        val bills = m.optJSONArray("recurringBills") ?: JSONArray(); val subs = m.optJSONArray("subscriptions") ?: JSONArray()
        for (y in y0..y1) for (mo in 1..12) {
            for (i in 0 until bills.length()) bills.optJSONObject(i)?.takeIf { it.has("id") && it.optString("id").isNotEmpty() }?.let { add("bill", it, y, mo, it.opt("dayOfMonth")) }
            for (i in 0 until subs.length()) subs.optJSONObject(i)?.takeIf { it.optString("id").isNotEmpty() && it.opt("active") != false && subDue(it, y, mo) }?.let { add("subscription", it, y, mo, it.opt("dayOfMonth")) }
        }
        val tx = m.optJSONArray("transactions") ?: JSONArray()
        for (i in 0 until tx.length()) { val it = tx.optJSONObject(i) ?: continue
            val d = it.optString("date"); if (it.optString("category") != "Income" || !Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(d)) continue
            val yr = d.take(4).toInt(); if (yr < y0 || yr > y1) continue
            out += JSONObject().put("id", "money-income-${it.opt("id")}").put("date", d).put("time", "")
                .put("title", (it.optString("merchant").ifEmpty { "Income" }) + " — " + money(Math.abs(num(it.opt("amount"))?.takeIf { !it.isNaN() } ?: 0.0)))
                .put("note", "Income · Michael & Cynthia's Money").put("noReminder", true).put("moneyEvent", true) }
        return out
    }
    /** One day's events, yours and money dates, as the Calendar shows them (calEvents without the training-plan days). */
    fun events(ctx: Context, date: String, all: List<JSONObject> = mine(ctx) + moneyEvents(ctx)): JSONArray {
        val list = all.filter { it.optString("date") == date }.sortedBy { it.optString("time").ifEmpty { "99:99" } }
        return JSONArray(list.map { e -> val t = e.optString("time"); val r = num(e.opt("reminderMinutes"))?.toInt() ?: 0
            JSONObject().put("id", e.opt("id")?.toString() ?: "").put("date", e.optString("date")).put("time", t).put("timeLabel", if (t.isNotEmpty()) timeLabel(t) else "All day")
                .put("title", e.optString("title").ifEmpty { "Untitled event" }).put("note", e.optString("note"))
                .put("kind", if (e.optBoolean("habitGrowth")) "habit" else if (e.optBoolean("moneyEvent")) "money" else "mine")
                .put("reminder", if (e.optBoolean("noReminder") || t.isEmpty()) -1 else r) })
    }

    // ── Self-check against the Command Center ──
    fun lastOk(ctx: Context) = p(ctx).getLong("ok", 0L)
    fun failing(ctx: Context) = p(ctx).getLong("bad", 0L) > lastOk(ctx)
    fun info(ctx: Context) = p(ctx).getString("info", "") ?: ""
    private var at = 0L
    fun check(ctx: Context, web: WebView) {
        val now = System.currentTimeMillis(); if (now - at < 10 * 60_000L) return; at = now
        val app = ctx.applicationContext
        val days = (0 until 31).map { LocalDate.now().minusDays(7).plusDays(it.toLong()).toString() }
        val js = "(function(){try{var o={};" + JSONArray(days).toString() + ".forEach(function(d){o[d]=JSON.parse(ccNative.events(d)).filter(function(e){return e.kind!=='training';});});return JSON.stringify(o);}catch(e){return '';}})()"
        CcEngine.ui.postDelayed({ web.evaluateJavascript(js) { r ->
            val cc = try { JSONObject(LifeUi.str(r)) } catch (e: Exception) { null } ?: return@evaluateJavascript
            Thread { try {
                val all = mine(app) + moneyEvents(app); val diffs = ArrayList<String>(); var n = 0
                days.forEach { d -> val t = cc.optJSONArray(d) ?: return@forEach; val m = events(app, d, all); n += t.length()
                    if (t.length() != m.length()) diffs += "$d ${m.length()}≠${t.length()} events"
                    else for (i in 0 until t.length()) { val a = m.getJSONObject(i); val b = t.getJSONObject(i)
                        val bad = listOf("id", "time", "timeLabel", "title", "note", "kind").filter { a.optString(it) != b.optString(it) } + (if (a.optInt("reminder") != b.optInt("reminder")) listOf("reminder") else emptyList())
                        if (bad.isNotEmpty()) diffs += "$d “${b.optString("title").take(16)}” (${bad.joinToString("/")})" } }
                val e = p(app).edit()
                if (diffs.isEmpty()) { val runs = p(app).getInt("runs", 0) + 1
                    e.putLong("ok", System.currentTimeMillis()).putInt("runs", runs).putString("info", "$n events over 31 days match ($runs checks in a row)") }
                else e.putLong("bad", System.currentTimeMillis()).putInt("runs", 0).putString("info", "Differs: " + diffs.take(3).joinToString(", ") + (if (diffs.size > 3) " +${diffs.size - 3}" else ""))
                e.apply()
            } catch (e: Exception) { } }.start()
        } }, 4000L)
    }
}
