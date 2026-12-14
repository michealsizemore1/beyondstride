package io.github.michealsizemore1.beyondstride.run

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import io.github.michealsizemore1.beyondstride.RunMath
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One run: totals, charts, zones, splits, route, and sending. */
class RunDetailActivity : Activity() {

    private var start = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        start = intent.getLongExtra("start", 0)
    }

    override fun onResume() {
        super.onResume()
        val run = PhoneRuns.read(this, start) ?: run { finish(); return }
        render(run)
        // Opened from Activities → ✂️ Trim run: show the trim picker straight away (once).
        if (intent.getBooleanExtra("trim", false)) { intent.removeExtra("trim"); window.decorView.post { trimDialog(run) } }
    }

    private var extrasTried = false
    private var weatherTried = false
    private var liveRouteTried = false
    private fun aqiColor(v: Int) = when { v <= 50 -> 0xFF22C55E.toInt(); v <= 100 -> 0xFFEAB308.toInt(); v <= 150 -> 0xFFF97316.toInt(); v <= 200 -> 0xFFEF4444.toInt(); else -> 0xFFA855F7.toInt() }

    /** Heat acclimation, sleep, the day before's water and food, and fuel impact (from Activities) under the weather. */
    private fun before(card: LinearLayout, x: JSONObject) {
        val ctx = this
        fun line(t: String, c: Int = Color.WHITE) = card.addView(RunUi.text(ctx, t, c, 13f).apply { setPadding(0, RunUi.dp(ctx, 6), 0, 0) })
        if (x.has("ha")) line("🌡️ Heat acclimation ${x.optInt("ha")}%" + (if (x.has("hhPct")) String.format(Locale.US, " · heat cost +%.1f%% (%ds/mi)", x.optDouble("hhPct"), x.optInt("hhSec")) else ""))
        if (x.has("sleepMins") || x.has("sleepScore")) line("😴 Sleep " + listOfNotNull(x.takeIf { it.has("sleepMins") }?.optInt("sleepMins")?.let { m -> if (m < 60) "${m}m" else "${m / 60}h ${m % 60}m" },
            x.takeIf { it.has("sleepScore") }?.let { "score ${it.optInt("sleepScore")}" }).joinToString(" · "))
        val food = listOfNotNull(x.takeIf { it.has("prevWaterOz") }?.let { "💧 ${it.optInt("prevWaterOz")} oz" },
            x.takeIf { it.has("prevCal") }?.let { "🍽️ ${it.optInt("prevCal")} cal" + (if (it.has("prevP")) " · P ${it.optInt("prevP")}% · C ${it.optInt("prevC")}% · F ${it.optInt("prevF")}%" else "") })
        if (food.isNotEmpty()) line("Day before: " + food.joinToString(" · "))
        if (x.has("fuel")) { val f = x.optDouble("fuel")
            line(String.format(Locale.US, "🏅 Fuel impact %.1f/10", f) + x.optString("fuelLabel").let { if (it.isNotEmpty()) " · $it" else "" },
                if (f >= 7) 0xFF16A34A.toInt() else if (f >= 5) 0xFF65A30D.toInt() else if (f >= 3) 0xFFF97316.toInt() else 0xFFDC2626.toInt()) }
    }

    /** Your own notes (the automatic summary stays saved for Ask AI, just not shown), saved Ask AI answers and Fuel AI. */
    private fun notesSection(col: LinearLayout, a: JSONObject) {
        val ctx = this
        fun dp(v: Int) = RunUi.dp(ctx, v)
        val own = RunCards.ownNotes(ActivityStore.str(a, "notes"))
        val coach = CoachAi.coachNotes(a)
        val fuel = ActivityStore.str(a, "fuelAi")
        val injury = ActivityStore.str(a, "injuryReport")
        if (own.isEmpty() && coach.isEmpty() && fuel.isEmpty() && injury.isEmpty()) return
        col.addView(RunUi.section(this, "NOTES"))
        fun box(title: String, body: String, full: String, color: Int) = col.addView(RunUi.card(this).apply {
            addView(RunUi.text(ctx, title, color, 13f, true))
            addView(RunUi.text(ctx, body, Color.WHITE, 13f).apply { setPadding(0, dp(4), 0, 0); maxLines = 6; ellipsize = android.text.TextUtils.TruncateAt.END })
            setOnClickListener { AlertDialog.Builder(ctx).setTitle(title.removeSuffix("  ▸")).setMessage(full).setPositiveButton("OK", null).show() }
        })
        if (own.isNotEmpty()) box("📝 Your notes  ▸", own, own, 0xFF94A3B8.toInt())
        if (injury.isNotEmpty()) box("Injury report  ▸", injury, injury, 0xFFF87171.toInt())
        val strip = { t: String -> t.replace(Regex("\\*\\*|^#+\\s*", RegexOption.MULTILINE), "") }
        coach.forEach { n -> val ans = strip(n.optString("a")); box("💬 Ask AI: " + n.optString("q").take(80) + "  ▸", ans, "Q: " + n.optString("q") + "\n\n" + ans, 0xFF7DD3FC.toInt()) }
        if (fuel.isNotEmpty()) strip(fuel).let { box("⛽ Fuel AI  ▸", it, it, 0xFFC39BD3.toInt()) }
    }

    private fun render(run: JSONObject) {
        val ctx = this
        fun dp(v: Int) = RunUi.dp(ctx, v)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(40), dp(16), dp(40))
        }
        val sec = run.optInt("movingSeconds")
        val meters = run.optDouble("distance")

        col.addView(RunUi.text(this, PhoneRuns.title(run), Color.WHITE, 26f, true))
        col.addView(RunUi.text(this, SimpleDateFormat("EEEE, MMM d, yyyy · h:mm a", Locale.getDefault()).format(Date(run.optLong("start"))) +
            " · " + (if (run.optString("source") == "gps") "GPS" else "Stryd") +
            (if (run.has("hrSource")) " · HR " + (if (run.optString("hrSource") == "strap") "chest strap" else "wrist") else "") +
            (if (run.optBoolean("recovered")) " · recovered" else ""), RunUi.MUTED, 13f))

        col.addView(RunUi.card(this).apply {
            addView(RunUi.statGrid(ctx, listOfNotNull(
                Triple(RunMath.miles(meters), "miles", RunUi.ACCENT),
                Triple(RunMath.clock(sec), "moving time", Color.WHITE),
                Triple(RunMath.paceFor(sec, meters), "avg pace /mi", Color.WHITE),
                run.optInt("avgHr").takeIf { it > 0 }?.let { Triple("$it", "avg HR", RunUi.HR) },
                run.optInt("maxHr").takeIf { it > 0 }?.let { Triple("$it", "max HR", RunUi.HR) },
                run.optInt("avgCadence").takeIf { it > 0 }?.let { Triple("$it", "cadence spm", Color.WHITE) },
                run.optInt("avgPower").takeIf { it > 0 }?.let { Triple("$it", "avg W", RunUi.POWER) },
                run.optInt("np").takeIf { it > 0 }?.let { Triple("$it", "normalized W", RunUi.POWER) },
                run.optInt("maxPower").takeIf { it > 0 }?.let { Triple("$it", "max W", RunUi.POWER) },
                run.optInt("stress").takeIf { it > 0 }?.let { Triple("$it", "stress (est.)", Color.WHITE) },
                run.optDouble("intensity").takeIf { !it.isNaN() && it > 0 }?.let { Triple("%.2f".format(Locale.US, it), "intensity", Color.WHITE) },
                run.optDouble("avgStride").takeIf { !it.isNaN() && it > 0 }?.let { Triple("%.2f m".format(Locale.US, it), "avg stride", Color.WHITE) },
                Triple(RunMath.clock(run.optInt("elapsedSeconds")), "elapsed", RunUi.MUTED),
            )))
        })

        // Activities: runs go in automatically, so this is just a ✓. The button only shows if this run somehow isn't in yet.
        if (PhoneRuns.sentToCommandCenter(ctx, start))
            col.addView(RunUi.text(ctx, "✓ In Activities", 0xFF4ADE80.toInt(), 13f, true).apply { setPadding(dp(4), dp(10), 0, 0) })
        else col.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
            addView(RunUi.button(ctx, "Add to Activities",
                RunUi.CC, Color.WHITE) { CommandCenter.send(ctx, listOf(start)); col.postDelayed({ recreate() }, 1500) },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        })

        // New personal bests in this run (vs. every earlier run).
        // Audit #12: compared with the earlier runs' light copies (same stored best efforts, no samples/GPS) on a background
        // thread; the card fills in its place once that's done instead of the screen waiting for every run file.
        run {
            val slot = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            col.addView(slot, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            val app = applicationContext
            Thread {
                val nb = try {
                    val earlier = PhoneRuns.list(app).filter { (it.nameWithoutExtension.toLongOrNull() ?: Long.MIN_VALUE) < start }
                        .mapNotNull { PhoneRuns.light(app, it) }.filter { it.optLong("start") < start }
                    io.github.michealsizemore1.beyondstride.Insights.newBests(run, earlier)
                } catch (e: Exception) { emptyMap() }
                if (nb.isNotEmpty()) runOnUiThread { if (!isFinishing && !isDestroyed) slot.addView(RunUi.card(ctx).apply {
                    addView(RunUi.text(ctx, "🏅 New personal best" + (if (nb.size > 1) "s" else ""), 0xFFF2C94C.toInt(), 16f, true))
                    nb.forEach { (k, v) -> addView(RunUi.text(ctx, io.github.michealsizemore1.beyondstride.Insights.pbName(k) + "  " + io.github.michealsizemore1.beyondstride.Insights.clock(v), Color.WHITE, 15f, true)) }
                }) }
            }.start()
        }
        // 🏁 A hard run of 3+ miles with power: offer to set Critical Power from it (race / time trial).
        io.github.michealsizemore1.beyondstride.CriticalPower.fromRace(run.optDouble("distance"), run.optInt("avgPower"))?.let { r ->
            val cur = RunSettings.cp(this)
            if (run.optInt("avgPower") >= cur * 0.97 && kotlin.math.abs(r.cp - cur) >= 3) col.addView(RunUi.card(this).apply {
                addView(RunUi.text(ctx, "🏁 Race or time trial?", RunUi.POWER, 16f, true))
                addView(RunUi.text(ctx, "If this was all-out, your Critical Power is about ${r.cp} W (now $cur W).", Color.WHITE, 13f))
                addView(RunUi.button(ctx, "Set CP to ${r.cp} W…", RunUi.POWER) { CpUpdate.confirmRace(this@RunDetailActivity, run) { recreate() } }
                    .apply { layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) } })
            })
        }
        // Zone 2.
        io.github.michealsizemore1.beyondstride.Insights.zone2(run, RunSettings.hrMax(this), RunSettings.hrRest(this))?.let { z ->
            col.addView(RunUi.section(this, "ZONE 2"))
            col.addView(RunUi.card(this).apply {
                addView(RunUi.statGrid(ctx, listOfNotNull(
                    Triple(io.github.michealsizemore1.beyondstride.RunMath.paceFor(z.secPerMile, io.github.michealsizemore1.beyondstride.RunMath.METERS_PER_MILE), "pace in Zone 2", 0xFF22C55E.toInt()),
                    z.power.takeIf { it > 0 }?.let { Triple("$it W", "power in Zone 2", Color.WHITE) },
                    Triple("${z.minutes} min", "time in Zone 2", Color.WHITE),
                )))
            })
        }

        // Aerobic decoupling.
        io.github.michealsizemore1.beyondstride.Decoupling.of(run)?.let { d ->
            val m = d.main ?: return@let
            val q = io.github.michealsizemore1.beyondstride.Decoupling.isQuality(run)
            col.addView(RunUi.section(this, "AEROBIC DECOUPLING"))
            col.addView(RunUi.card(this).apply {
                addView(RunUi.statGrid(ctx, listOfNotNull(
                    Triple(io.github.michealsizemore1.beyondstride.Decoupling.text(m), io.github.michealsizemore1.beyondstride.Decoupling.rating(m, q).lowercase(), io.github.michealsizemore1.beyondstride.Decoupling.color(m, q)),
                    d.pwHr?.let { Triple(io.github.michealsizemore1.beyondstride.Decoupling.text(it), "power : HR", Color.WHITE) },
                    d.paHr?.let { Triple(io.github.michealsizemore1.beyondstride.Decoupling.text(it), "pace : HR", Color.WHITE) },
                    Triple("${d.hr1}→${d.hr2}", "HR 1st → 2nd half", Color.WHITE),
                )))
                addView(RunUi.text(ctx, "How much your heart rate drifted up against the same power/pace from the first half " +
                    "to the second (warm-up left out, ${d.minutes} min analyzed). " +
                    (if (q) "This is a quality run, so the number is for reference only: heart rate is meant to climb at tempo effort and harder, so decoupling doesn't measure your aerobic base here. Judge it by the execution score (did you hold the target pace or power?)." else "This is an easy run, so the goal is 5% or under: a strong aerobic base keeps heart rate steady.") +
                    (if (!d.steady) " This run's effort was uneven (intervals or hills), so the number is less meaningful." else "") +
                    (run.optJSONObject("weather")?.optLong("tempF")?.takeIf { it >= 75 }?.let { " It was ${it}°F — heat raises drift." } ?: ""),
                    RunUi.MUTED, 12f).apply { setPadding(0, dp(8), 0, 0) })
            })
        }

        // 📋 With short Activities cards on (Dec 13 2026), this page also holds what used to be only on the card:
        // sleep, the day before's food and water, fuel impact, heat acclimation, your own notes and saved Ask AI answers.
        val short = RunCards.short(this)
        val act = if (short) ActivityStore.list(this).firstOrNull { ActivityStore.idOf(it) == start.toString() } else null
        val ax = act?.let { ActivityStore.extras(this, it.opt("id")) }
        // Weather and air quality at the run (sent to the Command Center).
        col.addView(RunUi.section(this, if (short) "CONDITIONS" else "WEATHER"))
        val wx = run.optJSONObject("weather")
        if (wx != null && !RunWeather.has(run) && !weatherTried) {   // weather there, climb still missing
            weatherTried = true
            Thread { if (try { RunWeather.fill(this, start) } catch (e: Exception) { false }) runOnUiThread { PhoneRuns.read(this, start)?.let { render(it) } } }.start()
        }
        if (wx != null) col.addView(RunUi.card(this).apply {
            addView(RunUi.statGrid(ctx, listOfNotNull(
                run.optDouble("elevGain").takeIf { !it.isNaN() }?.let { Triple("${Math.round(it * 3.28084)}", "ft climb", Color.WHITE) },
                wx.takeIf { it.has("tempF") }?.let { Triple("${it.optLong("tempF")}°", "temp °F", Color.WHITE) },
                wx.takeIf { it.has("humidity") }?.let { Triple("${it.optLong("humidity")}%", "humidity", Color.WHITE) },
                wx.takeIf { it.has("aqi") }?.let { Triple("${it.optLong("aqi")}", "AQI (US)", aqiColor(it.optInt("aqi"))) },
                wx.takeIf { it.has("windMph") }?.let { Triple("${Math.round(it.optDouble("windMph"))}" + (if (it.has("windDir")) " " + RunWeather.compass(it.optInt("windDir")) else ""),
                    "wind mph" + (if (it.has("gustMph")) " · gust ${it.optInt("gustMph")}" else ""), Color.WHITE) },
                wx.takeIf { it.has("airPct") }?.let { Triple("${it.optDouble("airPct")}%", "air power (est.)", Color.WHITE) },
            )))
            // 🌨️🌬️ Rain/snow and wind by mile (Dec 13 2026); worked out now for a run that doesn't have them yet.
            RunWeather.cardLines(wx).forEach { addView(RunUi.text(ctx, it, if (it.startsWith("   ")) RunUi.MUTED else Color.WHITE, 13f).apply { setPadding(0, dp(6), 0, 0) }) }
            if (RunWeather.needsExtras(run) && !extrasTried) { extrasTried = true
                Thread { val ok = try { RunWeather.addWind(this@RunDetailActivity, start) } catch (e: Exception) { false }
                    if (ok) runOnUiThread { if (!isFinishing) PhoneRuns.read(this@RunDetailActivity, start)?.let { render(it) } } }.start() }
            ax?.let { before(this, it) }
        }) else {
            col.addView(RunUi.text(this, "Looking up weather…", RunUi.MUTED, 13f))
            ax?.let { x -> col.addView(RunUi.card(this).apply { before(this, x) }) }
            if (!weatherTried) { weatherTried = true
                Thread { val ok = try { RunWeather.fill(this, start) } catch (e: Exception) { false }
                    runOnUiThread { if (ok) PhoneRuns.read(this, start)?.let { render(it) } } }.start()
            }
        }

        // Stryd metrics (from your Stryd account).
        // Stryd's own metrics: only shown when a run actually has them (needs Stryd offline sync).
        val s = run.optJSONObject("stryd")
        // 📡 Connection details go in the same section (Dec 13 2026, audit round 2: was a second "STRYD CONNECTION" section).
        val fb = run.optInt("gpsFallbackSeconds")
        val log = run.optJSONArray("strydLog")
        fun strydConn(card: LinearLayout) {
            if (fb > 0) card.addView(RunUi.text(ctx, "GPS stood in for Stryd for ${RunMath.clock(fb)} of this run.", 0xFFF2C94C.toInt(), 13f, true).apply { setPadding(0, dp(6), 0, 0) })
            log?.let { l -> card.addView(RunUi.text(ctx, "Connection log:\n" + (0 until l.length()).joinToString("\n") { l.optString(it) }, RunUi.MUTED, 11f)
                .apply { setPadding(0, dp(6), 0, 0) }) }
        }
        if (s == null && (fb > 0 || log != null)) {
            col.addView(RunUi.section(this, "STRYD"))
            col.addView(RunUi.card(this).apply { strydConn(this) })
        }
        if (s != null) {
            col.addView(RunUi.section(this, "STRYD"))
            fun d(k: String) = s.optDouble(k).takeIf { !it.isNaN() }
            col.addView(RunUi.card(this).apply {
                addView(RunUi.statGrid(ctx, listOfNotNull(
                    d("groundTime")?.let { Triple("${it.toInt()}", "ground time ms", Color.WHITE) },
                    d("oscillation")?.let { Triple("%.1f".format(Locale.US, it), "oscillation cm", Color.WHITE) },
                    d("legSpring")?.let { Triple("%.1f".format(Locale.US, it), "leg spring kN/m", Color.WHITE) },
                    d("stride")?.let { Triple("%.2f".format(Locale.US, it), "stride m", Color.WHITE) },
                    d("verticalRatio")?.let { Triple("%.1f".format(Locale.US, it), "vertical ratio %", Color.WHITE) },
                    d("formPower")?.let { Triple("${it.toInt()}", "form power W", RunUi.POWER) },
                    d("airPowerPct")?.let { Triple("%.1f%%".format(Locale.US, it), "air power", RunUi.POWER) },
                    d("rss")?.let { Triple("${it.toInt()}", "RSS", RunUi.ACCENT) },
                    d("cp")?.let { Triple("${it.toInt()}", "Stryd CP W", RunUi.POWER) },
                    d("elevGain")?.let { Triple("${Math.round(it * 3.28084)}", "elev gain ft", Color.WHITE) },
                    d("temp")?.let { Triple("${Math.round(it * 9 / 5 + 32)}°", "temp °F", Color.WHITE) },
                    d("humidity")?.let { Triple("${it.toInt()}%", "humidity", Color.WHITE) },
                )))
                strydConn(this)
            })
        }

        // Charts.
        val samples = run.optJSONArray("samples")
        if (samples != null && samples.length() > 10) {
            val n = samples.length()
            val xs = FloatArray(n) { samples.getJSONArray(it).optInt(0) / 60f }
            fun ys(i: Int, scale: Float = 1f) = FloatArray(n) { samples.getJSONArray(it).optInt(i) * scale }
            val minutes = { v: Float -> "${v.toInt()}" }
            col.addView(RunUi.section(this, "PACE (min/mi)"))
            col.addView(RunUi.card(this).apply {
                // Pace in seconds per mile, plotted with faster at the top.
                val speed = ys(3, 0.01f)
                val pace = FloatArray(n) { if (speed[it] > 1.0f) (RunMath.METERS_PER_MILE / speed[it]).toFloat() else 0f }
                addView(RunUi.chart(ctx, xs, pace, RunUi.ACCENT, invert = true) { v -> RunMath.clock(v.toInt()) })
            })
            if ((0 until n).any { samples.getJSONArray(it).optInt(2) > 0 }) {
                col.addView(RunUi.section(this, "HEART RATE (bpm) · shaded by zone"))
                col.addView(RunUi.card(this).apply {
                    addView(RunUi.chart(ctx, xs, ys(2), RunUi.HR,
                        bands = RunMath.hrBounds(run.optDouble("hrMax", RunSettings.hrMax(ctx)), run.optDouble("hrRest", RunSettings.hrRest(ctx))), label = minutes))
                })
            }
            if ((0 until n).any { samples.getJSONArray(it).optInt(5) > 0 }) {
                col.addView(RunUi.section(this, "POWER (W) · shaded by zone"))
                col.addView(RunUi.card(this).apply {
                    addView(RunUi.chart(ctx, xs, ys(5), RunUi.POWER,
                        bands = RunMath.powerBounds(run.optInt("cp", RunSettings.cp(ctx))), label = minutes))
                })
            }
            if ((0 until n).any { samples.getJSONArray(it).optInt(4) > 0 }) {
                col.addView(RunUi.section(this, "CADENCE (spm)"))
                col.addView(RunUi.card(this).apply { addView(RunUi.chart(ctx, xs, ys(4), 0xFF4FA3E0.toInt(), label = minutes)) })
            }
            col.addView(RunUi.text(this, "Charts run left to right over moving time.", RunUi.DIM, 11f).apply { setPadding(dp(4), dp(4), 0, 0) })
        }

        // 🎯 Execution score.
        ExecScores.compute(ctx, run)?.let { r ->
            col.addView(RunUi.section(this, "EXECUTION SCORE"))
            col.addView(RunUi.card(this).apply {
                addView(RunUi.text(ctx, "🎯 ${r.score}/100 · ${r.label}", r.color, 20f, true))
                addView(RunUi.text(ctx, r.basis, RunUi.MUTED, 12f))
                ExecScores.lines(r).forEach { addView(RunUi.text(ctx, it, Color.WHITE, 13f).apply { setPadding(0, dp(4), 0, 0) }) }
                setOnClickListener { ExecScores.explain(ctx, r) }
            })
        }

        act?.let { notesSection(col, it) }

        // Zones.
        run.optJSONArray("hrZoneSeconds")?.takeIf { a -> (0 until a.length()).any { a.optInt(it) > 0 } }?.let { zs ->
            val b = RunMath.hrBounds(run.optDouble("hrMax", RunSettings.hrMax(ctx)), run.optDouble("hrRest", RunSettings.hrRest(ctx)))
            col.addView(RunUi.section(this, "TIME IN HEART-RATE ZONES"))
            col.addView(RunUi.card(this).apply {
                addView(RunUi.zoneBars(ctx, zs, RunMath.HR_ZONE_NAMES, (0..4).map { if (it < 4) "${b[it]}–${b[it + 1] - 1}" else "${b[4]}+" }))
            })
        }
        run.optJSONArray("zoneSeconds")?.takeIf { a -> (0 until a.length()).any { a.optInt(it) > 0 } }?.let { zs ->
            val b = RunMath.powerBounds(run.optInt("cp", RunSettings.cp(ctx)))
            col.addView(RunUi.section(this, "TIME IN POWER ZONES"))
            col.addView(RunUi.card(this).apply {
                addView(RunUi.zoneBars(ctx, zs, RunMath.POWER_ZONE_NAMES, (0..4).map { if (it < 4) "${b[it]}–${b[it + 1]} W" else "${b[4]}+ W" }))
            })
        }

        // Mile splits (automatic, from the samples).
        val mileSplits = io.github.michealsizemore1.beyondstride.Splits.miles(run)
        if (mileSplits.isNotEmpty()) {
            col.addView(RunUi.section(this, "MILE SPLITS"))
            col.addView(RunUi.card(this).apply {
                fun row(cells: List<String>, color: Int, bold: Boolean) = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(4), 0, dp(4))
                    cells.forEachIndexed { i, c ->
                        addView(RunUi.text(ctx, c, color, 13f, bold).apply { gravity = if (i == 0) Gravity.START else Gravity.END },
                            LinearLayout.LayoutParams(0, WRAP_CONTENT, if (i == 0) 0.7f else 1f))
                    }
                }
                addView(row(listOf("mile", "time", "pace", "HR", "W"), RunUi.MUTED, true))
                val best = mileSplits.filter { it.meters >= RunMath.METERS_PER_MILE * 0.95 }.minByOrNull { it.sec }
                mileSplits.forEach { sp ->
                    addView(row(listOf(
                        if (sp.meters < RunMath.METERS_PER_MILE * 0.95) String.format(Locale.US, "%.2f", sp.meters / RunMath.METERS_PER_MILE) else "${sp.n}",
                        RunMath.clock(sp.sec), RunMath.paceFor(sp.sec, sp.meters),
                        sp.hr.takeIf { it > 0 }?.toString() ?: "–", sp.power.takeIf { it > 0 }?.toString() ?: "–",
                    ), if (sp == best && mileSplits.size > 2) RunUi.ACCENT else Color.WHITE, false))
                }
            })
        }

        // Laps (lap button / workout steps).
        val laps = run.optJSONArray("laps")
        // Hidden when they're just the watch's automatic mile laps (the same as MILE SPLITS above) — Dec 13 2026, audit round 2.
        val autoMiles = laps != null && mileSplits.isNotEmpty() && (0 until laps.length()).all { i -> val l = laps.optJSONObject(i)
            l != null && l.optString("name").isBlank() && (i == laps.length() - 1 || Math.abs(l.optDouble("m") - RunMath.METERS_PER_MILE) < RunMath.METERS_PER_MILE * 0.03) }
        if (laps != null && laps.length() > 0 && !autoMiles) {
            col.addView(RunUi.section(this, "LAPS"))
            col.addView(RunUi.card(this).apply {
                fun row(cells: List<String>, color: Int, bold: Boolean) = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(4), 0, dp(4))
                    cells.forEachIndexed { i, c ->
                        addView(RunUi.text(ctx, c, color, 13f, bold).apply { gravity = if (i == 0) Gravity.START else Gravity.END },
                            LinearLayout.LayoutParams(0, WRAP_CONTENT, if (i == 0) 0.7f else 1f))
                    }
                }
                addView(row(listOf("#", "mi", "time", "pace", "HR", "W"), RunUi.MUTED, true))
                for (i in 0 until laps.length()) {
                    val l = laps.getJSONObject(i)
                    addView(row(listOf(l.optString("name").takeIf { it.isNotBlank() } ?: "${l.optInt("n")}", RunMath.miles(l.optDouble("m")), RunMath.clock(l.optInt("sec")),
                        RunMath.paceFor(l.optInt("sec"), l.optDouble("m")),
                        l.optInt("hr").takeIf { it > 0 }?.toString() ?: "–", l.optInt("pw").takeIf { it > 0 }?.toString() ?: "–"),
                        Color.WHITE, false))
                }
            })
        }

        // No route saved on the watch? Use the points LiveTrack shared for this run, if any.
        if ((run.optJSONArray("track")?.length() ?: 0) <= 5 && !liveRouteTried) {
            liveRouteTried = true
            Thread { if (Live.routeFromLive(this, start)) runOnUiThread { PhoneRuns.read(this, start)?.let { render(it) } } }.start()
        }
        // Route.
        run.optJSONArray("track")?.takeIf { it.length() > 5 }?.let { track ->
            col.addView(RunUi.section(this, "ROUTE"))
            col.addView(RunUi.card(this).apply { addView(RunUi.replay(ctx, run, track)) })
            col.addView(RunUi.text(this, "Tap ▶ Play to watch the run. Drag the slider to jump; tap a mile marker for its split.", RunUi.DIM, 11f).apply { setPadding(dp(4), dp(6), dp(4), 0) })
            val courseId = "run${run.optLong("start")}"
            col.addView(RunUi.text(this, if (io.github.michealsizemore1.beyondstride.Courses.isSaved(this, courseId)) "★ Saved as a course" else "☆ Save this route as a course",
                RunUi.ACCENT, 14f, true).apply {
                gravity = Gravity.CENTER; setPadding(0, dp(14), 0, 0)
                setOnClickListener {
                    if (io.github.michealsizemore1.beyondstride.Courses.isSaved(ctx, courseId)) return@setOnClickListener
                    val input = android.widget.EditText(ctx).apply { setText(PhoneRuns.title(run)); setSingleLine() }
                    AlertDialog.Builder(ctx).setTitle("Name this course").setView(input).setPositiveButton("Save") { _, _ ->
                        val c = io.github.michealsizemore1.beyondstride.Courses.fromRun(run, input.text.toString().trim().ifBlank { PhoneRuns.title(run) })
                        if (c == null) Toast.makeText(ctx, "Not enough GPS points for a course", Toast.LENGTH_SHORT).show()
                        else { io.github.michealsizemore1.beyondstride.Courses.save(ctx, c, "phone"); text = "★ Saved as a course"
                            Toast.makeText(ctx, "Saved — find it under Trails, on the phone and watch", Toast.LENGTH_LONG).show() }
                    }.setNegativeButton("Cancel", null).show()
                }
            })
        }

        // LiveTrack texts (who sent them) — for troubleshooting.
        run.optJSONArray("liveLog")?.let { l ->
            col.addView(RunUi.section(this, "LIVETRACK TEXTS"))
            col.addView(RunUi.card(this).apply { addView(RunUi.text(ctx, (0 until l.length()).joinToString("\n") { l.optString(it) }, RunUi.MUTED, 12f)) })
        }
        // ✂️ Trim: for when the watch kept recording after the run.
        run.optJSONObject("trimmed")?.let { t ->
            col.addView(RunUi.text(ctx, "✂️ Trimmed at ${RunMath.clock(t.optInt("cut"))} · was ${RunMath.miles(t.optDouble("origDistance"))} mi in ${RunMath.clock(t.optInt("origElapsed"))}", RunUi.MUTED, 12f).apply {
                gravity = Gravity.CENTER; setPadding(0, dp(24), 0, 0) })
            if (RunTrim.hasOriginal(ctx, start)) col.addView(RunUi.text(ctx, "Undo trim", RunUi.ACCENT, 14f, true).apply {
                gravity = Gravity.CENTER; setPadding(0, dp(8), 0, 0)
                setOnClickListener { AlertDialog.Builder(ctx).setTitle("Put the whole run back?").setMessage("The run goes back to how the watch recorded it.")
                    .setPositiveButton("Undo trim") { _, _ -> if (RunTrim.undo(ctx, start)) PhoneRuns.read(ctx, start)?.let { render(it) } }
                    .setNegativeButton("Cancel", null).show() } })
        }
        if (run.optJSONArray("samples")?.let { it.length() >= 20 } == true) col.addView(RunUi.text(this, "✂️ Trim run", RunUi.ACCENT, 15f, true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(if (run.has("trimmed")) 12 else 24), 0, 0)
            setOnClickListener { trimDialog(run) }
        })

        // 📏 Fix distance: when the Stryd pod died and GPS (or nothing) measured the run.
        run.optJSONObject("distFix")?.let { fx ->
            col.addView(RunUi.text(ctx, "📏 Distance fixed · the watch recorded ${RunMath.miles(fx.optDouble("orig"))} mi", RunUi.MUTED, 12f).apply {
                gravity = Gravity.CENTER; setPadding(0, dp(18), 0, 0) })
            col.addView(RunUi.text(ctx, "Undo distance fix", RunUi.ACCENT, 14f, true).apply {
                gravity = Gravity.CENTER; setPadding(0, dp(8), 0, 0)
                setOnClickListener { AlertDialog.Builder(ctx).setTitle("Put the recorded distance back?").setMessage("The run goes back to ${RunMath.miles(fx.optDouble("orig"))} mi.")
                    .setPositiveButton("Undo") { _, _ -> if (RunTrim.undoDistance(ctx, start)) PhoneRuns.read(ctx, start)?.let { render(it) } }
                    .setNegativeButton("Cancel", null).show() } })
        }
        if (run.optDouble("distance", 0.0) > 0) col.addView(RunUi.text(this, "📏 Fix distance", RunUi.ACCENT, 15f, true).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(12), 0, 0)
            setOnClickListener { distanceDialog(run) }
        })

        col.addView(RunUi.text(this, "Delete this run", 0xFFE5484D.toInt(), 14f, true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(24), 0, 0)
            setOnClickListener {
                AlertDialog.Builder(ctx).setTitle("Delete this run from the phone and watch?")
                    .setMessage("It stays in Activities if it was added there.")
                    .setPositiveButton("Delete") { _, _ -> PhoneRuns.deleteEverywhere(ctx, start); finish() }
                    .setNegativeButton("Cancel", null).show()
            }
        })

        setContentView(RunUi.keepScroll(this, ScrollView(this).apply {
            setBackgroundColor(RunUi.BG)
            addView(col, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }))
    }

    /** ✂️ Pick where the run really ended: a speed chart with the cut line, a slider and what's left. */
    /** 📏 Type the real distance; splits, pace, laps and best efforts follow. Time, HR, power and the map stay. */
    private fun distanceDialog(run: JSONObject) {
        val ctx = this
        val cur = run.optDouble("distance", 0.0) / 1609.344
        val fb = run.optInt("gpsFallbackSeconds")
        val input = android.widget.EditText(ctx).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(String.format(java.util.Locale.US, "%.2f", cur)); setSelectAllOnFocus(true); hint = "Miles"
        }
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(RunUi.dp(ctx, 20), RunUi.dp(ctx, 8), RunUi.dp(ctx, 20), 0)
            addView(android.widget.TextView(ctx).apply { text = "Recorded: ${RunMath.miles(run.optDouble("distance"))} mi" +
                (if (fb > 0) " (GPS for ${RunMath.clock(fb)} after the Stryd dropped)" else "") +
                ".\nEnter the real distance in miles. Pace, splits, laps and best efforts are worked out again; time, heart rate, power and the map stay as recorded." })
            addView(input) }
        AlertDialog.Builder(ctx).setTitle("📏 Fix distance").setView(box)
            .setPositiveButton("Save") { _, _ ->
                val mi = input.text.toString().trim().replace(',', '.').toDoubleOrNull()
                if (mi == null || mi <= 0.05 || mi > 200) { android.widget.Toast.makeText(ctx, "Enter miles, like 6.2", android.widget.Toast.LENGTH_SHORT).show(); return@setPositiveButton }
                if (RunTrim.fixDistance(ctx, start, mi)) { PhoneRuns.read(ctx, start)?.let { render(it) }
                    android.widget.Toast.makeText(ctx, "Distance set to ${String.format(java.util.Locale.US, "%.2f", mi)} mi", android.widget.Toast.LENGTH_SHORT).show() }
            }.setNegativeButton("Cancel", null).show()
        input.requestFocus()
    }

    private fun trimDialog(run: JSONObject) {
        val ctx = this; fun dp(v: Int) = RunUi.dp(ctx, v)
        val samples = run.optJSONArray("samples") ?: return
        val n = samples.length()
        val els = IntArray(n) { RunTrim.el(samples.getJSONArray(it)) }
        val end = els.last().coerceAtLeast(1)
        val suggest = RunTrim.suggest(run)
        var cut = suggest ?: end
        val info = RunUi.text(ctx, "", Color.WHITE, 14f, true)
        val chart = object : android.view.View(ctx) {
            val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            // 15-second average speed, as pace-ish height (faster = higher).
            val sp = DoubleArray(n).also { a -> var sum = 0.0; for (i in 0 until n) { sum += samples.getJSONArray(i).optInt(3) / 100.0; if (i >= 15) sum -= samples.getJSONArray(i - 15).optInt(3) / 100.0; a[i] = sum / minOf(i + 1, 15) } }
            val top = (sp.maxOrNull() ?: 1.0).coerceAtLeast(1.0)
            override fun onDraw(c: android.graphics.Canvas) {
                val w = width.toFloat(); val h = height.toFloat()
                p.style = android.graphics.Paint.Style.STROKE; p.strokeWidth = dp(2).toFloat(); p.color = RunUi.ACCENT
                val path = android.graphics.Path()
                for (i in 0 until n) { val x = els[i] / end.toFloat() * w; val y = h - (sp[i] / top * (h - dp(6))).toFloat()
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }
                c.drawPath(path, p)
                val cx = cut / end.toFloat() * w
                p.style = android.graphics.Paint.Style.FILL; p.color = 0x99000000.toInt(); c.drawRect(cx, 0f, w, h, p)
                p.color = 0xFFE5484D.toInt(); c.drawRect(cx - dp(1), 0f, cx + dp(1), h, p)
            }
        }
        val bar = android.widget.SeekBar(ctx).apply { max = end; progress = cut }
        fun show() {
            val i = els.indexOfLast { it <= cut }.coerceAtLeast(0); val s = samples.getJSONArray(i)
            val mv = s.optInt(0); val m = s.optInt(1) / 10.0
            info.text = "End at ${RunMath.clock(cut)}  ·  ${RunMath.miles(m)} mi  ·  ${RunMath.paceFor(mv, m)} /mi\n" +
                "Cuts off ${RunMath.clock(end - cut)} and ${RunMath.miles((samples.getJSONArray(n - 1).optInt(1) / 10.0 - m).coerceAtLeast(0.0))} mi"
            chart.invalidate()
        }
        bar.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: android.widget.SeekBar, v: Int, fromUser: Boolean) { cut = v; show() }
            override fun onStartTrackingTouch(sb: android.widget.SeekBar) {}
            override fun onStopTrackingTouch(sb: android.widget.SeekBar) {}
        })
        // Fine-tune by 5 seconds.
        val fine = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            listOf("−1 min" to -60, "−5 s" to -5, "+5 s" to 5, "+1 min" to 60).forEach { (l, d) ->
                addView(RunUi.text(ctx, l, RunUi.ACCENT, 13f, true).apply { setPadding(dp(10), dp(6), dp(10), dp(6))
                    setOnClickListener { cut = (cut + d).coerceIn(0, end); bar.progress = cut; show() } }) } }
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0)
            addView(RunUi.text(ctx, if (suggest != null) "Looks like you stopped running at ${RunMath.clock(suggest)}. Slide the red line to where the run really ended; everything after it is removed." else "Slide the red line to where the run really ended; everything after it is removed.", RunUi.MUTED, 12f))
            addView(chart, LinearLayout.LayoutParams(MATCH_PARENT, dp(120)).apply { topMargin = dp(10) })
            addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })
            addView(fine)
            addView(info.apply { setPadding(0, dp(6), 0, 0) })
            addView(RunUi.text(ctx, "Distance, time, pace, heart rate, power, zones, laps, splits and the map are worked out again. You can undo it.", RunUi.DIM, 11f).apply { setPadding(0, dp(8), 0, 0) })
        }
        show()
        AlertDialog.Builder(ctx, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("✂️ Trim run").setView(box)
            .setPositiveButton("Trim") { _, _ ->
                if (cut >= end) return@setPositiveButton
                if (RunTrim.apply(ctx, start, cut)) { android.widget.Toast.makeText(ctx, "Run trimmed", android.widget.Toast.LENGTH_SHORT).show(); PhoneRuns.read(ctx, start)?.let { render(it) } }
                else android.widget.Toast.makeText(ctx, "That would leave too little of the run", android.widget.Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null).show()
    }

}
