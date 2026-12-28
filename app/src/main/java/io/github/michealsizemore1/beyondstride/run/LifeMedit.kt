package io.github.michealsizemore1.beyondstride.run

import android.content.Context
import android.webkit.WebView
import org.json.JSONArray
import org.json.JSONObject

/**
 * 🧘 The meditation log saved by BeyondStride itself (Dec 25 2026, owner: "start the process to completely remove the need for
 * the Command Center"). Same rules as the Command Center's meditLog / addMeditation (daily-planner-native.js): one entry per
 * day in medit_sessions (newest first, at most 60), minutes added up, a watch session counted once (`wts`). Written into
 * BeyondStride's copy first (the master), then that day's 🧘 Meditation check turns green through [LifeWrite.check]; the page
 * gets the new medit_sessions straight away when it is open, otherwise at its next start ([LifeStore] puts it back).
 */
object LifeMedit {
    private const val KEY = "medit_sessions"
    private fun today() = java.time.LocalDate.now().toString()
    private fun arr(s: String?): JSONArray = try { JSONArray(s ?: "[]") } catch (e: Exception) { JSONArray() }

    /** Newest sessions first (for the Meditation card). */
    fun sessions(ctx: Context, n: Int = 30): List<JSONObject> { val a = arr(LifeStore.get(ctx.applicationContext, KEY))
        return (0 until minOf(n, a.length())).mapNotNull { a.optJSONObject(it) } }

    /** A finished timer on the phone: [mins] for today, with [notes]. */
    fun log(ctx: Context, web: WebView?, mins: Int, notes: String, done: (() -> Unit)? = null) {
        val app = ctx.applicationContext; if (mins <= 0) { done?.invoke(); return }
        val d = today()
        LifeStore.edit(app, KEY) { cur -> val a = arr(cur)
            val verse = LifeStore.get(app, "medit_scripture").orEmpty()   // read here, on the copy's thread (not the main thread)
            val list = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.toMutableList()
            val i = list.indexOfFirst { it.optString("date") == d }
            if (i >= 0) { val o = list[i]; o.put("dur", o.optInt("dur") + mins).put("notes", notes).put("verse", verse).put("ts", System.currentTimeMillis()) }
            else list.add(0, JSONObject().put("date", d).put("dur", mins).put("notes", notes).put("verse", verse).put("ts", System.currentTimeMillis()))
            JSONArray(list.take(60)).toString() }
        LifeWrite.check(app, web, d, "spMeditation", "green")
        LifeStore.pushSoon(app, web, KEY)
        done?.let { CcEngine.ui.postDelayed(it, 300) }
    }

    /** Sessions timed on the watch: [{date, mins, ts}]. Returns true when they are saved (each ts counted once). */
    fun addWatch(ctx: Context, list: JSONArray): Boolean {
        val app = ctx.applicationContext
        if (LifeStore.count(app) == 0) return false   // no copy yet (first start): wait, the page will be ready soon
        val days = LinkedHashSet<String>()
        LifeStore.onCopy(5000) { }   // let saves already handed over land first
        LifeStore.edit(app, KEY) { cur -> val a = arr(cur)
            val ss = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.toMutableList()
            for (i in 0 until list.length()) { val w = list.optJSONObject(i) ?: continue
                val d = w.optString("date"); val m = Math.max(0, Math.round(w.optDouble("mins", 0.0)).toInt()); val ts = w.optLong("ts")
                if (!Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(d) || m == 0 || ts == 0L) continue
                if (ss.any { s -> s.optJSONArray("wts")?.let { x -> (0 until x.length()).any { x.optLong(it) == ts } } == true }) continue
                val s = ss.firstOrNull { it.optString("date") == d }
                if (s != null) { s.put("dur", s.optInt("dur") + m); (s.optJSONArray("wts") ?: JSONArray().also { s.put("wts", it) }).put(ts)
                    val n = s.optString("notes"); if (!n.contains("watch", true)) s.put("notes", (n + (if (n.isNotEmpty()) "\n" else "") + "⌚ Timed on the watch").trim()) }
                else ss.add(0, JSONObject().put("date", d).put("dur", m).put("notes", "⌚ Timed on the watch").put("verse", "").put("ts", ts).put("wts", JSONArray().put(ts)))
                days += d }
            ss.sortByDescending { it.optString("date") }
            JSONArray(ss.take(60)).toString() }
        val web = CcEngine.web
        CcEngine.ui.post { days.forEach { LifeWrite.check(app, web, it, "spMeditation", "green") }; LifeStore.pushSoon(app, web, KEY) }
        return true
    }
}
