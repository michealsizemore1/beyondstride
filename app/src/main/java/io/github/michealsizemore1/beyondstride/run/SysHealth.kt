package io.github.michealsizemore1.beyondstride.run

import android.app.Activity
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import io.github.michealsizemore1.beyondstride.R

/**
 * 🩺 System health (Nov 27 2026): when each sync, background job, backup and data feed last worked, so a problem shows
 * up here before it shows up as wrong numbers. Also notes which screens you haven't opened lately (nothing is removed:
 * it's only there to help decide what to tidy up later).
 *
 * Everything is switchable in Settings → System health: the warnings (a red line on Today and at most one
 * notification a day when something important stops), screen-use tracking, and the Health card on Today.
 */
object SysHealth {
    private fun p(ctx: Context) = ctx.getSharedPreferences("syshealth", 0)

    /** Records that [key] just worked. Cheap; safe from any thread. */
    fun markedAt(ctx: Context, key: String): Long = try { p(ctx).getLong("ok_$key", 0L) } catch (e: Exception) { 0L }
    fun mark(ctx: Context, key: String) { try { p(ctx).edit().putLong("ok_$key", System.currentTimeMillis()).apply() } catch (e: Exception) { } }
    private fun ok(ctx: Context, key: String) = p(ctx).getLong("ok_$key", 0L)

