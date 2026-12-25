package io.github.michealsizemore1.beyondstride.run

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

/**
 * 🎙 Thirty-One Miles (Dec 24 2026, owner chose "BeyondStride sends it"): the weekly podcast about the owner's 50K build is
 * written in the cloud, so each Saturday night (8 PM on, caught up Sunday/Monday) BeyondStride saves a TRAINING-ONLY summary of
 * the Sun–Sat week to its own random spot in the owner's Firebase (<db>/nutrition/<random 24>/, a node the LiveTrack rules
 * already allow): runs (miles, time, pace, heart rate, power, weather, notes), planned vs done, sleep, morning HRV/resting HR,
 * calories/protein/fluids, weight only as the week's CHANGE, next week's plan and the race date. No blood pressure, no
 * Health Records, no food photos, no AI key. Settings → 🎙 Thirty-One Miles turns it on, sends now, and copies the code the
 * weekly podcast task uses to find it. Off by default until the owner turns it on.
 */
object PodcastWeek {
    private fun p(ctx: Context) = ctx.getSharedPreferences("pod31", 0)
    fun on(ctx: Context) = p(ctx).getBoolean("on", false)
    fun setOn(ctx: Context, v: Boolean) = p(ctx).edit().putBoolean("on", v).apply()
    fun lastAt(ctx: Context) = p(ctx).getLong("at", 0L)
    fun lastError(ctx: Context) = p(ctx).getString("err", "") ?: ""
    fun id(ctx: Context): String {
        p(ctx).getString("id", "")?.takeIf { it.length >= 20 }?.let { return it }
        val abc = "abcdefghijkmnpqrstuvwxyz23456789"; val r = SecureRandom()
        val id = "pod31" + (1..24).map { abc[r.nextInt(abc.length)] }.joinToString("")
        p(ctx).edit().putString("id", id).apply(); return id
    }
    /** What the podcast task needs: the database address and this spot. */
    fun code(ctx: Context) = Live.db(ctx) + "/nutrition/" + id(ctx)

    private val DROP = listOf("Micronutrients", "Low:", "Over limit", "Weight:", "Food quality")
    /** The Sun–Sat week that ends on [sat]. */
    fun build(ctx: Context, sat: LocalDate): JSONObject {
        val sun = sat.minusDays(6)
        val days = JSONArray(); var miles = 0.0; val weights = ArrayList<Double>()
        for (i in 0..6) {
            val d = sun.plusDays(i.toLong()).toString()
            val s = try { DailySummary.build(ctx, d) } catch (e: Exception) { continue }
            miles += s.optDouble("miles", 0.0)
            s.optJSONObject("wellness")?.optString("weight")?.toDoubleOrNull()?.takeIf { it > 0 }?.let { weights += it }
            val lines = s.optString("text").lines().filter { l -> DROP.none { l.startsWith(it) } }
            days.put(JSONObject().put("date", d).put("text", lines.joinToString("\n")).put("miles", s.optDouble("miles", 0.0)))
        }
        val plan = PlanStore.data(ctx).optJSONObject("current"); val pd = plan?.optJSONObject("days")
        val next = JSONArray()
        for (i in 1..7) { val d = sat.plusDays(i.toLong()).toString()
            pd?.optString(d)?.takeIf { it.isNotEmpty() }?.let { next.put(JSONObject().put("date", d).put("plan", (Insights.headLine(it) ?: it.lines().first()).trim())) } }
        val o = JSONObject().put("week", sun.toString() + " to " + sat).put("miles", Math.round(miles * 10) / 10.0).put("days", days).put("next", next)
            .put("at", System.currentTimeMillis())
        if (weights.size >= 2) o.put("weightChangeLb", Math.round((weights.last() - weights.first()) * 10) / 10.0)
        plan?.let { PlanEngine.race(it) }?.takeIf { it.isNotEmpty() }?.let { r -> o.put("race", r).put("daysToRace", java.time.temporal.ChronoUnit.DAYS.between(sat, LocalDate.parse(r))) }
        try { ActivityStore.watchSummary(ctx)?.optJSONObject("face")?.let { f -> o.put("load", f.opt("load")).put("phase", f.opt("phase")).put("longRun", JSONObject().put("date", f.opt("longDate")).put("mi", f.opt("longMi"))) } } catch (e: Exception) { }
        return o
    }
    private fun put(url: String, body: String): Boolean = try {
        val c = (URL(url).openConnection() as HttpURLConnection).apply { requestMethod = "PUT"; doOutput = true; connectTimeout = 15_000; readTimeout = 30_000; setRequestProperty("Content-Type", "application/json") }
        c.outputStream.use { it.write(body.toByteArray()) }; c.responseCode in 200..299
    } catch (e: Exception) { false }
    /** Sends the week ending [sat] (default: the last full Saturday, or today if it's Saturday). Call off the main thread. */
    fun send(ctx: Context, sat: LocalDate = lastSat()): Boolean {
        val db = Live.db(ctx); if (db.isBlank()) { p(ctx).edit().putString("err", "Set up your database in Settings → LiveTrack first").apply(); return false }
        val body = build(ctx, sat).toString(); val base = code(ctx)
        val ok = put("$base/latest.json", body) && put("$base/weeks/$sat.json", body)
        p(ctx).edit().putLong("at", if (ok) System.currentTimeMillis() else lastAt(ctx)).putString("err", if (ok) "" else "Couldn't reach your database")
            .apply { if (ok) putString("sent", sat.toString()) }.apply()
        return ok
    }
    private fun lastSat(): LocalDate { val t = LocalDate.now(); return if (t.dayOfWeek == DayOfWeek.SATURDAY) t else t.minusDays(((t.dayOfWeek.value % 7) + 1).toLong()) }
    /** From the hourly job: Saturday from 8 PM, or caught up on Sunday/Monday, once per week. */
    fun weekly(ctx: Context) {
        if (!on(ctx)) return
        val t = LocalDate.now(); val sat = when (t.dayOfWeek) {
            DayOfWeek.SATURDAY -> if (LocalTime.now().hour >= 20) t else return
            DayOfWeek.SUNDAY -> t.minusDays(1); DayOfWeek.MONDAY -> t.minusDays(2); else -> return }
        if (p(ctx).getString("sent", "") == sat.toString()) return
        send(ctx, sat)
    }
}
