package io.github.michealsizemore1.beyondstride.run

import android.content.Context
import android.webkit.WebView
import org.json.JSONArray
import org.json.JSONObject

/**
 * 🔁 Habit setup saved by BeyondStride itself (Dec 25 2026): add / edit / delete / reorder habits, with the Command Center's
 * own rules (habitSave / habitDelete / habitMove in daily-planner-native.js) worked out here. Written into BeyondStride's copy
 * of habits2_state first (the master), then the open page gets the new state and redraws (h2Render).
 */
object LifeHabitSetup {
    private const val KEY = "habits2_state"
    private fun state(s: String?): JSONObject { val o = try { JSONObject(s ?: "{}") } catch (e: Exception) { JSONObject() }
        if (o.optJSONArray("habits") == null) o.put("habits", JSONArray())
        if (o.optJSONObject("logs") == null) o.put("logs", JSONObject())
        if (o.optJSONArray("dismissedAuto") == null) o.put("dismissedAuto", JSONArray())
        return o }
    private fun list(a: JSONArray) = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.toMutableList()

    fun get(ctx: Context, id: String): JSONObject? = list(state(LifeStore.get(ctx.applicationContext, KEY)).getJSONArray("habits")).firstOrNull { it.optString("id") == id }

    /** [f] = the form (id "" = new). [done] gets "ok" or a message to show. */
    fun save(ctx: Context, web: WebView?, f: JSONObject, done: (String) -> Unit) {
        val app = ctx.applicationContext
        val name = f.optString("name").trim(); if (name.isEmpty()) { done("Please enter a habit name."); return }
        val id = f.optString("id")
        if (id.isNotEmpty() && get(app, id) == null) { done("That habit is gone."); return }
        val type = f.optString("type").takeIf { it in listOf("check", "count", "duration") } ?: "check"
        val sched = f.optString("schedule").takeIf { it in listOf("daily", "weekdays", "custom", "weekly") } ?: "daily"
        val days = JSONArray(); f.optJSONArray("days")?.let { a -> for (i in 0 until a.length()) { val d = a.optInt(i, -1); if (d in 0..6) days.put(d) } }
        val now = java.time.Instant.now().toString()
        val newId = id.ifEmpty { "h2-" + System.currentTimeMillis() }
        LifeStore.edit(app, KEY) { cur -> val st = state(cur); val hs = list(st.getJSONArray("habits"))
            val h = JSONObject().put("id", newId).put("name", name).put("category", f.optString("category").ifBlank { "Health" })
                .put("color", f.optString("color").ifBlank { "#0a3161" }).put("type", type)
                .put("target", Math.max(1.0, f.optDouble("target", 1.0).takeIf { !it.isNaN() } ?: 1.0).let { if (it == Math.floor(it)) it.toLong() else it })
                .put("schedule", sched).put("weeklyTarget", f.optInt("weeklyTarget", 3).coerceIn(1, 7)).put("days", days)
                .put("why", f.optString("why").trim()).put("cue", f.optString("cue").trim()).put("minimum", f.optString("minimum").trim()).put("created", now)
            val i = hs.indexOfFirst { it.optString("id") == id }
            if (id.isNotEmpty() && i >= 0) { val old = hs[i]
                h.put("created", old.optString("created").ifBlank { now }).put("autoSource", old.optString("autoSource"))
                if (old.optString("color").isNotBlank() && f.optString("color").isBlank()) h.put("color", old.optString("color"))
                hs[i] = h } else hs.add(h)
            st.put("habits", JSONArray(hs)).toString() }
        LifeStore.pushSoon(app, web, KEY, "h2Render()") { done("ok") }
    }
    fun move(ctx: Context, web: WebView?, id: String, dir: Int, done: () -> Unit) {
        val app = ctx.applicationContext
        LifeStore.edit(app, KEY) { cur -> val st = state(cur); val hs = list(st.getJSONArray("habits"))
            val i = hs.indexOfFirst { it.optString("id") == id }; val j = i + dir
            if (i < 0 || j < 0 || j >= hs.size) return@edit null
            val t = hs[i]; hs[i] = hs[j]; hs[j] = t; st.put("habits", JSONArray(hs)).toString() }
        LifeStore.pushSoon(app, web, KEY, "h2Render()", done)
    }
    fun delete(ctx: Context, web: WebView?, id: String, done: () -> Unit) {
        val app = ctx.applicationContext
        LifeStore.edit(app, KEY) { cur -> val st = state(cur); val hs = list(st.getJSONArray("habits"))
            val rm = hs.firstOrNull { it.optString("id") == id } ?: return@edit null
            val src = rm.optString("autoSource"); val dis = st.getJSONArray("dismissedAuto")
            if (src.isNotEmpty() && (0 until dis.length()).none { dis.optString(it) == src }) dis.put(src)
            st.put("habits", JSONArray(hs.filter { it.optString("id") != id }))
            st.getJSONObject("logs").let { logs -> logs.keys().forEach { k -> logs.optJSONObject(k)?.remove(id) } }
            st.toString() }
        LifeStore.pushSoon(app, web, KEY, "h2Render()", done)
    }
}

/** 🎯 Weekly goals saved by BeyondStride itself (Dec 25 2026): same rules as the Command Center's setGoals/saveGoals. */
object LifeGoals {
    private val KEYS = listOf("Miles", "Fin", "Bible", "Prayer", "Exercise", "Audible")
    fun save(ctx: Context, web: WebView?, n: JSONObject, done: () -> Unit) {
        val app = ctx.applicationContext; var miles = ""
        LifeStore.edit(app, "weekly_goals") { cur -> val g = try { JSONObject(cur ?: "{}") } catch (e: Exception) { JSONObject() }
            KEYS.forEach { k -> if (n.has(k)) { val v = n.optDouble(k, 0.0); if (!v.isNaN() && v > 0) g.put(k, if (v == Math.floor(v)) v.toLong() else v) else g.remove(k) } }
            miles = g.opt("Miles")?.toString() ?: ""
            g.toString() }
        LifeStore.edit(app, "act_goal_week_mi") { miles }
        LifeStore.pushSoon(app, web, "weekly_goals")
        LifeStore.pushSoon(app, web, "act_goal_week_mi", "if(typeof renderGoals==='function')renderGoals()", done)
    }
}