    fun warnOn(ctx: Context) = p(ctx).getBoolean("warn", true)
    fun setWarn(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("warn", on).apply()
    fun trackOn(ctx: Context) = p(ctx).getBoolean("track", true)
    fun setTrack(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("track", on).apply()

    enum class St { OK, LATE, BAD, OFF }
    /** One line on the page. [warnH] = hours before it counts as late (red at 3×). [important] items raise the warnings. */
    class Check(val icon: String, val name: String, val at: Long, val warnH: Double, val important: Boolean, val off: String? = null, val fix: String = "", val failing: Boolean = false) {
        /** Never worked yet: measured from when this page first started watching (so a fresh install isn't all red). */
        var start = 0L
        fun status(now: Long = System.currentTimeMillis()): St { val t = if (at > 0L) at else start; return when {
            off != null -> St.OFF
            failing -> St.BAD
            t <= 0L -> St.BAD
            now - t > warnH * 3 * 3_600_000 -> St.BAD
            now - t > warnH * 3_600_000 -> St.LATE
            else -> St.OK
        } }
    }

    private fun autoLine(ctx: Context): Check {
        val jobs = try { AutoUpdates.phone(ctx) } catch (e: Exception) { emptyList() }
        val missed = jobs.filter { it.status() == AutoUpdates.St.MISSED }
        val late = jobs.count { it.status() == AutoUpdates.St.LATE }
        val name = "Automatic updates · " + when { missed.isNotEmpty() -> "${missed.size} missed: " + missed.joinToString(", ") { it.name.substringBefore(" (") }
            late > 0 -> "$late late"; else -> "all on time" }
        return Check("🕒", name, System.currentTimeMillis(), 24.0, false, if (jobs.isEmpty()) "Not checked" else null,
            "Settings → 🕒 Automatic updates shows when each one last ran.", missed.isNotEmpty())
    }

    fun checks(ctx: Context): List<Check> {
        val cloud = NutritionSync.ready(ctx)
        val sp = { n: String -> ctx.getSharedPreferences(n, 0) }
        val list = mutableListOf(
            Check("⏰", "Background jobs (hourly)", ok(ctx, "hourly"), 4.0, true, fix = "Android may be putting BeyondStride to sleep. Phone Settings → Apps → BeyondStride → Battery → Unrestricted."),
            Check("☁️", "Cloud copy", sp("cloudcopy").getLong("at", 0L), 48.0, false, if (!cloud) "Not linked" else null, "Tap Sync on Today."),
            Check("⇪", "Backup file", Backup.lastAt(ctx), 48.0, true, if (Backup.uri(ctx) == null) "Not set up" else null, "Settings → Backup → Back up now."),
            // Audit fix #9: the 11:45 PM Downloads/BeyondStride zip on its own line ("Backup file" is also refreshed when a run syncs).
            // Red when the last one is over 30 h old or the last try failed.
            Backup.dailyLastAt(ctx).let { at -> Check("🌙", "Nightly backup", at, 24.0, true, if (!Backup.dailyOn(ctx)) "Off" else null,
                Backup.dailyInfo(ctx).takeIf { it.startsWith("Nightly backup failed") } ?: "Settings → Backup. Runs at 11:45 PM; check the phone has free space.",
                Backup.dailyInfo(ctx).startsWith("Nightly backup failed") || (at > 0L && System.currentTimeMillis() - at > 30 * 3_600_000L)) },
            // 🕒 Scheduled jobs (daily summaries, the AI review, weather, update checks…) are listed once, in Automatic updates;
            // here one line says whether any were missed (Dec 12 2026, audit item 22).
            autoLine(ctx),
            Check("⌚", "Watch connected", ok(ctx, "watch"), 48.0, false, fix = "Check the watch's Bluetooth and that it's paired with this phone."),
            Check("📈", "Markets", sp("markets").getLong("at", 0L), 72.0, false, fix = "Tap the Markets card on Today."),
            Check("🔄", "Sync button last used", Local.lastSyncNow(ctx), 24.0 * 30, false),
            // 🤖 AI: red when the most recent call failed (the error is shown as the fix line).
            Check("🤖", "AI · Coach, Day Review, food", AiCheck.lastOk(ctx, "app"), 24.0 * 14, false, if (!AiFood.hasKey(ctx)) "No key" else null,
                AiCheck.lastErr(ctx, "app").let { if (it.isEmpty()) "Tap Test AI now below." else "Last error: $it" }, AiCheck.failing(ctx, "app")),
            Check("🌱", "Life data copy (BeyondStride's own)" + LifeStore.lastInfo(ctx).takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty(), LifeStore.lastOk(ctx), 24.0 * 3, false,
                fix = "Open the Life tab once; it checks the copy every 10 minutes while open."),
            Check("🌱", "Daily read from BeyondStride's copy" + LifeDaily.info(ctx).takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty(), LifeDaily.lastOk(ctx), 24.0 * 3, false,
                fix = "Open Life → Daily; each load compares it with the Command Center.", failing = LifeDaily.failing(ctx)),
            Check("🌱", "Habits from BeyondStride's copy" + LifeHabitsData.info(ctx).takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty(), LifeHabitsData.lastOk(ctx), 24.0 * 7, false,
                fix = "Open Life → 🌱 Habits; each load compares it with the Command Center.", failing = LifeHabitsData.failing(ctx)),
            Check("🌱", "Bible from BeyondStride's copy" + LifeBibleData.info2(ctx).takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty(), LifeBibleData.lastOk(ctx), 24.0 * 7, false,
                fix = "Open Life → 📖 Bible; each load compares it with the Command Center.", failing = LifeBibleData.failing(ctx)),
            Check("🌱", "Reviews from BeyondStride's copy" + LifeReviewData.info(ctx).takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty(), LifeReviewData.lastOk(ctx), 24.0 * 3, false,
                fix = "Open the Life tab; it compares the reviews every 10 minutes while open.", failing = LifeReviewData.failing(ctx)),
            Check("🌱", "Calendar from BeyondStride's copy" + LifeCalendarData.info(ctx).takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty(), LifeCalendarData.lastOk(ctx), 24.0 * 3, false,
                fix = "Open the Life tab; it compares the calendar every 10 minutes while open.", failing = LifeCalendarData.failing(ctx)),
            Check("🌱", "Life screens read BeyondStride's copy · " + LifeRead.info(ctx), LifeRead.lastAt(ctx).takeIf { it > 0L && LifeRead.on(ctx) } ?: System.currentTimeMillis(), 24.0 * 7, false,
                fix = "Open the Life tab. Turn it off below (Options) to go back to the Command Center's answers."),
            Check("✍️", LifeWrite.info(ctx), LifeWrite.lastSave(ctx).takeIf { it > 0L && LifeWrite.on(ctx) } ?: System.currentTimeMillis(), 24.0 * 7, false,
                off = if (LifeWrite.on(ctx)) null else "Off · changes go straight to the Command Center",
                fix = "Open the Life tab so the Command Center can take the waiting changes; they are already saved in BeyondStride.", failing = LifeWrite.stuck(ctx)),
            Check("🌱", "Library from BeyondStride's copy" + LifeLibraryData.info(ctx).takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty(), LifeLibraryData.lastOk(ctx), 24.0 * 7, false,
                fix = "Open Life → 📚 Library; each load compares it with the Command Center.", failing = LifeLibraryData.failing(ctx)),
            Check("🌱", "Wellness & Meditation from BeyondStride's copy" + LifeWellnessData.info(ctx).takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty(), LifeWellnessData.lastOk(ctx), 24.0 * 3, false,
                fix = "Open the Life tab; each Daily load compares it with the Command Center.", failing = LifeWellnessData.failing(ctx)),
            Check("⏱", TabSpeed.info(ctx), TabSpeed.lastAt(ctx).takeIf { it > 0L } ?: System.currentTimeMillis(), 24.0 * 30, false,
                fix = "Send a screenshot of this line: it shows which screens are slow so they can be fixed.", failing = TabSpeed.slow(ctx)),
            Check("🤖", "AI · Life tab", AiCheck.lastOk(ctx, "life"), 24.0 * 14, false, null,
                AiCheck.lastErr(ctx, "life").let { if (it.isEmpty()) "Tap Test AI now below." else "Last error: $it" }, AiCheck.failing(ctx, "life")))
        // Your other apps: when each last shared its numbers (only if installed).
        if (TodaySpending.installed(ctx)) list += Check("💳", "Spending from M&C Money", TodaySpending.read(ctx)?.second ?: 0L, 24.0 * 7, false,
            fix = "Save a transaction in M&C Money, or open it once.")
        if (try { ctx.packageManager.getPackageInfo(TodayRetirement.PKG, 0); true } catch (e: Exception) { false })
            list += Check("🏖️", "Retirement Planner", TodayRetirement.read(ctx)?.second ?: 0L, 24.0 * 30, false, fix = "Open Retirement Planner once.")
        if (TodayHealth.installed(ctx)) list += Check("❤️", "Health Records", TodayHealth.read(ctx)?.second ?: 0L, 24.0 * 30, false, fix = "Open Health Records once.")
        // 🩺 The watch app's last crash (last 30 days), with the reason, so it can be fixed (Dec 18 2026).
        sp("watchcrash").let { w -> val at = w.getLong("at", 0L)
            if (at > 0L && System.currentTimeMillis() - at < 30 * 86_400_000L) {
                val sec = w.getInt("sec", 0)
                val whenTxt = java.text.SimpleDateFormat("EEE MMM d, h:mm a", java.util.Locale.US).format(java.util.Date(at))
                val during = if (w.getBoolean("run", false)) " during a run (${sec / 60}:${"%02d".format(sec % 60)} in)" else ""
                val top = (w.getString("trace", "") ?: "").lines().firstOrNull { it.contains("beyondstride") && it.trim().startsWith("at ") }?.trim()?.removePrefix("at ").orEmpty()
                list += Check("🩺", "Watch app closed by an error $whenTxt$during", 0L, 24.0, false,
                    fix = (w.getString("what", "") ?: "") + (if (top.isNotEmpty()) " · $top" else "") + " — send a screenshot of this line.", failing = true) } }
        // 💾 The Life backup file (Dec 25 2026): who made it last, and why the page had to if BeyondStride's copy couldn't.
        if (LifeTab.on(ctx)) list += Check("💾", "Life backup file · " + CcEngine.lifeInfo(ctx).ifBlank { "not made yet" }, CcEngine.lifeAt(ctx), 48.0, false,
            fix = if (LifeBackupNative.ready(ctx)) "Open Life or Today once; the nightly backup also makes it." else "BeyondStride's copy can't make it yet (" + LifeBackupNative.why(ctx) + "), so the Command Center page does. Open Life once.")
        // 🌱 A Life restore from a backup that hasn't gone back in (shown only then; audit fix #8).
        CcEngine.lifeRestoreErr(ctx).takeIf { it.isNotBlank() }?.let { err -> list += Check("🌱", "Life restore from backup", 0L, 24.0, false, fix = err, failing = true) }

        val start = p(ctx).getLong("start", 0L).let { if (it == 0L) System.currentTimeMillis().also { n -> p(ctx).edit().putLong("start", n).apply() } else it }
        list.forEach { it.start = start }
        return list
    }

    /** Important things that have stopped (red), for the warnings. */
    fun problems(ctx: Context) = try { checks(ctx).filter { it.important && it.status() == St.BAD } } catch (e: Exception) { emptyList() }

    /** Notes when the watch was last connected to the phone. Call off the main thread. */
    fun watchCheck(ctx: Context) {
        try { val nodes = com.google.android.gms.tasks.Tasks.await(com.google.android.gms.wearable.Wearable.getNodeClient(ctx).connectedNodes, 10, java.util.concurrent.TimeUnit.SECONDS)
            if (nodes.isNotEmpty()) mark(ctx, "watch") } catch (e: Exception) { }
    }

    /** Hourly (from Reminders): one notification a day at most, when something important has stopped. */
    fun hourly(ctx: Context) {
        mark(ctx, "hourly"); watchCheck(ctx)
        try { SelfCheck.weekly(ctx) } catch (e: Exception) { }   // 🔍 once a week
        try { RunWeather.backfillWind(ctx) } catch (e: Exception) { }   // 🌬️ wind along the route for older runs (25 a day)
        try { PodcastWeek.weekly(ctx) } catch (e: Exception) { }   // 🎙 Thirty-One Miles: the week's training summary for the podcast
        if (!warnOn(ctx)) return
        val bad = problems(ctx); if (bad.isEmpty()) return
        val today = java.time.LocalDate.now().toString(); if (p(ctx).getString("notified", "") == today) return
        if (java.time.LocalTime.now().hour !in 9..20) return
        p(ctx).edit().putString("notified", today).apply()
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel("syshealth", "System health", NotificationManager.IMPORTANCE_LOW))
        val pi = PendingIntent.getActivity(ctx, 970, Intent(ctx, SystemHealthActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val text = bad.joinToString(", ") { it.name } + " stopped working. Tap to see how to fix it."
        try {
            nm.notify(970, android.app.Notification.Builder(ctx, "syshealth").setSmallIcon(R.drawable.ic_stat_run).setContentTitle("🩺 BeyondStride needs a look")
                .setContentText(text).setStyle(android.app.Notification.BigTextStyle().bigText(text)).setContentIntent(pi).setAutoCancel(true)
                .setLocalOnly(true).build())
        } catch (e: SecurityException) { }
    }

    /** A red line for the top of Today when something important stopped, or null. */
    fun todayBanner(act: Activity): View? {
        if (!warnOn(act)) return null
        val bad = problems(act); if (bad.isEmpty()) return null
        val d = { v: Int -> RunUi.dp(act, v) }
        return RunUi.text(act, "🩺 ${bad.joinToString(", ") { it.name }} stopped working · tap to fix", 0xFFFCA5A5.toInt(), 13f, true).apply {
            background = RunUi.rounded(0x33F87171, d(12).toFloat()); setPadding(d(12), d(10), d(12), d(10))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = d(8) }
            setOnClickListener { act.startActivity(Intent(act, SystemHealthActivity::class.java)) }
        }
    }

    // ── Screen use (to help tidy up later; nothing is removed) ──────────
    private val NAMES = mapOf("RunsActivity" to "Today", "LifeActivity" to "Life", "FitnessActivity" to "Fitness", "ActivitiesActivity" to "Activities",
        "NutritionActivity" to "Nutrition", "AppsActivity" to "Apps", "CoachActivity" to "Coach", "SpendingActivity" to "Spending details",
        "ReadinessActivity" to "Readiness", "RunDetailActivity" to "Run details",
        "WorkoutsActivity" to "Workouts", "WorkoutEditActivity" to "Workout editor", "TrailsActivity" to "Trails", "LiveTrackActivity" to "LiveTrack",
        "NutritionToolsActivity" to "Nutrition tools", "FoodAddActivity" to "Add food", "ScreensActivity" to "Watch screens", "RunSettingsActivity" to "Settings",
        "ActivityEditActivity" to "Edit activity", "SystemHealthActivity" to "System health")
    private fun u(ctx: Context) = ctx.getSharedPreferences("screenuse", 0)

    fun install(app: Application) {
        if (u(app).getLong("since", 0L) == 0L) u(app).edit().putLong("since", System.currentTimeMillis()).apply()
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(a: Activity) { if (trackOn(a)) try { u(a).edit().putLong(a.javaClass.simpleName, System.currentTimeMillis()).apply() } catch (e: Exception) { } }
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }

    /** (screen, last opened or 0) for screens not opened in [days], once tracking has run that long; null before then. */
    fun unused(ctx: Context, days: Int = 30): List<Pair<String, Long>>? {
        val since = u(ctx).getLong("since", 0L); val now = System.currentTimeMillis()
        if (since == 0L || now - since < days * 86_400_000L) return null
        return NAMES.filterKeys { it != "SystemHealthActivity" && it != "RunSettingsActivity" }.map { (k, n) -> n to u(ctx).getLong(k, 0L) }
            .filter { now - it.second > days * 86_400_000L }.sortedBy { it.second }
    }
    fun trackingDays(ctx: Context) = u(ctx).getLong("since", 0L).let { if (it == 0L) 0 else ((System.currentTimeMillis() - it) / 86_400_000L).toInt() }
}

/** Settings → 🩺 System health. */
class SystemHealthActivity : Activity() {
    private var aiTesting = false
    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); render() }
    override fun onResume() { super.onResume(); render() }

