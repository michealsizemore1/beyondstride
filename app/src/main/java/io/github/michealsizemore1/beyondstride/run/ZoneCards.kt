package io.github.michealsizemore1.beyondstride.run

import android.app.Activity
import android.graphics.Color
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.Toast
import io.github.michealsizemore1.beyondstride.CriticalPower
import io.github.michealsizemore1.beyondstride.Readiness
import io.github.michealsizemore1.beyondstride.ReadinessSync

/**
 * Resting heart rate for the zones (from sleeping HR) and Critical Power (from your runs) with "use this" buttons.
 * Lived on the Readiness screen until Dec 12 2026; now in Settings → Zones & power with the numbers they change
 * (audit item 17: each number in one place).
 */
object ZoneCards {
    fun add(act: Activity, col: LinearLayout, redraw: () -> Unit) {
        val ctx = act
        val dp = { v: Int -> RunUi.dp(act, v) }
        // Resting heart rate for the zones, from sleeping heart rate (Samsung Health), last 14 nights.
        col.addView(RunUi.section(act, "RESTING HEART RATE (ZONES)"))
        col.addView(RunUi.card(act).apply {
            val cur = RunSettings.hrRest(ctx)
            val mr = Readiness.restForZones(ReadinessSync.nights(ctx))
            fun f(v: Double) = if (v % 1.0 == 0.0) "${v.toInt()}" else String.format(java.util.Locale.US, "%.1f", v)
            addView(RunUi.text(ctx, "Zones use ${f(cur)} bpm" + (mr?.let { "  ·  14-night sleeping avg ${f(it.first)}" } ?: ""), Color.WHITE, 18f, true))
            if (mr == null) {
                val n = ReadinessSync.nights(ctx).count { it.sleepHr > 0 && Readiness.daysBetween(it.day, Readiness.today()) in 0..13 }
                addView(RunUi.text(ctx, "Needs 5 nights of sleep in the last 14 days ($n so far).", RunUi.MUTED, 12f))
            } else {
                val d = mr.first - cur
                addView(RunUi.text(ctx, "Sleeping heart rate, ${mr.second} nights. " + when {
                    kotlin.math.abs(d) < 1 -> "Matches your setting — nothing to change."
                    kotlin.math.abs(d) < 3 -> "Within ${f(kotlin.math.abs(d))} bpm — normal day-to-day variation, changing is optional."
                    else -> "${f(kotlin.math.abs(d))} bpm ${if (d > 0) "higher" else "lower"} than your setting — worth updating your zones."
                }, RunUi.MUTED, 12f))
                if (kotlin.math.abs(d) >= 1) addView(RunUi.button(ctx, "Use ${f(mr.first)} bpm for zones", if (kotlin.math.abs(d) >= 3) RunUi.ACCENT else RunUi.CARD,
                    if (kotlin.math.abs(d) >= 3) Color.BLACK else Color.WHITE) {
                    RunSettings.save(ctx, RunSettings.hrMax(ctx), mr.first, RunSettings.cp(ctx), RunSettings.cal(ctx), RunSettings.ccUrl(ctx))
                    Toast.makeText(ctx, "Resting HR set to ${f(mr.first)} — on the watch too", Toast.LENGTH_SHORT).show(); redraw()
                }.apply { layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) } })
            }
        })

        col.addView(RunUi.section(act, "CRITICAL POWER"))
        col.addView(RunUi.card(act).apply {
            val cur = RunSettings.cp(ctx)
            val e = CpUpdate.estimate(ctx)
            addView(RunUi.text(ctx, "Now $cur W" + (e.cp?.let { "  ·  your runs: $it W" } ?: ""), Color.WHITE, 18f, true))
            addView(RunUi.text(ctx, e.reason + (e.wPrimeKj?.takeIf { e.cp != null }?.let { String.format(java.util.Locale.US, " W′ %.1f kJ.", it) } ?: ""), RunUi.MUTED, 12f))
            e.bests.takeIf { it.isNotEmpty() }?.let { b ->
                addView(RunUi.text(ctx, "Best power, last 90 days: " + b.filter { it.sec in setOf(180, 300, 600, 720, 1200) }
                    .joinToString(" · ") { "${it.sec / 60} min ${it.watts} W" }, RunUi.DIM, 11f).apply { setPadding(0, dp(4), 0, 0) })
            }
            e.cp?.takeIf { kotlin.math.abs(it - cur) >= 3 }?.let { est ->
                addView(RunUi.button(ctx, "Use $est W", RunUi.POWER) {
                    CpUpdate.apply(ctx, est)
                    Toast.makeText(ctx, "Critical power set to $est W — on the watch too", Toast.LENGTH_SHORT).show(); redraw()
                }.apply { layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) } })
            }
            if (e.cp == null) addView(RunUi.text(ctx, "Or: " + CriticalPower.TEST, RunUi.ACCENT, 12f).apply { setPadding(0, dp(6), 0, 0) })
            val m = CpUpdate.mode(ctx)
            addView(RunUi.button(ctx, "Update from runs: " + when (m) { "auto" -> "Automatically (raises only)"; "off" -> "Off"; else -> "Ask me" }, RunUi.CARD, Color.WHITE) {
                val next = when (m) { "ask" -> "auto"; "auto" -> "off"; else -> "ask" }
                act.getSharedPreferences("runsettings", 0).edit().putString("cpAuto", next).putLong("settingsAt", System.currentTimeMillis()).apply()
                RunSettings.pushToWatch(ctx); redraw()
            }.apply { layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) } })
        })
    }
}
