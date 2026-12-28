package io.github.michealsizemore1.beyondstride.run

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer

/**
 * ⏱ Tab speed (Dec 10 2026, owner: "moving from tab to tab is very slow").
 *
 * Measures, on the phone itself, (a) how long a tab tap takes until the new screen is on the glass and (b) every
 * moment the screen froze (the main thread busy ≥ 150 ms: a screen rebuild, a big read…), with which screen it was.
 * Shown on Settings → System health as "⏱ Tab speed" so the slow parts can be fixed from real numbers, not guesses.
 * Only timings and screen names are kept (last 60 of each), nothing else.
 */
object TabSpeed {
    private fun p(ctx: Context) = ctx.getSharedPreferences("tabspeed", 0)
    @Volatile private var tapAt = 0L; @Volatile private var tapTo = ""
    @Volatile private var front = ""
    private var app: Context? = null

    /** A tab (or the Fitness | Activities switch) was tapped. */
    fun tap(cls: Class<*>) { tapAt = SystemClock.uptimeMillis(); tapTo = name(cls.simpleName); watch() }

    // Audit Dec 28 2026: the main-thread message logging used to stay on all the time (Android builds a log string for every
    // message while it is set). Now it is on only for a few seconds after a tab tap / a screen coming up, when freezes matter.
    private val main = android.os.Handler(Looper.getMainLooper())
    @Volatile private var start = 0L
    @Volatile private var logging = false
    private val printer = android.util.Printer { s ->
        if (s.startsWith(">")) start = SystemClock.uptimeMillis()
        else if (start > 0L) { val ms = SystemClock.uptimeMillis() - start; start = 0L
            if (ms >= 150L) app?.let { add(it, "freeze", front, ms) } }
    }
    private val stop = Runnable { try { Looper.getMainLooper().setMessageLogging(null) } catch (e: Exception) { }; logging = false; start = 0L }
    private fun watch(ms: Long = 6_000L) {
        main.post {
            try { if (!logging) { start = 0L; Looper.getMainLooper().setMessageLogging(printer); logging = true } } catch (e: Exception) { }
            main.removeCallbacks(stop); main.postDelayed(stop, ms)
        }
    }

    private fun name(s: String) = when (s) {
        "RunsActivity" -> "Today"; "LifeActivity" -> "Life"; "FitnessActivity" -> "Fitness"; "ActivitiesActivity" -> "Activities"
        "NutritionActivity" -> "Nutrition"; "AppsActivity" -> "Apps"; else -> s.removeSuffix("Activity")
    }

    fun install(a: Application) {
        app = a.applicationContext
        a.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(act: Activity) {
                front = name(act.javaClass.simpleName); watch()
                val t0 = tapAt; if (t0 == 0L || SystemClock.uptimeMillis() - t0 > 5_000L) return
                tapAt = 0L; val to = front
                // Two frames later the first frame of the new screen has been drawn.
                try { Choreographer.getInstance().postFrameCallback { Choreographer.getInstance().postFrameCallback {
                    add(act, "show", to, SystemClock.uptimeMillis() - t0) } } } catch (e: Exception) { }
            }
            override fun onActivityCreated(act: Activity, b: Bundle?) {}
            override fun onActivityStarted(act: Activity) {}
            override fun onActivityPaused(act: Activity) {}
            override fun onActivityStopped(act: Activity) {}
            override fun onActivitySaveInstanceState(act: Activity, b: Bundle) {}
            override fun onActivityDestroyed(act: Activity) {}
        })
        // Freezes: measured only for a few seconds after a tap or a screen coming up (watch()).
    }

    /**
     * Section timer for a screen's redraw (Dec 12 2026): mark("weather") after each part; done() keeps the parts that took
     * 100 ms or more, so System health can name the slow piece ("Today › weather 1.8 s"), not just the screen.
     */
    class Parts(private val screen: String) {
        private var t = SystemClock.uptimeMillis(); private val slow = ArrayList<Pair<String, Long>>()
        fun mark(label: String) { val n = SystemClock.uptimeMillis(); if (n - t >= 100L) slow += label to (n - t); t = n }
        fun done(ctx: Context) { slow.forEach { (l, ms) -> add(ctx, "part", "$screen › $l", ms) } }
    }

    private val lock = Any()
    private fun add(ctx: Context, kind: String, screen: String, ms: Long) {
        if (screen.isEmpty()) return
        synchronized(lock) {
            val arr = try { org.json.JSONArray(p(ctx).getString(kind, "[]")) } catch (e: Exception) { org.json.JSONArray() }
            arr.put(org.json.JSONArray().put(System.currentTimeMillis()).put(screen).put(ms))
            val keep = org.json.JSONArray(); for (i in maxOf(0, arr.length() - 60) until arr.length()) keep.put(arr.get(i))
            p(ctx).edit().putString(kind, keep.toString()).apply()
        }
    }
    private class E(val at: Long, val screen: String, val ms: Long)
    private fun list(ctx: Context, kind: String, days: Int = 3): List<E> {
        val arr = try { org.json.JSONArray(p(ctx).getString(kind, "[]")) } catch (e: Exception) { return emptyList() }
        val from = System.currentTimeMillis() - days * 86_400_000L
        return (0 until arr.length()).mapNotNull { arr.optJSONArray(it) }.map { E(it.optLong(0), it.optString(1), it.optLong(2)) }.filter { it.at >= from }
    }
    private fun s(ms: Long) = if (ms < 1000) "$ms ms" else String.format(java.util.Locale.US, "%.1f s", ms / 1000.0)

    /** One line for System health: how fast tabs show, and the screens that froze most. */
    fun info(ctx: Context): String {
        val shows = list(ctx, "show"); val fr = list(ctx, "freeze")
        if (shows.isEmpty() && fr.isEmpty()) return "Tab speed · switch tabs a few times to measure"
        val out = StringBuilder("Tab speed")
        if (shows.isNotEmpty()) { val m = shows.map { it.ms }.sorted(); out.append(" · a tab shows in ${s(m[m.size / 2])} (typical), slowest ${s(m.last())}") }
        val worst = fr.groupBy { it.screen }.map { (k, v) -> Triple(k, v.size, v.maxOf { it.ms }) }.sortedByDescending { it.third }.take(4)
        if (worst.isNotEmpty()) out.append(" · freezes (3 days): " + worst.joinToString(", ") { "${it.first} ${it.second}× up to ${s(it.third)}" })
        else out.append(" · no freezes in 3 days")
        list(ctx, "part").groupBy { it.screen }.map { (k, v) -> k to v.maxOf { it.ms } }.sortedByDescending { it.second }.take(3)
            .takeIf { it.isNotEmpty() }?.let { l -> out.append(" · slowest parts: " + l.joinToString(", ") { "${it.first} ${s(it.second)}" }) }
        return out.toString()
    }
    /** Red when a tab typically takes over a second, or the screen froze for 2 s+ in the last day. */
    fun slow(ctx: Context): Boolean {
        val m = list(ctx, "show", 1).map { it.ms }.sorted()
        return (m.size >= 3 && m[m.size / 2] > 1000) || list(ctx, "freeze", 1).any { it.ms >= 2000 }
    }
    fun lastAt(ctx: Context) = (list(ctx, "show") + list(ctx, "freeze")).maxOfOrNull { it.at } ?: 0L
}