    private fun ago(ms: Long): String {
        if (ms <= 0L) return "never"
        val m = (System.currentTimeMillis() - ms) / 60_000L
        return when { m < 1 -> "just now"; m < 60 -> "$m min ago"; m < 48 * 60 -> "${m / 60} h ago"; else -> "${m / 1440} days ago" }
    }

    private fun render() {
        val ctx = this; val d = { v: Int -> RunUi.dp(ctx, v) }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(d(14), d(40), d(14), d(28)) }
        col.addView(RunUi.text(this, "‹ Settings", RunUi.ACCENT, 15f, true).apply { setPadding(0, 0, 0, d(8)); setOnClickListener { finish() } })
        col.addView(RunUi.text(this, "🩺 System health", Color.WHITE, 26f, true))
        val checks = SysHealth.checks(this)
        val bad = checks.count { it.status() == SysHealth.St.BAD }; val late = checks.count { it.status() == SysHealth.St.LATE }
        col.addView(RunUi.text(this, when { bad > 0 -> "$bad need a look" + (if (late > 0) " · $late running late" else ""); late > 0 -> "Everything works · $late running late"; else -> "✅ Everything is working" },
            if (bad > 0) 0xFFF87171.toInt() else if (late > 0) 0xFFFBBF24.toInt() else 0xFF4ADE80.toInt(), 14f, true).apply { setPadding(0, d(4), 0, d(8)) })

