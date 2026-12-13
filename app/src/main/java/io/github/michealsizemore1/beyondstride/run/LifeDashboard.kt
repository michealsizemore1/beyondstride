package io.github.michealsizemore1.beyondstride.run

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.webkit.WebView
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONTokener
import java.util.Locale

/**
 * 📈 What's left of the Life tab's old Dashboard card (removed Dec 12 2026, it was no longer shown): its small chart,
 * used by the Wellness section's 60-day charts.
 */
object LifeDashboard {
    /** A small line (or bar) chart: min / max on the left, first and last date along the bottom. */
    /** Also used by the Wellness section's 60-day charts. */
    class Chart(ctx: Context, val lines: List<Pair<List<Double?>, Int>>, val bars: Boolean, val labels: List<String>) : View(ctx) {
        private val dens = ctx.resources.displayMetrics.density
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) {
            val vals = lines.flatMap { it.first }.filterNotNull(); if (vals.isEmpty()) return
            var lo = if (bars) 0.0 else vals.min(); var hi = vals.max(); if (hi - lo < 1e-6) { hi += 1; if (!bars) lo -= 1 }
            val padL = 34 * dens; val padB = 16 * dens; val w = width - padL; val h = height - padB - 4 * dens
            val n = lines.first().first.size
            fun x(i: Int) = padL + if (n <= 1) w / 2 else w * i / (n - 1)
            fun y(v: Double) = (4 * dens + h - (v - lo) / (hi - lo) * h).toFloat()
            p.color = 0xFF2A3430.toInt(); p.strokeWidth = dens
            c.drawLine(padL, y(lo), width.toFloat(), y(lo), p); c.drawLine(padL, y(hi), width.toFloat(), y(hi), p)
            p.color = 0xFF9AA3A0.toInt(); p.textSize = 10 * dens; p.style = Paint.Style.FILL
            fun lab(v: Double) = if (hi >= 1000) String.format(Locale.US, "%.0fk", v / 1000) else if (hi - lo < 10) String.format(Locale.US, "%.1f", v) else v.toInt().toString()
            c.drawText(lab(hi), 0f, y(hi) + 4 * dens, p); c.drawText(lab(lo), 0f, y(lo), p)
            fun md(s: String) = s.takeLast(5).replace('-', '/')
            if (labels.isNotEmpty()) { c.drawText(md(labels.first()), padL, height - 2 * dens, p)
                val t = md(labels.last()); c.drawText(t, width - p.measureText(t), height - 2 * dens, p) }
            lines.forEach { (s, col) ->
                p.color = col
                if (bars) {
                    val bw = (w / n.coerceAtLeast(1)) * 0.7f
                    s.forEachIndexed { i, v -> if (v != null) c.drawRect(x(i) - bw / 2, y(v), x(i) + bw / 2, y(lo), p) }
                } else {
                    p.style = Paint.Style.STROKE; p.strokeWidth = 2.2f * dens
                    val path = Path(); var started = false
                    s.forEachIndexed { i, v -> if (v != null) { if (!started) { path.moveTo(x(i), y(v)); started = true } else path.lineTo(x(i), y(v)) } }
                    c.drawPath(path, p); p.style = Paint.Style.FILL
                    s.forEachIndexed { i, v -> if (v != null && n <= 31) c.drawCircle(x(i), y(v), 2.5f * dens, p) }
                }
            }
        }
    }
}
