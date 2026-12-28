package io.github.michealsizemore1.beyondstride.run

import android.content.Context
import io.github.michealsizemore1.beyondstride.Food
import io.github.michealsizemore1.beyondstride.Readiness
import io.github.michealsizemore1.beyondstride.ReadinessSync
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.util.Locale

/**
 * 🧠 Coach AI: you pick what it looks at (specific runs, the plan, mileage history, recovery, Body Battery, food,
 * weight, weather) and ask anything — compare runs, find why one felt harder, check progress toward the race.
 * Unlike Fuel AI (one day's food vs one run) it's a conversation over whatever you choose.
 */
object CoachAi {
    private val S = ActivityStore
    data class Scope(val key: String, val label: String, val hint: String)
    val SCOPES = listOf(
        Scope("all", "🗂️ All runs & metrics", "every run with every tracked metric: pace, HR, power, cadence, elevation, weather, decoupling, execution score, zones, splits, stress"),
        Scope("runs", "🏃 Runs I pick", "full details of the runs you select"),
        Scope("plan", "📅 Training plan", "this week, next week and race day"),
        Scope("history", "📈 Mileage history", "weekly miles, runs and long run for 16 weeks, plus recent runs"),
        Scope("recovery", "😴 Sleep & HRV", "sleep, stages (deep / REM / light / awake), sleep score, sleeping HR, morning HRV / resting HR and readiness, 21 days"),
        Scope("battery", "🔋 Body Battery", "today's level, what drained it and the last 7 mornings"),
        Scope("food", "🍽️ Nutrition", "calories, macros, fluids, food quality and low nutrients, 10 days"),
        Scope("weight", "⚖️ Weight", "wake-up and post-run weights, 30 days"),
        Scope("weather", "🌤️ Weather", "now and the next hours (for heat / pacing questions)"),
    )
    val QUICK = listOf(
        "Compare the runs I picked — what's better, what's worse and why?",
        "Am I getting fitter? Look at pace vs heart rate over time.",
        "Why did my last run feel harder than usual?",
        "Am I on track for my race? What should I focus on?",
        "How did my sleep and food affect my runs this week?",
        "Am I doing too much? Check for signs of overtraining.",
    )

    fun p(ctx: Context) = ctx.getSharedPreferences("coach", 0)
    fun scopes(ctx: Context): MutableSet<String> {
        val pr = p(ctx)
        // "All runs & metrics" is on for everyone (added Nov 2026) — switch it off with its button if you want a shorter answer.
        if (!pr.getBoolean("allOn", false)) { val s = (pr.getStringSet("scopes", setOf("runs", "plan", "recovery"))!! + "all"); pr.edit().putStringSet("scopes", s).putBoolean("allOn", true).apply() }
        return pr.getStringSet("scopes", setOf("all", "runs", "plan", "recovery"))!!.toMutableSet()
    }
    fun setScopes(ctx: Context, s: Set<String>) = p(ctx).edit().putStringSet("scopes", s).apply()
    fun runIds(ctx: Context): MutableList<String> = (p(ctx).getString("runs", "") ?: "").split(",").filter { it.isNotBlank() }.toMutableList()
    fun setRunIds(ctx: Context, ids: List<String>) = p(ctx).edit().putString("runs", ids.joinToString(",")).apply()
    /** 🌱 Life mode (Dec 13 2026, owner: from the Life tab, no running stuff): its own conversation, its own data. */
    private fun chatKey(life: Boolean) = if (life) "lifechat" else "chat"
    fun chat(ctx: Context, life: Boolean = false): JSONArray = try { val all = JSONArray(p(ctx).getString(chatKey(life), "[]"))
        // Blank coach answers (thinking used up the reply, early Dec 2026) are dropped.
        JSONArray().also { out -> for (i in 0 until all.length()) all.optJSONObject(i)?.let { m -> if (!(m.optString("role") == "assistant" && m.optString("content").isBlank())) out.put(m) } }
    } catch (e: Exception) { JSONArray() }
    fun saveChat(ctx: Context, a: JSONArray, life: Boolean = false) {
        val keep = JSONArray(); val from = Math.max(0, a.length() - 40); for (i in from until a.length()) keep.put(a.get(i))
        p(ctx).edit().putString(chatKey(life), keep.toString()).apply()
    }

    val LIFE_QUICK = listOf(
        "What patterns do you see in my daily reviews over the last two weeks?",
        "Which habits am I keeping up, and which am I slipping on?",
        "What have I been learning in my Bible study lately?",
        "What's coming up on my calendar in the next two weeks?",
        "Help me pick three priorities for tomorrow.",
        "Summarize my week: wins, struggles and what to focus on.",
    )