        val card = RunUi.card(this).apply { orientation = LinearLayout.VERTICAL }
        checks.forEach { c ->
            val st = c.status()
            val (dot, color) = when (st) { SysHealth.St.OK -> "🟢" to Color.WHITE; SysHealth.St.LATE -> "🟡" to 0xFFFBBF24.toInt(); SysHealth.St.BAD -> "🔴" to 0xFFF87171.toInt(); SysHealth.St.OFF -> "⚪" to RunUi.MUTED }
            val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, d(8), 0, d(8)) }
            row.addView(LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(RunUi.text(ctx, "$dot  ${c.icon} ${c.name}", color, 14f, true), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(RunUi.text(ctx, c.off ?: ago(c.at), RunUi.MUTED, 12.5f)) })
            if ((st == SysHealth.St.BAD || st == SysHealth.St.LATE) && c.fix.isNotEmpty())
                row.addView(RunUi.text(this, c.fix, RunUi.MUTED, 12f).apply { setPadding(d(26), d(2), 0, 0) })
            // 🩺 The watch crash line can be cleared once it's been seen or fixed (audit Dec 20 2026: it stayed red 30 days).
            if (c.icon == "🩺" && c.name.startsWith("Watch app closed"))
                row.addView(RunUi.text(this, "✓ Got it — clear this line", RunUi.ACCENT, 13f, true).apply { setPadding(d(26), d(6), 0, 0)
                    setOnClickListener { getSharedPreferences("watchcrash", 0).edit().clear().apply(); render() } })
            card.addView(row)
        }
        col.addView(card)
        col.addView(RunUi.text(this, "🕒 Automatic updates: what runs when, and when it last ran ›", RunUi.ACCENT, 14f, true).apply {
            setPadding(0, d(12), 0, d(2)); setOnClickListener { startActivity(Intent(ctx, AutoUpdatesActivity::class.java)) } })
        col.addView(RunUi.button(this, "🔄 Sync everything now", RunUi.ACCENT) {
            android.widget.Toast.makeText(ctx, "Syncing…", android.widget.Toast.LENGTH_SHORT).show()
            Thread { try { Local.syncNow(applicationContext) } catch (e: Exception) { }; runOnUiThread { if (!isFinishing) render() } }.start()
        }.apply { layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = d(10) } })

        // 🤖 AI check: a tiny question to each model and to the Life tab's AI.
        col.addView(RunUi.text(this, "🤖 AI check", Color.WHITE, 16f, true).apply { setPadding(0, d(20), 0, d(4)) })
        val ac = RunUi.card(this).apply { orientation = LinearLayout.VERTICAL }
        val (testAt, tests) = AiCheck.lastTest(this)
        ac.addView(RunUi.text(this, when { testAt == 0L -> "Not tested yet — tap below (takes up to a minute; costs a fraction of a cent)."
            tests.all { it.ok } -> "✅ All AI working · tested ${ago(testAt)}"
            else -> "${tests.count { !it.ok }} not working · tested ${ago(testAt)}" },
            if (testAt == 0L) RunUi.MUTED else if (tests.all { it.ok }) 0xFF4ADE80.toInt() else 0xFFF87171.toInt(), 14f, true))
        tests.forEach { r ->
            ac.addView(RunUi.text(this, (if (r.ok) "✅  " else "❌  ") + r.name + (if (r.ms > 0) " · ${"%.1f".format(r.ms / 1000.0)} s" else ""), Color.WHITE, 13.5f).apply { setPadding(0, d(10), 0, 0) })
            if (!r.ok) ac.addView(RunUi.text(this, r.detail, 0xFFFCA5A5.toInt(), 12f).apply { setPadding(d(24), d(2), 0, 0) })
        }
        col.addView(ac)
        col.addView(RunUi.button(this, if (aiTesting) "Testing…" else "🤖 Test AI now", RunUi.CARD, Color.WHITE) {
            if (aiTesting) return@button
            aiTesting = true; render()
            Thread { AiCheck.test(this) { aiTesting = false; if (!isFinishing) render() } }.start()
        }.apply { layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = d(8) } })

        // 🔍 Weekly self-check (see SelfCheck).
        col.addView(RunUi.text(this, "🔍 Weekly self-check", Color.WHITE, 16f, true).apply { setPadding(0, d(20), 0, d(4)) })
        val sc = RunUi.card(this).apply { orientation = LinearLayout.VERTICAL }
        if (SelfCheck.needsIgnoreSetup(this) && SelfCheck.lastAt(this) > 0) SelfCheck.runInBackground(this) { runOnUiThread { if (!isFinishing && !isDestroyed) render() } }
        val found = if (SelfCheck.needsIgnoreSetup(this) && SelfCheck.lastAt(this) > 0) emptyList() else SelfCheck.last(this); val ran = SelfCheck.lastAt(this)
        sc.addView(RunUi.text(this, when { ran == 0L -> "Hasn't run yet — it runs on its own each Sunday, or tap below."
            found.isEmpty() -> "✅ Nothing to look at · checked ${ago(ran)}"
            else -> "${found.size} thing${if (found.size == 1) "" else "s"} to look at · checked ${ago(ran)}" },
            if (found.isEmpty()) 0xFF4ADE80.toInt() else 0xFFFBBF24.toInt(), 14f, true))
        found.forEach { f ->
            sc.addView(RunUi.text(this, "${f.icon}  ${f.text}", Color.WHITE, 13.5f).apply { setPadding(0, d(10), 0, 0) })
            if (f.fix.isNotEmpty()) sc.addView(RunUi.text(this, f.fix, RunUi.MUTED, 12f).apply { setPadding(d(24), d(2), 0, 0) })
            sc.addView(RunUi.text(this, "✕ Ignore this", 0xFF93C5FD.toInt(), 12.5f, true).apply { setPadding(d(24), d(6), 0, d(2))
                setOnClickListener { SelfCheck.ignore(ctx, f); render() } })
        }
        val nIg = SelfCheck.ignored(this).size
        if (nIg > 0) sc.addView(RunUi.text(this, "↺ Show $nIg ignored item${if (nIg == 1) "" else "s"} again", 0xFF93C5FD.toInt(), 12.5f).apply { setPadding(0, d(10), 0, 0)
            setOnClickListener { SelfCheck.unignoreAll(ctx); SelfCheck.runInBackground(ctx) { runOnUiThread { if (!isFinishing && !isDestroyed) render() } } } })
        sc.addView(RunUi.text(this, "Looks for: missed nightly backups and apps not in them yet, missing day reviews, nutrition and run numbers that can't be right, and M&C Money items stuck as pending, future bills counted as pending, or entered twice. It only reads — nothing is changed.", RunUi.DIM, 11.5f).apply { setPadding(0, d(10), 0, 0) })
        col.addView(sc)
        col.addView(RunUi.button(this, "🔍 Run the self-check now", RunUi.CARD, Color.WHITE) {
            android.widget.Toast.makeText(ctx, "Checking…", android.widget.Toast.LENGTH_SHORT).show()
            SelfCheck.runInBackground(this) { runOnUiThread { if (!isFinishing && !isDestroyed) render() } }
        }.apply { layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = d(8) } })

        // Screens you haven't opened lately.
        col.addView(RunUi.text(this, "Screens you haven't used lately", Color.WHITE, 16f, true).apply { setPadding(0, d(20), 0, d(4)) })
        val un = SysHealth.unused(this)
        col.addView(RunUi.text(this, when {
            !SysHealth.trackOn(this) -> "Tracking is off."
            un == null -> "Collecting for 30 days (${SysHealth.trackingDays(this)} so far). Then this lists screens you haven't opened in a month, to help decide what to tidy up. Nothing is ever removed on its own."
            un.isEmpty() -> "You've used every screen in the last 30 days."
            else -> un.joinToString("\n") { "• ${it.first} — " + (if (it.second == 0L) "not opened since tracking began" else "last opened ${ago(it.second)}") } +
                "\n\nNothing is removed on its own. If you never use one, ask Claude to tidy it up."
        }, RunUi.MUTED, 13f))

        // Switches: everything here can be turned off.
        col.addView(RunUi.text(this, "Options", Color.WHITE, 16f, true).apply { setPadding(0, d(20), 0, d(4)) })
        fun sw(label: String, sub: String, on: Boolean, set: (Boolean) -> Unit) = col.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, d(8), 0, d(8))
            addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                addView(RunUi.text(ctx, label, Color.WHITE, 14f, true)); addView(RunUi.text(ctx, sub, RunUi.MUTED, 12f)) },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(android.widget.Switch(ctx).apply { isChecked = on; setOnCheckedChangeListener { _, v -> set(v); render() } })
        })
        sw("Warn me when something stops", "A red line on Today and at most one notification a day (phone only)", SysHealth.warnOn(this)) { SysHealth.setWarn(this, it) }
        sw("Weekly self-check notification", "Sunday daytime, only when it finds something (phone only)", SelfCheck.notifyOn(this)) { SelfCheck.setNotify(this, it) }
        sw("Track which screens I use", "Stays on this phone; only used for the list above", SysHealth.trackOn(this)) { SysHealth.setTrack(this, it) }
        sw("Life saving by BeyondStride", "Daily checks, Today's Focus, Wellness, Meditation, Habits, Calendar events, Reviews and Library books are saved by BeyondStride first, then the Command Center is kept in step. Off = saved by the Command Center as before", LifeWrite.on(this)) { LifeWrite.setOn(this, it) }
        sw("Life screens read BeyondStride's copy", "Daily, Wellness, Reviews, Calendar, Bible, Habits. An area whose 🌱 check fails goes back to the Command Center's answers by itself", LifeRead.on(this)) { LifeRead.setOn(this, it) }
        sw("Calendar card on Today", "Coming up on the Life tab's calendar (not workouts)", TodayCalendar.shown(this)) { TodayCalendar.setShown(this, it) }

        setContentView(ScrollView(this).apply { setBackgroundColor(RunUi.BG); addView(col) })
    }
}
