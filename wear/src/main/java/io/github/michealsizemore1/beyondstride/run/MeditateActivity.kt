package io.github.michealsizemore1.beyondstride.run

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import org.json.JSONArray
import org.json.JSONObject

/**
 * 🧘 Meditate on the watch (Nov 29 2026). The one Life feature allowed on the watch (the owner's exception): a timer with a
 * bell and buzz at the start and end and an optional breathing guide. A finished session (date + minutes only) goes to the
 * phone, which adds it to the Life tab's meditation log and checks off that day's meditation. Nothing from Life comes back.
 */
class MeditateActivity : Activity() {
    companion object {
        val ACCENT: Int get() = io.github.michealsizemore1.beyondstride.Theme.accent
        val CARD: Int get() = io.github.michealsizemore1.beyondstride.Theme.card
        val BG: Int get() = io.github.michealsizemore1.beyondstride.Theme.bg
        const val PURPLE = 0xFFA78BFA.toInt()
        val MUTED: Int get() = if (io.github.michealsizemore1.beyondstride.Theme.light) 0xFFC9D1CE.toInt() else 0xFF9AA3A0.toInt()
        private val LENGTHS = listOf(5, 10, 15, 20, 30)
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var root: FrameLayout
    private val prefs by lazy { getSharedPreferences("meditate", 0) }
    private var endAt = 0L; private var totalMs = 0L; private var pausedLeft = -1L; private var running = false
    private var halfDone = false
    private var tick: Runnable? = null; private var breathe: Runnable? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        root = FrameLayout(this).apply { setBackgroundColor(BG) }
        setContentView(root)
        setup()
    }

    override fun onDestroy() { stopAll(); super.onDestroy() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (running || pausedLeft >= 0) confirmEnd() else @Suppress("DEPRECATION") super.onBackPressed()
    }

    // ---------------------------------------------------------------- screens