    /** Life tab data for Life mode: 14 days of focus, notes, checks and Daily AI Reviews, weekly reviews, habits, Bible study,
     *  calendar (next 14 days) and books — all from BeyondStride's own copy (LifeStore). Nothing about runs or food. */
    fun lifeContext(ctx: Context): String {
        val sb = StringBuilder(); val today = LocalDate.now()
        fun fmt(d: LocalDate) = d.format(java.time.format.DateTimeFormatter.ofPattern("EEE MMM d", Locale.US))
        sb.append("Today is ${fmt(today)}.\n")
        sb.append("\n## Last 14 days (Today's Focus, notes, checks, Daily AI Review)\n")
        for (i in 0 until 14) { val d = today.minusDays(i.toLong()); val ds = d.toString(); val lines = ArrayList<String>()
            try { LifeDaily.focus(ctx, ds).optJSONArray("items")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) }.filter { it.optString("text").isNotBlank() }
                .takeIf { it.isNotEmpty() }?.let { l -> lines += "Focus: " + l.joinToString("; ") { o -> o.optString("text") + when (o.optString("state")) { "green" -> " (done)"; "red" -> " (not done)"; "purple" -> " (partly)"; else -> "" } } } } } catch (e: Exception) { }
            try { LifeDaily.day(ctx, ds)?.optString("jNotes")?.takeIf { it.isNotBlank() }?.let { lines += "Notes: " + it.take(800) } } catch (e: Exception) { }
            try { LifeDaily.checks(ctx, ds)?.let { a -> val l = (0 until a.length()).map { a.getJSONObject(it) }
                val done = l.filter { it.optString("state") == "green" }.map { it.optString("label") }; val missed = l.filter { it.optString("state") == "red" }.map { it.optString("label") }
                if (done.isNotEmpty() || missed.isNotEmpty()) lines += "Checks done: " + done.joinToString(", ").ifEmpty { "none" } + (if (missed.isNotEmpty()) " · not done: " + missed.joinToString(", ") else "") } } catch (e: Exception) { }
            try { LifeReviewData.day(ctx, ds).optJSONArray("fields")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) }.filter { it.optString("value").isNotBlank() }
                .forEach { f -> lines += f.optString("label") + ": " + f.optString("value").replace("\n", " ").take(600) } } } catch (e: Exception) { }
            if (lines.isNotEmpty()) sb.append("### ${fmt(d)}\n" + lines.joinToString("\n") + "\n")
        }
        for (off in 0 downTo -2) try { val w = LifeReviewData.weekly(ctx, off); val f = w.optJSONArray("fields") ?: continue
            val l = (0 until f.length()).map { f.getJSONObject(it) }.filter { it.optString("value").isNotBlank() }
            if (l.isNotEmpty()) sb.append("\n## Weekly Review, week of ${w.optString("week")}\n" + l.joinToString("\n") { it.optString("label") + ": " + it.optString("value").replace("\n", " ").take(600) } + "\n") } catch (e: Exception) { }
        try { LifeHabitsData.page(ctx, 0)?.let { h -> val a = h.optJSONArray("habits") ?: JSONArray()
            sb.append("\n## Habits (today ${h.optInt("done")}/${h.optInt("due")} due done, momentum ${h.optInt("momentum")}%, perfect days in 30: ${h.optInt("perfect")})\n")
            for (i in 0 until a.length()) { val o = a.getJSONObject(i)
                sb.append("- ${o.optString("name")}: streak ${o.optInt("streak")}, best ${o.optInt("best")}, ${o.optInt("rate")}% kept; last 30 days ${o.optString("month")} (d done, p partly, s skipped, m missed, n not due)\n") } } } catch (e: Exception) { }
        try { val b = LifeBibleData.info(ctx)
            sb.append("\n## Bible study\nToday: ${b.optString("label")} — ${b.optString("passages")} (${b.optString("status")})" + b.optString("memory").takeIf { it.isNotBlank() }?.let { "; memory verse: $it" }.orEmpty() + "\n")
            // Saved studies, read the way the Command Center's bibleStudyDayText does (audit Dec 20 2026: the old field names
            // didn't exist, so only the reading label got through).
            LifeBibleData.dates(ctx).takeLast(10).reversed().forEach { d -> LifeStore.get(ctx, "bstudy_$d")?.let { raw -> try { val o = JSONObject(raw)
                val st = o.optJSONObject("study") ?: JSONObject(); val an = o.optJSONObject("answers") ?: JSONObject(); val t = ArrayList<String>()
                (st.optString("focus_label").ifBlank { o.optString("label") }).takeIf { it.isNotBlank() }?.let { t += "focus: $it" }
                st.optString("theme").takeIf { it.isNotBlank() }?.let { t += "theme: $it" }
                st.opt("key_verse")?.let { k -> (if (k is JSONObject) k.optString("ref").ifBlank { k.optString("text") } else k.toString()).takeIf { it.isNotBlank() && it != "null" }?.let { t += "key verse: $it" } }
                listOf("s" to "scripture noted", "o" to "observation", "a" to "application", "p" to "prayer").forEach { (k, l) ->
                    val v = an.opt(k)?.let { x -> if (x is JSONArray) (0 until x.length()).map { x.optString(it) }.filter { it.isNotBlank() }.joinToString(" / ") else x.toString() }
                    v?.takeIf { it.isNotBlank() && it != "null" }?.let { t += "$l: " + it.replace("\n", " ").take(400) } }
                if (t.isNotEmpty()) sb.append("- $d: " + t.joinToString(" · ") + "\n") } catch (e: Exception) { } } } } catch (e: Exception) { }
        try { val all = LifeCalendarData.mine(ctx) + LifeCalendarData.moneyEvents(ctx); val ev = ArrayList<String>()
            for (i in 0 until 14) { val d = today.plusDays(i.toLong()); val a = LifeCalendarData.events(ctx, d.toString(), all)
                for (k in 0 until a.length()) a.optJSONObject(k)?.let { e -> ev += "- ${fmt(d)}: " + listOf(e.optString("timeLabel"), e.optString("title"), e.optString("note")).filter { it.isNotBlank() }.joinToString(" · ") } }
            if (ev.isNotEmpty()) sb.append("\n## Calendar, next 14 days\n" + ev.joinToString("\n") + "\n") } catch (e: Exception) { }
        // One short line per book (audit Dec 20 2026: raw JSON cut at 2,500 characters covered only a book or two).
        try { LifeLibraryData.page(ctx, "recent").let { p -> val b = p.optJSONArray("books") ?: JSONArray()
            sb.append("\n## Library (${p.optInt("count")} books, ${p.optInt("year")} finished this year)" + p.optString("text").takeIf { it.isNotBlank() }?.let { "; listening now: $it" }.orEmpty() + "\n")
            for (i in 0 until minOf(b.length(), 60)) { val o = b.getJSONObject(i)
                sb.append("- ${o.optString("title")}" + o.optString("author").takeIf { it.isNotBlank() }?.let { " — $it" }.orEmpty() +
                    (if (o.optString("date").isNotBlank()) " (finished ${o.optString("date")})" else " (reading / not finished)") +
                    o.optDouble("rating", 0.0).takeIf { it > 0 }?.let { " ★${it.toInt()}" }.orEmpty() + "\n") } } } catch (e: Exception) { }
        return sb.toString().take(45_000)
    }
    fun lifeSystem(ctx: Context, question: String) = """You are Ask AI inside BeyondStride, answering about the owner's Life tab: his daily focus and notes, daily checks, Daily AI Reviews and Weekly Reviews, habits, Bible study, calendar and books. He is also a distance runner, but here he wants help with his life and faith, not training.
Answer from the data below; quote dates. Be warm, specific and practical. Don't give running or nutrition advice unless he asks. If something isn't in the data, say so instead of guessing.
Keep it readable on a phone: short sections with bold headings, bullets, no tables, no long preambles.

HIS LIFE TAB:
${lifeContext(ctx)}"""

    fun id(a: JSONObject) = S.str(a, "id").ifEmpty { S.str(a, "date") + "|" + S.num(a, "distance") }
    fun isRun(a: JSONObject) = Regex("run|jog|tempo|interval|race|long|recovery|easy|fartlek|stride", RegexOption.IGNORE_CASE)
        .containsMatchIn(S.str(a, "type") + " " + S.str(a, "title")) && S.num(a, "distance") > 0 && !Regex("walk|bike|cycl|swim", RegexOption.IGNORE_CASE).containsMatchIn(S.str(a, "type"))
    fun runs(ctx: Context) = S.list(ctx).filter { isRun(it) }.sortedByDescending { S.str(it, "date") }
    fun runLabel(a: JSONObject): String {
        val d = S.str(a, "date").take(10)
        val day = try { LocalDate.parse(d).format(java.time.format.DateTimeFormatter.ofPattern("EEE MMM d", Locale.US)) } catch (e: Exception) { d }
        return listOfNotNull(day, S.str(a, "title").ifEmpty { S.str(a, "type") }.take(30), String.format(Locale.US, "%.2f mi", S.num(a, "distance")),
            S.str(a, "pace").ifEmpty { null }?.let { "$it/mi" }).joinToString(" · ")
    }

    /** One run with everything recorded (long lists like GPS points left out, splits kept). */
    private fun runJson(a: JSONObject): JSONObject {
        val o = JSONObject()
        a.keys().forEach { k ->
            val v = a.opt(k)
            when {
                k.lowercase() in setOf("points", "track", "gps", "route", "polyline", "samples", "hrseries", "series", "stream", "streams", "map", "photo", "photos") -> {}
                v is JSONArray -> { val t = v.toString(); if (k.lowercase().contains("split") || k.lowercase().contains("lap")) o.put(k, if (t.length > 4000) JSONArray(t.take(3990).substringBeforeLast("},") + "}]") else v) else if (t.length < 600) o.put(k, v) }
                v is JSONObject -> { val t = v.toString(); if (t.length < 1500) o.put(k, v) }
                else -> { val t = v.toString(); if (t.isNotBlank() && t != "null") o.put(k, if (t.length > 1200) t.take(1200) else v) }
            }
        }
        return o
    }

    private fun f1(d: Double) = String.format(Locale.US, "%.1f", d)
    private fun clockS(sec: Int) = if (sec >= 3600) String.format(Locale.US, "%d:%02d:%02d", sec / 3600, sec / 60 % 60, sec % 60) else String.format(Locale.US, "%d:%02d", sec / 60, sec % 60)

    /**
     * Everything the watch recorded for a run (if BeyondStride recorded it): decoupling, execution score, max HR / power,
     * cadence, stride, normalized power, stress, HR zone minutes, weather and (optionally) mile splits.
     */
    private val windNow = java.util.concurrent.atomic.AtomicInteger(0)
    fun watchMetrics(ctx: Context, a: JSONObject, splits: Boolean = false): String? {
        val start = S.idOf(a).toLongOrNull() ?: return null
        var run = PhoneRuns.file(ctx, start).takeIf { it.exists() }?.let { PhoneRuns.read(it) } ?: return null
        // 🌬️ A recent GPS run without its wind along the route yet: work it out now (background thread; a few per question).
        val gps = (run.optJSONArray("track")?.length() ?: 0) > 10
        // 🌨️ …and rain/snow during and before the run (any run with weather).
        if (RunWeather.needsExtras(run)
            && System.currentTimeMillis() - start < 21 * 86_400_000L && windNow.incrementAndGet() <= 6)
            try { RunWeather.addWind(ctx, start); PhoneRuns.read(ctx, start)?.let { run = it } } catch (e: Exception) { }
        val out = ArrayList<String>()
        out += if (gps) "GPS route recorded (${run.optJSONArray("track")?.length()} points)" else "no GPS route (Stryd/indoor only: running direction unknown)"
        io.github.michealsizemore1.beyondstride.Decoupling.of(run)?.let { d -> d.main?.let { m -> out += "decoupling ${f1(m)}% (${if (io.github.michealsizemore1.beyondstride.Decoupling.isQuality(run)) "quality run: reference only, don't grade it" else "easy run: goal 5% or under"})" + (d.pwHr?.let { " (power:HR ${f1(it)}%" } ?: " (") + (d.paHr?.let { " pace:HR ${f1(it)}%" } ?: "") + ", HR ${d.hr1}→${d.hr2}, ${d.minutes} min" + (if (!d.steady) ", uneven effort" else "") + ")" } }
        ExecScores.forRun(ctx, start)?.let { out += "execution score ${it.score}/100 (${it.label})" }
        run.optInt("maxHr").takeIf { it > 0 }?.let { out += "max HR $it" }
        run.optInt("maxPower").takeIf { it > 0 }?.let { out += "max power $it W" }
        run.optInt("np").takeIf { it > 0 }?.let { out += "normalized power $it W" }
        run.optDouble("avgCadence", 0.0).takeIf { it > 0 }?.let { out += "cadence ${Math.round(it)} spm" }
        run.optDouble("avgStride", 0.0).takeIf { it > 0 }?.let { out += "stride ${String.format(Locale.US, "%.2f", it)} m" }
        run.optDouble("stress", 0.0).takeIf { it > 0 }?.let { out += "stress ${Math.round(it)}" }
        run.optDouble("intensity", 0.0).takeIf { it > 0 }?.let { out += "intensity ${String.format(Locale.US, "%.2f", it)}" }
        run.optDouble("elevGain", 0.0).takeIf { it > 0 }?.let { out += "climb ${Math.round(it * 3.28084)} ft" }
        run.optJSONArray("hrZoneSeconds")?.let { z -> if (z.length() >= 5) out += "HR zones min " + (0 until 5).joinToString("/") { "Z${it + 1} ${Math.round(z.optDouble(it) / 60)}" } }
        run.optJSONArray("zoneSeconds")?.let { z -> if (z.length() >= 5) out += "power zones min " + (0 until z.length()).joinToString("/") { "Z${it + 1} ${Math.round(z.optDouble(it) / 60)}" } }
        run.optJSONObject("weather")?.let { w -> listOfNotNull(w.optLong("tempF", -999).takeIf { it > -999 }?.let { "${it}°F" }, w.optLong("humidity", -1).takeIf { it >= 0 }?.let { "$it% humidity" },
            w.optDouble("windMph", -1.0).takeIf { it >= 0 }?.let { "wind ${Math.round(it)} mph" }, w.optLong("aqi", -1).takeIf { it >= 0 }?.let { "AQI $it" }).takeIf { it.isNotEmpty() }?.let { out += "weather " + it.joinToString(", ") } }
        run.optJSONObject("weather")?.let { w -> RunWeather.windLine(w)?.let { out += it }; RunWeather.skyLine(w)?.let { out += it } }   // 🌨️ rain/snow (Dec 13 2026)   // 🌬️ headwind/tailwind per mile (Dec 13 2026)
        if (splits) run.optJSONArray("laps")?.let { l -> if (l.length() in 1..60) out += "laps " + (0 until l.length()).mapNotNull { l.optJSONObject(it) }.joinToString("; ") { x ->
            listOfNotNull(x.optDouble("m", 0.0).takeIf { it > 0 }?.let { "${f1(it / 1609.344)} mi" }, x.optInt("sec").takeIf { it > 0 }?.let { clockS(it) },
                x.optInt("hr").takeIf { it > 0 }?.let { "HR $it" }, x.optInt("pw").takeIf { it > 0 }?.let { "$it W" }, x.optInt("cad").takeIf { it > 0 }?.let { "$it spm" }).joinToString(" ") } }
        return out.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    /** Every run, oldest first, one line each with every metric on file (+ what the watch recorded). */
    private fun allRuns(ctx: Context): String {
        val all = runs(ctx).sortedBy { S.str(it, "date") }
        if (all.isEmpty()) return ""
        val sb = StringBuilder("\n## All runs (${all.size}) — date · title · type · miles · time · pace · avg HR · power · cadence · climb ft · calories · temp/humidity · RSS · execution · notes\n")
        val skip = setOf("id", "date", "title", "type", "distance", "duration", "pace", "heartRate", "power", "cadence", "elevGain", "calories", "temp", "temperature", "humidity", "rss", "execScore", "notes", "source",
            "points", "track", "gps", "route", "polyline", "samples", "hrseries", "series", "stream", "streams", "map", "photo", "photos", "routeUrl")
        val detailFrom = all.size - 150   // audit Dec 20 2026: the prompt grew with every run and wind line
        all.forEachIndexed { idx, a ->
            fun n(k: String) = S.num(a, k).takeIf { it > 0 }
            val line = listOf(S.str(a, "date").take(10), S.str(a, "title").take(40), S.str(a, "type"), String.format(Locale.US, "%.2f", S.num(a, "distance")), S.str(a, "duration"), S.str(a, "pace"),
                n("heartRate")?.let { Math.round(it).toString() } ?: "", n("power")?.let { Math.round(it).toString() } ?: "", n("cadence")?.let { Math.round(it).toString() } ?: "",
                n("elevGain")?.let { Math.round(it).toString() } ?: "", n("calories")?.let { Math.round(it).toString() } ?: "",
                listOfNotNull(S.str(a, "temp").ifEmpty { S.str(a, "temperature") }.ifEmpty { null }?.let { "$it°" }, n("humidity")?.let { "${Math.round(it)}%" }).joinToString(" "),
                n("rss")?.let { Math.round(it).toString() } ?: "", n("execScore")?.let { Math.round(it).toString() } ?: "", S.str(a, "notes").replace("\n", " ").take(160)).joinToString(" · ")
            sb.append(line)
            // Any other fields on the activity (e.g. Garmin / Stryd imports: training effect, max HR, form power, LSS…).
            val extra = a.keys().asSequence().filter { it !in skip && it.lowercase() !in skip }.mapNotNull { k -> val v = a.opt(k)
                if (v == null || v is JSONArray || v is JSONObject) null else v.toString().takeIf { it.isNotBlank() && it != "0" && it != "0.0" && it != "false" && it != "null" && it.length <= 60 }?.let { "$k=$it" } }.toList()
            if (extra.isNotEmpty()) sb.append(" · ").append(extra.joinToString(", "))
            if (idx >= detailFrom) watchMetrics(ctx, a)?.let { sb.append(" · ").append(it) }   // recorded detail for the newest 150 only
            sb.append("\n")
        }
        return sb.toString()
    }

    /** What a question needs, so it always gets the right data even if a button is off. */
    fun autoScopes(q: String): Set<String> {
        val t = q.lowercase(); val out = HashSet<String>()
        fun has(vararg w: String) = w.any { t.contains(it) }
        if (has("overtrain", "too much", "fatigue", "tired", "recover", "fitter", "fitness", "improv", "progress", "trend", "on track", "race", "ready", "injur", "load", "mileage", "week"))
            out += listOf("history", "recovery", "battery", "plan")
        if (has("sleep", "hrv", "resting", "readiness", "deep", "rem", "awake", "bedtime")) out += "recovery"
        if (has("food", "eat", "fuel", "nutrition", "calorie", "carb", "protein", "hydrat", "drink", "fluid")) out += "food"
        if (has("weight", "pounds", " lb")) out += "weight"
        if (has("weather", "heat", "hot", "humid", "cold", "dew")) out += "weather"
        if (has("battery", "energy")) out += "battery"
        if (has("plan", "workout", "tomorrow", "schedule")) out += "plan"
        if (has("compare", "pace", "heart rate", "harder", "last run", "splits", "cadence", "power", "watts")) out += listOf("runs", "history")
        if (has("decoupl", "drift", "efficien", "best", "worst", "fastest", "slowest", "all my runs", "every run", "execution", "zone", "trend", "pr ", "personal best", "longest")) out += "all"
        return out
    }

    /** The data you chose (plus what the question needs), as text for the AI. */
    fun context(ctx: Context, question: String = ""): String {
        val sc = (scopes(ctx) + autoScopes(question)).toMutableSet()
        if (sc.isEmpty() || sc == setOf("runs")) sc += listOf("history", "recovery")
        val sb = StringBuilder(); val today = LocalDate.now()
        sb.append("Data included: " + SCOPES.filter { it.key in sc }.joinToString(", ") { it.label.drop(2).trim() } + ".\n")
        sb.append("Today is ${today.format(java.time.format.DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy", Locale.US))}.\n")
        val st = ActivityStore.settings(ctx)
        sb.append("Runner: 53-year-old male distance runner (Boise / Meridian, Idaho, ~2,600 ft). Runs with a Galaxy Watch Ultra 2 and a Polar H10 chest strap; power in watts from the watch.")
        listOf("maxHr" to "max HR", "restHr" to "resting HR", "lthr" to "lactate threshold HR", "ftp" to "threshold power").forEach { (k, l) -> st.optDouble(k, 0.0).takeIf { it > 0 }?.let { sb.append(" $l ${Math.round(it)}.") } }
        sb.append("\n")
        // Audit Dec 28 2026: the All-runs list (oldest first) is inserted here at the end with whatever room is left,
        // dropping its OLDEST lines, so the 150k cap never cuts the newest runs, plan, sleep or food.
        val allAt = sb.length
        val allText = if ("all" in sc) (try { allRuns(ctx) } catch (e: Exception) { "" }) else ""
        if ("runs" in sc) {
            val all = runs(ctx); val ids = runIds(ctx)
            val chosen = (if (ids.isEmpty()) all.take(2) else all.filter { id(it) in ids }).ifEmpty { all.take(2) }
            sb.append("\n## Selected runs (${chosen.size})\n")
            chosen.sortedBy { S.str(it, "date") }.forEach { a -> sb.append(runJson(a).toString()).append("\n"); watchMetrics(ctx, a, splits = true)?.let { sb.append("  recorded: $it\n") } }
        }
        if ("plan" in sc) try {
            val plan = PlanStore.data(ctx).optJSONObject("current"); val days = plan?.optJSONObject("days")
            if (days != null) {
                sb.append("\n## Training plan\n")
                (plan!!.optString("raceDate").takeIf { it.length == 10 } ?: PlanEngine.raceDate(plan.optString("text")))?.let { sb.append("Race day: $it (${java.time.temporal.ChronoUnit.DAYS.between(today, LocalDate.parse(it))} days away)\n") }
                PlanEngine.weekDay(plan, today.toString())?.let { (w, d) -> sb.append("Today is plan week $w, day $d\n") }
                for (i in -7L..13L) { val d = today.plusDays(i).toString(); days.optString(d).takeIf { it.isNotBlank() }?.let { sb.append("$d: ${it.take(400).replace("\n", " / ")}\n") } }
                Insights.adherence(ctx, today.toString())?.let { sb.append("Planned vs done today: ${it.status}\n") }
            }
        } catch (e: Exception) { }
        if ("history" in sc) try {
            sb.append("\n## Weekly mileage (Sun–Sat, newest last)\n")
            val all = runs(ctx); var mon = ActivityStore.weekStart(today).minusWeeks(15)
            repeat(16) {
                val end = mon.plusDays(6); val w = all.filter { S.str(it, "date").take(10) in mon.toString()..end.toString() }
                val mi = w.sumOf { S.num(it, "distance") }; val long = w.maxOfOrNull { S.num(it, "distance") } ?: 0.0
                val hr = w.filter { S.num(it, "heartRate") > 0 }.let { l -> if (l.isEmpty()) "" else " · avg HR ${Math.round(l.sumOf { S.num(it, "heartRate") * S.num(it, "distance") } / l.sumOf { S.num(it, "distance") })}" }
                sb.append("week of $mon: ${String.format(Locale.US, "%.1f", mi)} mi · ${w.size} runs · long ${String.format(Locale.US, "%.1f", long)} mi$hr\n")
                mon = mon.plusWeeks(1)
            }
            sb.append("\nRecent runs (date · title · miles · time · pace · avg HR · watts · temp):\n")
            all.take(30).sortedBy { S.str(it, "date") }.forEach { a ->
                sb.append(listOf(S.str(a, "date").take(10), S.str(a, "title").take(40), String.format(Locale.US, "%.2f", S.num(a, "distance")), S.str(a, "duration"), S.str(a, "pace"),
                    S.num(a, "heartRate").takeIf { it > 0 }?.let { Math.round(it).toString() } ?: "", S.num(a, "power").takeIf { it > 0 }?.let { Math.round(it).toString() } ?: "",
                    S.str(a, "temp").ifEmpty { S.str(a, "temperature") }).joinToString(" · ")).append("\n")
            }
        } catch (e: Exception) { }
        if ("recovery" in sc) try {
            val C = io.github.michealsizemore1.beyondstride.Coaching
            val runs = PhoneRuns.list(ctx).take(60).mapNotNull { PhoneRuns.read(it) }
            val hv = C.hrvStatus(ReadinessSync.checks(ctx), today.toString())
            val (zn, zb) = io.github.michealsizemore1.beyondstride.Insights.z2Trend(runs, RunSettings.hrMax(ctx), RunSettings.hrRest(ctx))
            val ts = C.trainingStatus(io.github.michealsizemore1.beyondstride.Insights.load(runs).ratio, hv, zn, zb, null)
            sb.append("\n## Training status (BeyondStride)\nTraining status: ${ts.name} — ${ts.why}\n")
            hv?.let { sb.append(String.format(java.util.Locale.US, "HRV status: %s, 7-day avg %.0f ms", it.status, it.avg7) + (if (it.lo > 0) String.format(java.util.Locale.US, ", normal range %.0f–%.0f ms", it.lo, it.hi) else "") + "\n") }
            sb.append("Recovery: " + C.recoveryText(C.recovery(runs.take(20), null)) + "\n")
        } catch (e: Exception) { }
        if ("recovery" in sc) try {
            sb.append("\n## Sleep & morning checks (21 days)\n")
            val from = today.minusDays(21).toString()
            val nights = ReadinessSync.nights(ctx).filter { it.day >= from }.associateBy { it.day }
            val checks = ReadinessSync.checks(ctx).filter { it.day >= from }.associateBy { it.day }
            (nights.keys + checks.keys).toSortedSet().forEach { d ->
                val n = nights[d]; val c = checks[d]
                val st = SleepStages.get(ctx, d)
                sb.append("$d: " + listOfNotNull(n?.takeIf { it.minutes > 0 }?.let { "sleep ${Readiness.hmm(it.minutes)}" }, st?.let { "sleep score ${it.score}/100 · " + SleepStages.line(it) }, n?.takeIf { it.sleepHr > 0 }?.let { "sleeping HR ${it.sleepHr}" },
                    c?.let { "HRV ${Math.round(it.rmssd)} ms" }, c?.takeIf { it.hr > 0 }?.let { "resting HR ${it.hr}" },
                    c?.takeIf { it.legs >= 0 }?.let { "legs ${it.legs}/5" }, c?.takeIf { it.sleepFeel >= 0 }?.let { "sleep feel ${it.sleepFeel}/5" }).joinToString(" · ") + "\n")
            }
            Insights.readiness(ctx)?.let { sb.append("Readiness today: ${it.score} (${it.label}) — ${it.advice}\n") }
        } catch (e: Exception) { }
        if ("battery" in sc) try {
            val b = BodyBattery.today(ctx)
            sb.append("\n## Body Battery (estimate, 0–100)\nNow ${b.now} (${b.label}); woke at ${b.wake}; ${b.notes.joinToString("; ")}\n")
            sb.append("Last 7 mornings: " + BodyBattery.history(ctx).joinToString(", ") { "${it.first.drop(5)} ${it.second}" } + "\n")
        } catch (e: Exception) { }
        if ("food" in sc) {
            sb.append("\n## Nutrition (10 days)\n")
            for (i in 9L downTo 0L) {
                val d = today.minusDays(i).toString(); val n = NutriDay.day(ctx, d) ?: continue
                if (n.count == 0) continue
                sb.append("$d: ${n.cal} kcal" + (if (n.target > 0) " of ${n.target}" else "") + " · P ${Math.round(n.prot)} g · C ${Math.round(n.carbs)} g · F ${Math.round(n.fat)} g · fluids ${n.waterOz} oz" +
                    (Food.dayQuality(n)?.let { " · food quality ${String.format(Locale.US, "%.1f", it.score)}" } ?: "") +
                    n.micros.filter { it.status == "Low" }.takeIf { it.isNotEmpty() }?.let { l -> " · low: " + l.joinToString(", ") { "${it.name} ${Math.round(it.pct)}%" } }.orEmpty() + "\n")
            }
        }
        if ("weight" in sc) {
            sb.append("\n## Weight (30 days, lb)\n")
            for (i in 29L downTo 0L) { val d = today.minusDays(i).toString(); val n = NutriDay.day(ctx, d) ?: continue
                if (n.weight > 0 || n.postWeight > 0 || n.preWeight > 0) sb.append("$d: " + listOfNotNull(n.weight.takeIf { it > 0 }?.let { "wake-up $it" }, n.preWeight.takeIf { it > 0 }?.let { "pre-run $it" }, n.postWeight.takeIf { it > 0 }?.let { "post-run $it" }, n.pre2Weight.takeIf { it > 0 }?.let { "run 2 pre-run $it" }, n.post2Weight.takeIf { it > 0 }?.let { "run 2 post-run $it" }).joinToString(" · ") + "\n") }
        }
        if ("weather" in sc) TodayWeather.watchJson(ctx)?.let { w ->
            sb.append("\n## Weather now (${w.optString("place")})\n${w.optString("temp")}°F, feels ${w.optString("feels")}°, dew point ${w.optString("dew")}°, ${w.optString("cond")}, wind ${w.optString("wind")} mph, high ${w.optString("hi")}° low ${w.optString("lo")}°, rain ${w.optInt("rain")}%\n")
            w.optJSONArray("next")?.let { a -> sb.append("Next hours: " + (0 until a.length()).joinToString(", ") { val h = a.getJSONObject(it); "${h.optString("h")} ${h.optString("t")}°" } + "\n") }
        }
        if (allText.isNotEmpty()) sb.insert(allAt, fitAllRuns(allText, CONTEXT_MAX - sb.length))
        return sb.toString()
    }

    private const val CONTEXT_MAX = 148_000

    /** The All-runs section cut to [budget] characters by leaving out its oldest lines (the list is oldest first). */
    private fun fitAllRuns(text: String, budget: Int): String {
        if (text.length <= budget) return text
        val lines = text.split("\n")
        val head = lines.take(2)   // "" + the "## All runs" heading
        val body = lines.drop(2).filter { it.isNotEmpty() }
        val headLen = head.sumOf { it.length + 1 } + 60
        var used = 0; var keepFrom = body.size
        for (i in body.indices.reversed()) {
            val l = body[i].length + 1
            if (headLen + used + l > budget) break
            used += l; keepFrom = i
        }
        if (keepFrom >= body.size) return ""
        val sb = StringBuilder(head.joinToString("\n")).append("\n")
        if (keepFrom > 0) sb.append("[$keepFrom older runs left out to fit]\n")
        body.drop(keepFrom).forEach { sb.append(it).append("\n") }
        return sb.toString()
    }

    fun system(ctx: Context, question: String = "") = """You are Ask AI inside BeyondStride, the owner's personal assistant. For running, training, recovery and food questions you are his analyst: an experienced distance-running coach and exercise physiologist. For questions about his journal, Life tab, habits, Bible study, books or calendar, answer from the app matches at the end (quote dates) and don't turn them into running advice.
Analyze and compare the data below to answer the runner's questions. Be specific: quote the actual numbers (pace, heart rate, watts, cadence, splits, decoupling, temperature, sleep, HRV, calories) and the dates, and compare them side by side.
Explain the likely reasons behind differences (heat and dew point, elevation, fatigue from prior days, sleep / HRV, fueling and hydration, pacing, terrain) and say how confident you are.
Decoupling, execution score, zones, splits and other "recorded" metrics exist only for runs BeyondStride recorded on the watch; older imported runs (Garmin / Stryd / Strava) have the summary numbers on their line — work with what each run has and say which runs a comparison covers.
Finish with 2–4 clear, practical takeaways. Use only the data given — if something needed isn't there, say what's missing (the runner can add it with the data buttons) instead of guessing.
Keep it readable on a phone: short sections with bold headings, bullets, no tables, no long preambles.

DATA THE RUNNER CHOSE:
${context(ctx, question).let { if (it.length > 150_000) it.take(150_000) + "\n[…the rest was cut to fit]" else it }}${appMatches(ctx, question)}"""

    /** 🔍 What "Ask AI about everything" used to add (merged into Coach AI Dec 12 2026, audit item 14): the app's own
     *  matches for the question's words — activities, food, notes, workouts, earlier Coach AI answers. */
    private fun appMatches(ctx: Context, question: String): String = try {
        val hits = AppSearch.keywords(question).flatMap { AppSearch.search(ctx, it, 30) }.distinct().take(60)
        if (hits.isEmpty()) "" else "\n\n## App matches for the question's words (activities, food, notes, workouts, earlier Ask AI)\n" +
            hits.joinToString("\n") { "- ${it.date.ifEmpty { "—" }} · ${it.where}: ${it.text.take(300)}" }
    } catch (e: Exception) { "" }

    /**
     * ⛽ Fuel AI (folded in from the Nutrition screen): how the food on [nutrDate] likely affected the run on [runDate].
     * Same facts as before — the day's calories, macros, fluids and every meal, the run, and fuel taken during it.
     */
    fun fuelBlock(ctx: Context, nutrDate: String, runDate: String, extra: String): String {
        fun fmt(d: String) = LocalDate.parse(d).format(java.time.format.DateTimeFormatter.ofPattern("EEE MMM d", Locale.US))
        val n = NutriDay.day(ctx, nutrDate); val r = NutriDay.day(ctx, runDate)
        val sb = StringBuilder("FUEL ANALYSIS REQUEST — act as a sports nutritionist. Analyze how the nutrition on ${fmt(nutrDate)} likely affected the run on ${fmt(runDate)}. Be specific and practical (max about 350 words), then give what to eat differently next time.\n")
        if (extra.isNotBlank()) sb.append("Runner's notes: $extra\n")
        sb.append("\nNUTRITION (${fmt(nutrDate)}): " + (if (n != null && n.cal > 0) "${n.cal} kcal" + (if (n.target > 0) " of ${n.target} target" else "") else "No calories logged"))
        if (n != null && n.cal > 0) {
            sb.append(" | Protein ${Math.round(n.prot)} g | Carbs ${Math.round(n.carbs)} g | Fat ${Math.round(n.fat)} g | Fluids ${n.waterOz} oz")
            Food.dayQuality(n)?.let { sb.append(" | Food quality ${String.format(Locale.US, "%.1f", it.score)}/10") }
            sb.append("\n")
            n.foods.groupBy { it.meal }.takeIf { it.isNotEmpty() }?.let { g -> sb.append("Meals:\n")
                io.github.michealsizemore1.beyondstride.Nutrition.MEAL_ORDER.filter { g.containsKey(it) }.forEach { m ->
                    sb.append((io.github.michealsizemore1.beyondstride.Nutrition.MEAL_NAMES[m] ?: m) + ": " + g[m]!!.joinToString(", ") { "${it.name} (${it.kcal} cal)" } + "\n") } }
            n.micros.filter { it.status == "Low" }.takeIf { it.isNotEmpty() }?.let { l -> sb.append("Low nutrients: " + l.joinToString(", ") { "${it.name} ${Math.round(it.pct)}%" } + "\n") }
        }
        val runs = runs(ctx).filter { S.str(it, "date").take(10) == runDate }
        sb.append("\nRUN (${fmt(runDate)}): ")
        if (runs.isEmpty()) sb.append("No run recorded\n") else runs.forEach { sb.append(runJson(it).toString()).append("\n") }
        if (runDate != nutrDate && r != null) {
            if (r.waterOz > 0) sb.append("Fluids on run day: ${r.waterOz} oz\n")
            r.foods.filter { it.meal != "sports" }.takeIf { it.isNotEmpty() }?.let { f -> sb.append("Also eaten on run day: " + f.joinToString(", ") { "${it.name} (${it.kcal} cal)" } + "\n") }
        }
        (r ?: n)?.foods?.filter { it.meal == "sports" }?.takeIf { it.isNotEmpty() }?.let { sp -> sb.append("Sports/race nutrition (during run): " + sp.joinToString(", ") { "${it.name} (${it.kcal} cal)" } + "\n") }
        return sb.toString()
    }

    /** Sends the conversation plus the new question; returns the answer. [hidden] = extra facts sent with it but not shown. Call off the main thread. */
    /** 📌 Coach notes on a run (Dec 5 2026): a question you asked Coach AI and its answer, saved onto the activity you pick
     *  ("coachNotes" = JSON array string of {q, a, at}), shown in Activities under that run. Newest last. */
    fun coachNotes(a: JSONObject): List<JSONObject> = try { org.json.JSONArray(S.str(a, "coachNotes").ifEmpty { "[]" }).let { x -> (0 until x.length()).mapNotNull { x.optJSONObject(it) } } } catch (e: Exception) { emptyList() }
    fun addCoachNote(ctx: Context, run: JSONObject, q: String, ans: String) {
        val list = org.json.JSONArray(coachNotes(run).map { it }); list.put(JSONObject().put("q", q.take(2000)).put("a", ans.take(8000)).put("at", System.currentTimeMillis()))
        S.save(ctx, JSONObject().put("id", run.get("id")).put("coachNotes", list.toString()))
    }
    fun removeCoachNote(ctx: Context, run: JSONObject, at: Long) {
        val left = coachNotes(run).filter { it.optLong("at") != at }
        if (left.isEmpty()) S.save(ctx, JSONObject().put("id", run.get("id")), listOf("coachNotes"))
        else S.save(ctx, JSONObject().put("id", run.get("id")).put("coachNotes", org.json.JSONArray(left).toString()))
    }
    /** Saves a Fuel AI answer onto the run (the longest one that day) so it shows in Activities. Returns the run's title, or null if there was no run. */
    fun attachFuel(ctx: Context, runDate: String, nutrDate: String, text: String): String? {
        val run = runs(ctx).filter { S.str(it, "date").take(10) == runDate }.maxByOrNull { S.num(it, "distance") } ?: return null
        S.save(ctx, JSONObject().put("id", run.get("id")).put("fuelAi", text.take(6000)).put("fuelAiDay", nutrDate).put("fuelAiAt", System.currentTimeMillis()))
        return S.str(run, "title").ifEmpty { "your run" }
    }

    /** A photo you attached, as an image block for the AI (null if the file is gone). */
    private fun imageBlock(path: String): JSONObject? = try {
        val f = java.io.File(path); if (!f.exists()) null
        else JSONObject().put("type", "image").put("source", JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", android.util.Base64.encodeToString(f.readBytes(), android.util.Base64.NO_WRAP)))
    } catch (e: Exception) { null }
    private fun content(text: String, img: String?): Any = if (img.isNullOrBlank()) text else imageBlock(img)?.let { JSONArray().put(it).put(JSONObject().put("type", "text").put("text", text)) } ?: "$text\n[a photo was attached here earlier]"
    fun imageDir(ctx: Context) = java.io.File(ctx.filesDir, "coach").apply { mkdirs() }
    fun clearImages(ctx: Context) = try { imageDir(ctx).listFiles()?.forEach { it.delete() } } catch (e: Exception) { }

    fun ask(ctx: Context, question: String, hidden: String? = null, image: String? = null, life: Boolean = false): String {
        windNow.set(0)
        val chat = chat(ctx, life)
        val msgs = JSONArray(); val from = Math.max(0, chat.length() - 12)
        // Photos are re-sent for the last two questions (so follow-ups can still see them); older ones become a note.
        val userIdx = (from until chat.length()).filter { chat.getJSONObject(it).optString("role") == "user" }
        val keepImg = userIdx.takeLast(2).toSet()
        for (i in from until chat.length()) chat.getJSONObject(i).let {
            msgs.put(JSONObject().put("role", it.optString("role")).put("content", if (it.has("img")) content(it.optString("content"), if (i in keepImg) it.optString("img") else null).let { c -> if (c is String && i !in keepImg) it.optString("content") + "\n[a photo was attached here]" else c } else it.optString("content")))
        }
        val full = if (hidden.isNullOrBlank()) question else hidden + "\n\n" + question
        msgs.put(JSONObject().put("role", "user").put("content", content(full, image)))
        val words = question + " " + (0 until chat.length()).filter { chat.getJSONObject(it).optString("role") == "user" }.takeLast(2).joinToString(" ") { chat.getJSONObject(it).optString("show", chat.getJSONObject(it).optString("content")) }
        val answer = AiFood.askChat(ctx, if (life) lifeSystem(ctx, words) else system(ctx, words), msgs)
        chat.put(JSONObject().put("role", "user").put("content", full).put("show", question).apply { if (!image.isNullOrBlank()) put("img", image) }); chat.put(JSONObject().put("role", "assistant").put("content", answer))
        saveChat(ctx, chat, life)
        return answer
    }
}
