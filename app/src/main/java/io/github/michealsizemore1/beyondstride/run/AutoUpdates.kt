package io.github.michealsizemore1.beyondstride.run

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * 🕒 Automatic updates (owner's request, Dec 7 2026): everything that runs on its own (BeyondStride's background
 * jobs, your other apps, the website's GitHub data feeds and the Claude scheduled tasks), with when each is supposed
 * to happen and when it last actually did. Settings → 🕒 Automatic updates (also linked from System health).
 *
 * Last-run times: BeyondStride's own jobs from SysHealth.mark()/their stores; other apps from their backup copies
 * (AllBackupProvider info); GitHub feeds from the GitHub API (latest run of each workflow); Claude tasks from
 * data/task-runs.json on the website, which each scheduled task updates at the end of its run.
 * Only reads; nothing personal is sent anywhere (two public GET requests).
 */
object AutoUpdates {
    private const val REPO = "michealsizemore1/ChatGPT-The-Master-App"
    private const val SITE = "https://michealsizemore1.github.io/ChatGPT-The-Master-App/"
    private val DENVER: ZoneId = ZoneId.of("America/Denver")
    private val UTC: ZoneId = ZoneId.of("UTC")
    private val ALL = DayOfWeek.values().toSet()
    private val WEEKDAYS = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)

    /**
     * When something is supposed to run. [times] in [zone] on [days] (or on [monthDay]); [once] = a single date.
     * [everyMin] = "about every N minutes" (no fixed clock). With none of them it only happens when needed.
     */
    class Sched(val text: String, val times: List<LocalTime> = emptyList(), val days: Set<DayOfWeek> = ALL, val zone: ZoneId = DENVER,
                val monthDay: Int = 0, val once: ZonedDateTime? = null, val everyMin: Int = 0, val graceMin: Int = 60, var since: Long = 0L) {
        private fun occurrences(now: ZonedDateTime): List<ZonedDateTime> {
            once?.let { return listOf(it) }
            if (times.isEmpty()) return emptyList()
            val base = now.withZoneSameInstant(zone).toLocalDate()
            val out = ArrayList<ZonedDateTime>()
            for (off in -40..40) {
                val d = base.plusDays(off.toLong())
                if (monthDay > 0) { if (d.dayOfMonth != monthDay) continue } else if (d.dayOfWeek !in days) continue
                times.forEach { out += d.atTime(it).atZone(zone) }
            }
            return out.sorted()
        }
        fun next(now: ZonedDateTime = ZonedDateTime.now()): ZonedDateTime? =
            if (everyMin > 0) null else occurrences(now).firstOrNull { it.isAfter(now) }
        /** The latest time it should have run (none before [since]: when the job, or this screen, was set up). */
        fun prev(now: ZonedDateTime = ZonedDateTime.now()): ZonedDateTime? =
            (if (everyMin > 0) now.minusMinutes(everyMin.toLong()) else occurrences(now).lastOrNull { !it.isAfter(now) })
                ?.takeIf { it.toInstant().toEpochMilli() >= since }
        val fixed get() = everyMin > 0 || times.isNotEmpty() || once != null
    }

    enum class St { OK, LATE, MISSED, WAITING, NONE }
    /** One line: [last] = when it last ran (0 = never/unknown); [ok] = false when the last run failed. */
    class Job(val icon: String, val name: String, val sched: Sched, val last: Long, val ok: Boolean = true, val note: String = "", val unknown: Boolean = false) {
        fun status(now: ZonedDateTime = ZonedDateTime.now()): St {
            if (unknown) return St.NONE
            if (!ok) return St.MISSED
            if (!sched.fixed) return if (last > 0) St.OK else St.NONE
            val prev = sched.prev(now) ?: return if (last > 0) St.OK else St.NONE
            val due = prev.toInstant().toEpochMilli() - sched.graceMin * 60_000L   // a run a little early still counts
            val waitUntil = prev.toInstant().toEpochMilli() + sched.graceMin * 60_000L
            return when {
                last >= due -> St.OK
                System.currentTimeMillis() < waitUntil -> St.WAITING      // due just now; give it time to finish
                last <= 0L -> St.MISSED
                else -> {
                    // Missed the latest one; two or more missed in a row is "missed", one is "late".
                    val earlier = sched.prev(prev.minusSeconds(1))
                    if (earlier != null && last < earlier.toInstant().toEpochMilli() - sched.graceMin * 60_000L) St.MISSED else St.LATE
                }
            }
        }
    }

    private fun t(h: Int, m: Int) = LocalTime.of(h, m)
    private fun sh(ctx: Context, key: String) = ctx.getSharedPreferences("syshealth", 0).getLong("ok_$key", 0L)

    /** BeyondStride's own background work on this phone. */
    fun phone(ctx: Context): List<Job> {
        val sp = { n: String -> ctx.getSharedPreferences(n, 0) }
        val stand = sp("standalone")
        // Some of these times only started being recorded with this screen: don't call a run "missed" from before then.
        val first = cache(ctx).getLong("firstSeen", 0L).let { if (it == 0L) System.currentTimeMillis().also { n -> cache(ctx).edit().putLong("firstSeen", n).apply() } else it }
        return listOf(
            Job("⏰", "Background check (activities, weight, blood pressure, nutrition, calendar, System health)", Sched("About every hour", everyMin = 60, graceMin = 120), sh(ctx, "hourly")),
            Job("❤️", "Health Connect activities import", Sched("Every hour, and when you open the app", everyMin = 60, graceMin = 120),
                stand.getLong("hcAt", 0L), note = if (!ActivityImport.enabled(ctx)) "Off" else "", unknown = !ActivityImport.enabled(ctx)),
            Job("☁️", "Daily summary to the cloud", Sched("Whenever the day's numbers change"), sh(ctx, "daily")),
            Job("🌙", "Nightly backup (with all your apps' data)", Sched("11:45 PM every night", listOf(t(23, 45)), graceMin = 90),
                Backup.dailyLastAt(ctx), ok = !Backup.dailyInfo(ctx).startsWith("Nightly backup failed"), note = if (!Backup.dailyOn(ctx)) "Off" else "", unknown = !Backup.dailyOn(ctx)),
            Job("🤖", "Daily AI Review (yesterday, full)", Sched("Each morning, when the Life tab or Today's Life card first loads", listOf(t(9, 0)), graceMin = 15 * 60), sh(ctx, "fullreview")),
            Job("🌙", "Nightly job (Weekly Run Notes on Saturday)", Sched("11:50 PM every night", listOf(t(23, 50)), graceMin = 90), sh(ctx, "dayreview")),
            Job("🎙", "Thirty-One Miles: week's training summary for the podcast", Sched("Saturday from 8 PM (caught up Sunday/Monday)", listOf(t(20, 0)), setOf(DayOfWeek.SATURDAY), graceMin = 48 * 60), PodcastWeek.lastAt(ctx), note = if (!PodcastWeek.on(ctx)) "Off" else PodcastWeek.lastError(ctx), unknown = !PodcastWeek.on(ctx)),
            Job("📝", "Weekly Run Notes", Sched("Saturday 11:50 PM (end of the Sunday–Saturday week)", listOf(t(23, 50)), setOf(DayOfWeek.SATURDAY), graceMin = 120), sh(ctx, "weeklywrap")),
            Job("🔍", "Self-check (backups, reviews, impossible numbers, M&C Money)", Sched("Sundays, between 9 AM and 7 PM", listOf(t(9, 0)), setOf(DayOfWeek.SUNDAY), graceMin = 10 * 60), SelfCheck.lastAt(ctx)),
            Job("🍝", "Pre-fueling reminder", Sched("5–9 PM the evening before a hard or long workout (only then)"), sh(ctx, "prefuel")),
            Job("🌱", "Copy of your Life data", Sched("While the Life tab is open: every 10 minutes"), LifeStore.lastOk(ctx)),
            Job("🎧", "Chronicle → Bible Audio check", Sched("Each time the Life tab starts"), sh(ctx, "chronicle")),
            Job("⬆️", "Update check for your apps", Sched("When you open the Apps tab"), sh(ctx, "appupdates")),
            Job("🌤", "Weather for Today", Sched("About hourly while you use Today"), sp("todayweather").getLong("at", 0L)),
        ).onEach { if (it.last <= 0L) it.sched.since = first }
    }

    /** Your other Sizemore apps: their backup copies (made each time the app goes to the background). Call off the main thread. */
    fun apps(ctx: Context): List<Job> = try {
        AppsBackup.states(ctx).filter { it.supported }.sortedBy { AppsBackup.nameOf(it.app.pkg).lowercase() }.map { s ->
            Job("📲", AppsBackup.nameOf(s.app.pkg), Sched("Backup copy each time you leave the app"), s.at)
        }
    } catch (e: Exception) { emptyList() }

    /** Things in the other apps that happen on their own but BeyondStride can't see (schedule only). */
    val APP_NOTES = listOf(
        "⬆️ Each app checks for its own updates when you open it (at most every 3 hours).",
        "⏰ Chronicle reminds you daily at the time you set (quiet when today's reading is done).",
        "❤️ Health Records saves a backup to Downloads/Health Records once a day.",
        "🏃 Track & Field and Cross Country download their newest data each time you open them.")

    /** The website's GitHub data feeds: workflow file → (icon, name, schedule). Cron times are UTC.
     *  GitHub runs scheduled workflows "best effort" and skips some when it's busy (the XC meets feed, every 3 h, often ran
     *  only every 9–24 h), so the grace here is how stale the data may get before the dot turns, not one skipped slot
     *  (Dec 12 2026, owner's screenshot: red/yellow dots for feeds that were working). */
    private val FEEDS = listOf(
        Triple("update-tf-news.yml", "🏟️ Track & Field news", Sched("Every 6 hours", listOf(t(0, 41), t(6, 41), t(12, 41), t(18, 41)), zone = UTC, graceMin = 12 * 60)),
        Triple("chronicle-voice-2.yml", "🎙️ Chronicle expressive voice (until the year is recorded)", Sched("Every 6 hours", listOf(t(0, 17), t(6, 17), t(12, 17), t(18, 17)), zone = UTC, graceMin = 12 * 60)),
        Triple("update-xc-news.yml", "🌲 Cross Country news", Sched("Every 6 hours", listOf(t(0, 17), t(6, 17), t(12, 17), t(18, 17)), zone = UTC, graceMin = 12 * 60)),
        Triple("update-xc-meets.yml", "🌲 Cross Country meets (website)", Sched("Every 3 hours", (0..21 step 3).map { t(it, 23) }, zone = UTC, graceMin = 18 * 60)),
        Triple("update-top25-stories.yml", "🏈 Saturday Top 25 stories", Sched("Sundays", listOf(t(18, 0)), setOf(DayOfWeek.SUNDAY), zone = UTC, graceMin = 120)),
        Triple("update-msiz-market-data.yml", "📈 MSIZ market data", Sched("Weekdays every 15 min (6 AM–4 PM), every 30 min overnight Sun–Fri, plus daily",
            listOf(t(1, 15)), zone = UTC, graceMin = 20 * 60)),
    )

    /** Claude scheduled tasks (cloud): key in data/task-runs.json → (icon, name, schedule). */
    private val TASKS = listOf(
        Triple("audit", "🔎 BeyondStride weekly audit", Sched("Sundays", listOf(t(23, 55)), setOf(DayOfWeek.SUNDAY), graceMin = 180, since = LocalDate.parse("2026-12-07").atStartOfDay(DENVER).toInstant().toEpochMilli())),
        Triple("athletics", "🏃 Running & Athletics apps refresh", Sched("Mondays and Thursdays", listOf(t(5, 41)), setOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY), graceMin = 180, since = LocalDate.parse("2026-12-07").atStartOfDay(DENVER).toInstant().toEpochMilli())),
        Triple("drone", "🚁 Drone Academy rules check", Sched("1st of each month", listOf(t(13, 34)), monthDay = 1, graceMin = 240, since = LocalDate.parse("2026-12-06").atStartOfDay(DENVER).toInstant().toEpochMilli())),
        Triple("albums", "🎸 Album singing-voice refresh", Sched("1st of each month", listOf(t(13, 23)), monthDay = 1, graceMin = 360, since = LocalDate.parse("2026-12-25").atStartOfDay(DENVER).toInstant().toEpochMilli())),
        Triple("tyo", "🎙 Ten Years Out weekly episode", Sched("Fridays", listOf(t(5, 12)), setOf(DayOfWeek.FRIDAY), graceMin = 300, since = LocalDate.parse("2026-12-26").atStartOfDay(DENVER).toInstant().toEpochMilli())),
        Triple("cf", "🕵️ The Calloway Files weekly episode (Premiere)", Sched("Saturdays", listOf(t(6, 19)), setOf(DayOfWeek.SATURDAY), graceMin = 360, since = LocalDate.parse("2026-12-27").atStartOfDay(DENVER).toInstant().toEpochMilli())),
        Triple("ccc", "☕ Cold Case Coffee weekly episode", Sched("Wednesdays", listOf(t(5, 33)), setOf(DayOfWeek.WEDNESDAY), graceMin = 300, since = LocalDate.parse("2026-12-26").atStartOfDay(DENVER).toInstant().toEpochMilli())),
        Triple("tom", "🏃 Thirty-One Miles weekly episode", Sched("Sundays", listOf(t(5, 47)), setOf(DayOfWeek.SUNDAY), graceMin = 300, since = LocalDate.parse("2026-12-26").atStartOfDay(DENVER).toInstant().toEpochMilli())),
        Triple("cleanup", "🧹 BeyondStride cleanup check-in (one time)", Sched("Once", once = LocalDate.of(2026, 12, 27).atTime(10, 0).atZone(DENVER), graceMin = 240)),
    )

    private fun get(url: String): String? = try {
        (URL(url).openConnection() as HttpURLConnection).run {
            connectTimeout = 10_000; readTimeout = 15_000
            setRequestProperty("User-Agent", "BeyondStride"); setRequestProperty("Accept", "application/vnd.github+json")
            if (responseCode != 200) null else inputStream.bufferedReader().use { it.readText() }
        }
    } catch (e: Exception) { null }

    private fun cache(ctx: Context) = ctx.getSharedPreferences("autoupdates", 0)
    var lastError = ""

    /** GitHub feeds and Claude tasks with their last runs (cached 10 minutes). Call off the main thread. */
    fun remote(ctx: Context, force: Boolean = false): Pair<List<Job>, List<Job>> {
        val c = cache(ctx); val fresh = System.currentTimeMillis() - c.getLong("at", 0L) < 10 * 60_000L
        if (force || !fresh) {
            var fails = 0
            val runs = JSONObject(c.getString("runs", "{}") ?: "{}")
            FEEDS.forEach { (file, _, _) ->
                val j = get("https://api.github.com/repos/$REPO/actions/workflows/$file/runs?per_page=5&event=schedule")
                    ?.let { try { JSONObject(it).optJSONArray("workflow_runs") } catch (e: Exception) { null } }
                if (j == null) { fails++; return@forEach }
                // The newest finished run (a run in progress counts once it has finished).
                val r = (0 until j.length()).map { j.getJSONObject(it) }.firstOrNull { it.optString("status") == "completed" } ?: return@forEach
                runs.put(file, JSONObject().put("at", r.optString("run_started_at", r.optString("created_at"))).put("ok", r.optString("conclusion") == "success"))
            }
            val tasks = get(SITE + "data/task-runs.json?v=" + System.currentTimeMillis())
            if (tasks == null) fails++
            c.edit().putString("runs", runs.toString()).apply {
                if (tasks != null) putString("tasks", tasks)
                if (fails < FEEDS.size + 1) putLong("at", System.currentTimeMillis())
            }.apply()
            lastError = if (fails == FEEDS.size + 1) "Couldn't reach GitHub. Showing the last times seen." else ""
        }
        val runs = try { JSONObject(c.getString("runs", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
        val tasks = try { JSONObject(c.getString("tasks", "{}") ?: "{}").optJSONObject("tasks") ?: JSONObject() } catch (e: Exception) { JSONObject() }
        val feeds = FEEDS.map { (file, name, s) ->
            val r = runs.optJSONObject(file)
            Job(name.substringBefore(' '), name.substringAfter(' '), s, r?.let { iso(it.optString("at")) } ?: 0L, r?.optBoolean("ok", true) ?: true,
                if (r != null && !r.optBoolean("ok", true)) "Last run failed" else "")
        }
        val cl = TASKS.map { (key, name, s) ->
            val r = tasks.optJSONObject(key)
            Job(name.substringBefore(' '), name.substringAfter(' '), s, r?.let { iso(it.optString("at")) } ?: 0L, r?.optBoolean("ok", true) ?: true, r?.optString("note").orEmpty())
        }
        return feeds to cl
    }
    fun remoteCheckedAt(ctx: Context) = cache(ctx).getLong("at", 0L)

    private fun iso(s: String): Long = try { java.time.OffsetDateTime.parse(s).toInstant().toEpochMilli() } catch (e: Exception) { 0L }
    fun fmtT(mins: Int) = LocalTime.of(mins / 60, mins % 60).format(java.time.format.DateTimeFormatter.ofPattern("h:mm a", java.util.Locale.US))

    /** "Today 5:41 AM" / "Yesterday 11:50 PM" / "Sun Dec 6, 11:55 PM" in the phone's time zone. */
    fun when_(ms: Long): String {
        if (ms <= 0L) return "not yet"
        val z = java.time.Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()); return whenZ(z)
    }
    fun whenZ(z0: ZonedDateTime): String {
        val z = z0.withZoneSameInstant(ZoneId.systemDefault()); val today = LocalDate.now()
        val tm = z.format(java.time.format.DateTimeFormatter.ofPattern("h:mm a", java.util.Locale.US))
        return when (z.toLocalDate()) {
            today -> "Today $tm"; today.minusDays(1) -> "Yesterday $tm"; today.plusDays(1) -> "Tomorrow $tm"
            else -> z.format(java.time.format.DateTimeFormatter.ofPattern(if (z.year == today.year) "EEE MMM d" else "EEE MMM d yyyy", java.util.Locale.US)) + ", $tm"
        }
    }
    /** The schedule in words with clock times in the phone's zone (e.g. "Every 6 hours · 5:41 AM, 11:41 AM, …"). */
    fun schedText(s: Sched): String {
        if (s.times.isEmpty() || s.once != null) return s.text
        val today = LocalDate.now(s.zone)
        val local = s.times.map { today.atTime(it).atZone(s.zone).withZoneSameInstant(ZoneId.systemDefault()).toLocalTime() }.sorted()
        if (s.text.contains("AM") || s.text.contains("PM")) return s.text
        val f = java.time.format.DateTimeFormatter.ofPattern("h:mm a", java.util.Locale.US)
        return s.text + " · " + if (local.size > 4) "at :" + String.format("%02d", local.first().minute) + " past " + local.joinToString(", ") { it.format(java.time.format.DateTimeFormatter.ofPattern("h a", java.util.Locale.US)) }
            else local.joinToString(", ") { it.format(f) }
    }
}

class AutoUpdatesActivity : Activity() {
    private var feeds: List<AutoUpdates.Job>? = null
    private var tasks: List<AutoUpdates.Job>? = null
    private var apps: List<AutoUpdates.Job>? = null
    private var loading = false

    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); render(); load(false) }
    override fun onResume() { super.onResume(); if (feeds != null) render() }

    private fun load(force: Boolean) {
        if (loading) return; loading = true
        Thread {
            val r = try { AutoUpdates.remote(applicationContext, force) } catch (e: Exception) { null }
            val a = AutoUpdates.apps(applicationContext)
            runOnUiThread { loading = false; if (r != null) { feeds = r.first; tasks = r.second }; apps = a; if (!isFinishing) render() }
        }.start()
    }

    private fun render() {
        val ctx = this; val d = { v: Int -> RunUi.dp(ctx, v) }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(d(14), d(40), d(14), d(28)) }
        col.addView(RunUi.text(this, "‹ Back", RunUi.ACCENT, 15f, true).apply { setPadding(0, 0, 0, d(8)); setOnClickListener { finish() } })
        col.addView(RunUi.text(this, "🕒 Automatic updates", Color.WHITE, 26f, true))
        col.addView(RunUi.text(this, "Everything that runs on its own: when it's supposed to happen and when it last did. Times are this phone's time.", RunUi.MUTED, 13f).apply { setPadding(0, d(4), 0, d(6)) })
        col.addView(RunUi.text(this, "🟢 on time   🟡 missed the last one   🔴 missed 2+ or failed   ⏳ due now   ⚪ only when needed, or not due yet", RunUi.DIM, 11.5f).apply { setPadding(0, 0, 0, d(6)) })

        fun section(title: String, jobs: List<AutoUpdates.Job>?, empty: String) {
            col.addView(RunUi.section(this, title))
            val card = RunUi.card(this).apply { orientation = LinearLayout.VERTICAL }
            if (jobs == null) card.addView(RunUi.text(this, if (loading) "Checking…" else empty, RunUi.MUTED, 13f))
            else if (jobs.isEmpty()) card.addView(RunUi.text(this, empty, RunUi.MUTED, 13f))
            jobs?.forEachIndexed { i, j ->
                val st = j.status()
                val (dot, color) = when (st) {
                    AutoUpdates.St.OK -> "🟢" to Color.WHITE; AutoUpdates.St.LATE -> "🟡" to 0xFFFBBF24.toInt()
                    AutoUpdates.St.MISSED -> "🔴" to 0xFFF87171.toInt(); AutoUpdates.St.WAITING -> "⏳" to Color.WHITE
                    AutoUpdates.St.NONE -> "⚪" to RunUi.MUTED }
                val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, d(if (i == 0) 2 else 10), 0, d(10)) }
                row.addView(RunUi.text(ctx, "$dot  ${j.icon} ${j.name}", color, 14f, true))
                row.addView(RunUi.text(ctx, "Scheduled: " + AutoUpdates.schedText(j.sched), RunUi.MUTED, 12.5f).apply { setPadding(d(26), d(2), 0, 0) })
                row.addView(RunUi.text(ctx, "Last ran: " + AutoUpdates.when_(j.last) + (if (!j.ok) " · failed" else ""),
                    if (!j.ok) 0xFFF87171.toInt() else Color.WHITE, 12.5f).apply { setPadding(d(26), d(1), 0, 0) })
                j.sched.next()?.let { n -> row.addView(RunUi.text(ctx, "Next: " + AutoUpdates.whenZ(n), RunUi.MUTED, 12.5f).apply { setPadding(d(26), d(1), 0, 0) }) }
                if (j.note.isNotBlank()) row.addView(RunUi.text(ctx, j.note, RunUi.DIM, 12f).apply { setPadding(d(26), d(1), 0, 0) })
                if (i > 0) card.addView(android.view.View(ctx).apply { setBackgroundColor(0x22FFFFFF) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1))
                card.addView(row)
            }
            col.addView(card)
        }

        section("📱 BEYONDSTRIDE (THIS PHONE)", AutoUpdates.phone(this), "")
        section("🤖 CLAUDE SCHEDULED TASKS (CLOUD)", tasks, "Couldn't load. Tap Refresh below.")
        section("🌐 WEBSITE DATA FEEDS (GITHUB)", feeds, "Couldn't load. Tap Refresh below.")
        section("📲 YOUR OTHER APPS", apps, "No other Sizemore apps found.")
        col.addView(RunUi.card(this).apply {
            orientation = LinearLayout.VERTICAL
            AutoUpdates.APP_NOTES.forEach { addView(RunUi.text(ctx, it, RunUi.MUTED, 12.5f).apply { setPadding(0, d(3), 0, d(3)) }) }
        }.apply { layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = d(8) } })

        val checked = AutoUpdates.remoteCheckedAt(this)
        col.addView(RunUi.text(this, (if (AutoUpdates.lastError.isNotEmpty()) AutoUpdates.lastError + " " else "") +
            "Cloud and GitHub times checked " + AutoUpdates.when_(checked).replaceFirstChar { it.lowercase() } + ". GitHub can start its feeds 5–30 minutes late.",
            RunUi.DIM, 11.5f).apply { setPadding(0, d(12), 0, 0) })
        col.addView(RunUi.button(this, if (loading) "Checking…" else "🔄 Refresh", RunUi.ACCENT) { load(true); render() }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = d(10) } })

        val sv = ScrollView(this).apply { setBackgroundColor(RunUi.BG); addView(col) }
        val y = (window.decorView.findViewWithTag<ScrollView>("auto_sv"))?.scrollY ?: 0
        sv.tag = "auto_sv"; setContentView(sv); sv.post { sv.scrollTo(0, y) }
    }
}
