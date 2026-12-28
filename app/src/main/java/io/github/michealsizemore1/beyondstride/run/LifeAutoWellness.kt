package io.github.michealsizemore1.beyondstride.run

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * ❤️ Today's body numbers from the phone into Life → Wellness, done by BeyondStride itself (Dec 25 2026; was the Command
 * Center page's fillWellness in daily-planner-beyondstride-review.js). Same rules:
 *  - sleep, weight, morning HR, steps, BP, pulse and sleep score fill their boxes unless you typed something different
 *    yourself (remembered per day in bsAutoWellness_<date>, shared with the page); steps only go up;
 *  - BP taken → BP check green; weight / sleep there → their checks green; a meditation session today → 🧘 green;
 *    10,000 steps → the steps check green. A box you marked yourself is never changed, and each check is ticked at most
 *    once a day (`_checks` in bsAutoWellness_<date>), so clearing one by hand sticks.
 * Saved into BeyondStride's copy first through [LifeWrite.field] / [LifeWrite.check], which also tell the page if it's open.
 */
object LifeAutoWellness {
    private val FIELDS = linkedMapOf("sleep" to "wSleepVal", "weight" to "wWghtVal", "restHr" to "wRestHRVal", "steps" to "exSteps",
        "bp" to "wBPVal", "pulse" to "wPulseVal", "sleepScore" to "wSleepScore")

    fun fill(ctx: Context, date: String, w: JSONObject) {
        val app = ctx.applicationContext
        if (LifeStore.count(app) == 0) return
        LifeStore.onCopy(5000) { }
        val day = try { JSONObject(LifeStore.get(app, "planner_$date") ?: "{}") } catch (e: Exception) { JSONObject() }
        val storeKey = "bsAutoWellness_$date"
        val prev = try { JSONObject(LifeStore.get(app, storeKey) ?: "{}") } catch (e: Exception) { JSONObject() }
        val fields = ArrayList<Pair<String, String>>(); val checks = ArrayList<String>()
        FIELDS.forEach { (f, id) ->
            val raw = w.opt(f); if (raw == null || raw == JSONObject.NULL) return@forEach
            val v = raw.toString(); if (v.isEmpty()) return@forEach
            val cur = day.optString(id).trim()
            val stepsUp = f == "steps" && (v.toDoubleOrNull() ?: 0.0) > (cur.replace(",", "").toDoubleOrNull() ?: 0.0)
            if (!stepsUp && cur.isNotEmpty() && cur != prev.optString(f).trim()) return@forEach   // typed by hand: leave it
            if (cur != v) { fields += id to v; day.put(id, v) }
            prev.put(f, v)
        }
        fun blank(k: String) = day.optString(k).isEmpty()
        fun has(f: String, id: String) = (w.opt(f)?.toString()?.takeIf { it != "null" }.orEmpty().isNotEmpty()) || day.optString(id).trim().isNotEmpty()
        if (blank("wBP") && w.optString("bp").isNotEmpty() && w.opt("bp") != JSONObject.NULL) checks += "wBP"
        if (blank("wWght") && has("weight", "wWghtVal")) checks += "wWght"
        if (blank("wSleep") && has("sleep", "wSleepVal")) checks += "wSleep"
        if (blank("spMeditation")) { val ms = try { JSONArray(LifeStore.get(app, "medit_sessions") ?: "[]") } catch (e: Exception) { JSONArray() }
            if ((0 until ms.length()).any { ms.optJSONObject(it)?.let { o -> o.optString("date") == date && o.optDouble("dur", 0.0) > 0 } == true }) checks += "spMeditation" }
        if (blank("exStepsCheck") && w.optDouble("steps", 0.0) >= 10000) checks += "exStepsCheck"
        // Audit Dec 28 2026: a box ticked here once and then cleared by hand stayed blank only until the next fill
        // (blank can't tell "cleared" from "never touched"). Each check is ticked at most once per day ("_checks").
        val done = prev.optJSONArray("_checks") ?: JSONArray()
        val doneSet = (0 until done.length()).map { done.optString(it) }.toSet()
        checks.removeAll { it in doneSet }
        checks.forEach { done.put(it) }; prev.put("_checks", done)
        val prevS = prev.toString()
        CcEngine.ui.post {
            val web = CcEngine.web
            fields.forEach { (id, v) -> LifeWrite.field(app, web, id, v, date) }
            checks.forEach { LifeWrite.check(app, web, date, it, "green") }
            LifeStore.edit(app, storeKey) { prevS }
        }
    }
}
