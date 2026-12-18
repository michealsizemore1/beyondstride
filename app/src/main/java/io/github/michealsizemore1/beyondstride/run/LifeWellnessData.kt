package io.github.michealsizemore1.beyondstride.run

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/**
 * 🌱 Stage 8 of the Life tab's independence (Dec 5 2026): Wellness (BP, meds, weight, sleep, dog walk, steps: each check
 * and its numbers from planner_<today>) and Meditation (today's check, this week's minutes and sessions from
 * medit_sessions, the scripture from medit_scripture) read from BeyondStride's own copy of the Life data ([LifeStore]).
 * Same as wellness() / meditation() in daily-planner-native.js.
 *
 * The Command Center is still in charge (nothing removed; typing values and the auto-checks still go through it).
 * [check] compares this reading with the Command Center's after each Daily load and records it (System health).
 */
object LifeWellnessData {
    /** key, label, [field id, label, hint] — the same list as WELL in the Command Center. */
    val WELL = listOf(
        Triple("wBP", "BP", listOf(Triple("wBPVal", "BP", "120/80"), Triple("wPulseVal", "Pulse", "bpm"), Triple("wRestHRVal", "Morning HR", "bpm"))),
        Triple("wMeds", "Meds", listOf(Triple("wMedsVal", "Meds", "HCTZ, Rosuvastatin…"))),
        Triple("wWght", "Weight", listOf(Triple("wWghtVal", "Weight", "lbs"))),
        Triple("wSleep", "Sleep", listOf(Triple("wSleepVal", "Sleep", "hrs (7.5 or 6:30)"), Triple("wSleepScore", "Sleep score", "0-100"))),
        Triple("exDogWalk", "Dog Walk", listOf(Triple("exDogWalkVal", "Dog walk", "duration / notes"))),
        Triple("exStepsCheck", "10,000 steps", listOf(Triple("exSteps", "Steps", "steps"))))
    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences("lifewell", 0)
    private fun norm(s: String) = when (s) { "orange", "blue" -> "purple"; "green", "black", "purple", "red" -> s; else -> "" }

    fun wellness(ctx: Context, date: String = LocalDate.now().toString()): JSONArray { val d = LifeDaily.day(ctx, date) ?: JSONObject()
        return JSONArray(WELL.map { (k, l, fs) -> JSONObject().put("key", k).put("label", l).put("state", norm(d.optString(k)))
            .put("fields", JSONArray(fs.map { (id, fl, h) -> JSONObject().put("id", id).put("label", fl).put("hint", h).put("value", d.opt(id)?.takeIf { it != JSONObject.NULL }?.toString() ?: "") })) }) }
    fun meditation(ctx: Context): JSONObject {
        val d = LifeDaily.day(ctx, LocalDate.now().toString()) ?: JSONObject()
        val wk = LocalDate.now().let { it.minusDays((it.dayOfWeek.value % 7).toLong()) }.toString()
        var mins = 0.0; var n = 0
        try { val a = JSONArray(LifeStore.get(ctx, "medit_sessions") ?: "[]"); for (i in 0 until a.length()) { val x = a.optJSONObject(i) ?: continue
            val dt = x.optString("date"); if (dt.isNotEmpty() && dt >= wk) { mins += x.opt("dur").let { (it as? Number)?.toDouble() ?: it?.toString()?.toDoubleOrNull() ?: 0.0 }; n++ } } } catch (e: Exception) { }
        return JSONObject().put("state", norm(d.optString("spMeditation"))).put("weekMins", mins).put("weekSessions", n).put("scripture", LifeStore.get(ctx, "medit_scripture") ?: "")
    }

    // ── Self-check against the Command Center ──
    fun lastOk(ctx: Context) = p(ctx).getLong("ok", 0L)
    fun failing(ctx: Context) = p(ctx).getLong("bad", 0L) > lastOk(ctx)
    fun info(ctx: Context) = p(ctx).getString("info", "") ?: ""
    fun check(ctx: Context, cc: JSONObject) {
        val app = ctx.applicationContext
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ Thread {
            try {
                val diffs = ArrayList<String>(); var n = 0
                cc.optJSONArray("wellness")?.let { t -> val m = wellness(app).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.associateBy { it.optString("key") }
                    for (i in 0 until t.length()) { val w = t.getJSONObject(i); val mw = m[w.optString("key")] ?: continue
                        if (mw.optString("state") != norm(w.optString("state"))) diffs += "${w.optString("label")} ${mw.optString("state").ifEmpty { "–" }}≠${w.optString("state").ifEmpty { "–" }}"
                        val tf = w.optJSONArray("fields") ?: JSONArray(); val mf = mw.getJSONArray("fields")
                        for (j in 0 until tf.length()) { val f = tf.getJSONObject(j); n++
                            val mv = (0 until mf.length()).map { mf.getJSONObject(it) }.firstOrNull { it.optString("id") == f.optString("id") }?.optString("value") ?: ""
                            if (mv != f.optString("value")) diffs += "${f.optString("label")} “$mv”≠“${f.optString("value")}”" } } }
                cc.optJSONObject("meditation")?.let { t -> val m = meditation(app)
                    if (m.optString("state") != norm(t.optString("state"))) diffs += "meditation check"
                    if (m.optDouble("weekMins") != t.optDouble("weekMins") || m.optInt("weekSessions") != t.optInt("weekSessions")) diffs += "meditation week ${m.optInt("weekSessions")}≠${t.optInt("weekSessions")}"
                    if (m.optString("scripture") != t.optString("scripture")) diffs += "scripture" }
                val e = p(app).edit()
                if (diffs.isEmpty()) { val runs = p(app).getInt("runs", 0) + 1
                    e.putLong("ok", System.currentTimeMillis()).putInt("runs", runs).putString("info", "6 wellness checks, $n values and meditation match ($runs checks in a row)") }
                else e.putLong("bad", System.currentTimeMillis()).putInt("runs", 0).putString("info", "Differs: " + diffs.take(3).joinToString(", ") + (if (diffs.size > 3) " +${diffs.size - 3}" else ""))
                e.apply()
            } catch (e: Exception) { }
        }.start() }, 2500L)
    }
}