    private fun page(build: (LinearLayout) -> Unit) {
        val w = resources.displayMetrics.widthPixels
        val col = column().apply { setPadding(w / 8, w / 7, w / 8, w / 4) }
        build(col)
        root.removeAllViews()
        root.addView(ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(col); requestFocus() }, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    private fun setup(): Unit = page { col ->
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        col.addView(label("🧘 Meditate", PURPLE, 18f, true))
        val (n, mins) = week()
        col.addView(label(if (n == 0) "No sessions on the watch this week" else "This week on the watch: $n · $mins min", MUTED, 10f))
        var pick = prefs.getInt("len", 10)
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) } }
        fun paint() { for (i in 0 until chips.childCount) (chips.getChildAt(i) as TextView).let { t -> val on = LENGTHS[i] == pick
            t.background = rounded(if (on) PURPLE else CARD, 14); t.setTextColor(if (on) Color.BLACK else Color.WHITE) } }
        LENGTHS.forEach { m -> chips.addView(label("$m", Color.WHITE, 12f, true).apply {
            setPadding(0, dp(7), 0, dp(7)); setOnClickListener { pick = m; prefs.edit().putInt("len", m).apply(); paint() }
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(2); marginEnd = dp(2) }) }
        col.addView(chips); paint()
        col.addView(label("minutes", MUTED, 9f))
        val guide = label("", Color.WHITE, 12f, true).apply { background = rounded(CARD, 14); setPadding(0, dp(7), 0, dp(7))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) } }
        fun g() { guide.text = if (prefs.getBoolean("guide", true)) "Breathing guide: on" else "Breathing guide: off" }
        g(); guide.setOnClickListener { prefs.edit().putBoolean("guide", !prefs.getBoolean("guide", true)).apply(); g() }
        col.addView(guide)
        col.addView(button("Begin", PURPLE, Color.BLACK) { start(pick) })
        col.addView(label("A bell and buzz start and end it. Finished sessions go to the Life tab on your phone.", MUTED, 9f).apply { setPadding(0, dp(8), 0, 0) })
    }

    private lateinit var clock: TextView
    private lateinit var cue: TextView
    private lateinit var ball: View
    private lateinit var pauseBtn: TextView

    private fun start(mins: Int) {
        totalMs = mins * 60_000L; endAt = SystemClock.elapsedRealtime() + totalMs; pausedLeft = -1; running = true; halfDone = false
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        bell(start = true)
        timerPage()
        loop()
    }

    private fun timerPage() {
        val w = resources.displayMetrics.widthPixels
        root.removeAllViews()
        // Breathing ball behind the numbers.
        ball = View(this).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x33A78BFA) }; scaleX = 0.55f; scaleY = 0.55f }
        root.addView(ball, FrameLayout.LayoutParams((w * 0.78).toInt(), (w * 0.78).toInt(), Gravity.CENTER))
        val col = column().apply { gravity = Gravity.CENTER }
        cue = label("", PURPLE, 12f, true)
        clock = label("", Color.WHITE, 34f, true)
        col.addView(cue); col.addView(clock)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) } }
        pauseBtn = small("Pause") { togglePause() }
        row.addView(pauseBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(4) })
        row.addView(small("End") { confirmEnd() }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(4) })
        col.addView(row)
        root.addView(col, FrameLayout.LayoutParams((w * 0.72).toInt(), WRAP_CONTENT, Gravity.CENTER))
        if (prefs.getBoolean("guide", true)) breatheLoop() else cue.text = "Be still"
    }

    private fun left() = if (pausedLeft >= 0) pausedLeft else (endAt - SystemClock.elapsedRealtime()).coerceAtLeast(0)

    private fun loop() {
        tick?.let { handler.removeCallbacks(it) }
        tick = object : Runnable { override fun run() {
            val l = left(); val s = (l + 999) / 1000
            clock.text = String.format(java.util.Locale.US, "%d:%02d", s / 60, s % 60)
            if (!halfDone && totalMs >= 10 * 60_000L && l <= totalMs / 2) { halfDone = true; buzz(longArrayOf(0, 60)) }
            if (l <= 0 && running) { finish(totalMs); return }
            if (running) handler.postDelayed(this, 250)
        } }
        handler.post(tick!!)
    }

    /** In 4 seconds, out 6, the ball growing and shrinking with it. */
    private fun breatheLoop() {
        breathe?.let { handler.removeCallbacks(it) }
        var inhale = true
        breathe = object : Runnable { override fun run() {
            if (!running) return
            val ms = if (inhale) 4000L else 6000L
            cue.text = if (inhale) "Breathe in" else "Breathe out"
            ball.animate().scaleX(if (inhale) 1f else 0.55f).scaleY(if (inhale) 1f else 0.55f).setDuration(ms).start()
            inhale = !inhale
            handler.postDelayed(this, ms)
        } }
        handler.post(breathe!!)
    }

    private fun togglePause() {
        if (running) { pausedLeft = left(); running = false; ball.animate().cancel(); pauseBtn.text = "Resume"; cue.text = "Paused"; window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        else { endAt = SystemClock.elapsedRealtime() + pausedLeft; pausedLeft = -1; running = true; pauseBtn.text = "Pause"
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); loop(); if (prefs.getBoolean("guide", true)) breatheLoop() else cue.text = "Be still" }
    }

    private fun confirmEnd() {
        val done = totalMs - left()
        val wasRunning = running
        if (running) togglePause()
        page { col ->
            col.addView(label("End early?", Color.WHITE, 16f, true))
            val m = Math.round(done / 60_000.0).toInt()
            col.addView(label(if (m >= 1) "$m min so far" else "Less than a minute so far", MUTED, 11f))
            if (m >= 1) col.addView(button("Save $m min", PURPLE, Color.BLACK) { finish(done) })
            col.addView(button(if (m >= 1) "Discard" else "End", CARD, Color.WHITE) { stopAll(); setup() })
            col.addView(button("Keep going", CARD, Color.WHITE) { timerPage(); loop(); if (wasRunning) togglePause() else { pauseBtn.text = "Resume"; cue.text = "Paused" } })
        }
    }

    private fun finish(doneMs: Long) {
        stopAll()
        val mins = Math.max(1, Math.round(doneMs / 60_000.0).toInt())
        bell(start = false)
        val ts = System.currentTimeMillis(); val date = java.time.LocalDate.now().toString()
        // Kept on the watch for its own "this week" line.
        val a = try { JSONArray(prefs.getString("log", "[]")) } catch (e: Exception) { JSONArray() }
        a.put(JSONObject().put("date", date).put("mins", mins).put("ts", ts))
        val keep = JSONArray(); for (i in maxOf(0, a.length() - 60) until a.length()) keep.put(a.get(i))
        prefs.edit().putString("log", keep.toString()).apply()
        page { col ->
            col.addView(label("🙏", Color.WHITE, 28f))
            col.addView(label("$mins min", PURPLE, 24f, true))
            val st = label("Sending to your phone…", MUTED, 10f)
            col.addView(st)
            col.addView(button("Done", PURPLE, Color.BLACK) { finish() })
            send(date, mins, ts) { ok -> st.text = if (ok) "Saved · added to the Life tab's meditation" else "Saved · goes to your phone when it's connected" }
        }
    }

    /** Date + minutes to the phone (a data item, so it's delivered later if the phone is away). */
    private fun send(date: String, mins: Int, ts: Long, done: (Boolean) -> Unit) {
        val app = applicationContext
        Thread {
            val ok = try {
                val req = PutDataMapRequest.create("/medit/$ts").apply {
                    dataMap.putString("date", date); dataMap.putInt("mins", mins); dataMap.putLong("ts", ts)
                }.asPutDataRequest().setUrgent()
                com.google.android.gms.tasks.Tasks.await(Wearable.getDataClient(app).putDataItem(req))
                com.google.android.gms.tasks.Tasks.await(Wearable.getNodeClient(app).connectedNodes).isNotEmpty()
            } catch (e: Exception) { false }
            handler.post { done(ok) }
        }.start()
    }

    private fun week(): Pair<Int, Int> {
        val today = java.time.LocalDate.now(); val from = today.minusDays((today.dayOfWeek.value % 7).toLong()).toString()
        val a = try { JSONArray(prefs.getString("log", "[]")) } catch (e: Exception) { JSONArray() }
        var n = 0; var m = 0
        for (i in 0 until a.length()) a.optJSONObject(i)?.takeIf { it.optString("date") >= from }?.let { n++; m += it.optInt("mins") }
        return n to m
    }

    private fun stopAll() {
        running = false; pausedLeft = -1
        tick?.let { handler.removeCallbacks(it) }; breathe?.let { handler.removeCallbacks(it) }
        if (::ball.isInitialized) ball.animate().cancel()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    // ---------------------------------------------------------------- bell & buzz

    private fun bell(start: Boolean) {
        buzz(if (start) longArrayOf(0, 120) else longArrayOf(0, 250, 180, 250, 180, 400))
        try {
            val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 70)
            tg.startTone(if (start) ToneGenerator.TONE_PROP_ACK else ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, if (start) 300 else 900)
            handler.postDelayed({ try { tg.release() } catch (e: Exception) { } }, 1500)
        } catch (e: Exception) { }
    }

    private fun buzz(p: LongArray) = try { getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createWaveform(p, -1)) } catch (e: Exception) { }

    // ---------------------------------------------------------------- views

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun rounded(color: Int, r: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(r).toFloat() }
    private fun column() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
    }
    private fun label(text: String, color: Int, size: Float, bold: Boolean = false) = TextView(this).apply {
        this.text = text; setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, RunViews.scaled(this@MeditateActivity, size))
        gravity = Gravity.CENTER
        if (bold) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
    }
    private fun button(text: String, color: Int, textColor: Int, onClick: () -> Unit) = label(text, textColor, 14f, true).apply {
        background = rounded(color, 22); setPadding(0, dp(9), 0, dp(9))
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) }
        setOnClickListener { onClick() }
    }
    private fun small(text: String, onClick: () -> Unit) = label(text, Color.WHITE, 11f, true).apply {
        background = rounded(CARD, 16); setPadding(0, dp(6), 0, dp(6)); setOnClickListener { onClick() }
    }
}
