package io.github.michealsizemore1.beyondstride.run

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import io.github.michealsizemore1.beyondstride.Workouts
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** Training plan (by date) and workout library. Everything here is sent to the watch. */
class WorkoutsActivity : Activity() {

    private var tab = "plan"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tab = "library"   // the Plan list was removed Dec 12 2026 (audit item 18): plan days are edited from the Activities calendar
    }

    override fun onResume() { super.onResume(); render() }

    private fun outline(w: JSONObject) = Workouts.outline(w, RunSettings.hrMax(this), RunSettings.hrRest(this), RunSettings.cp(this))

    private fun render() {
        val ctx = this
        fun dp(v: Int) = RunUi.dp(ctx, v)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(40), dp(16), dp(40)) }
        col.addView(RunUi.text(this, "Workout library", Color.WHITE, 28f, true))
        // Trails & saved courses.
        col.addView(RunUi.card(this).apply {
            addView(RunUi.text(ctx, "Trails & courses", Color.WHITE, 17f, true))
            val tr = io.github.michealsizemore1.beyondstride.TrailSync.current(ctx)
            val saved = io.github.michealsizemore1.beyondstride.Courses.list(ctx).size
            addView(RunUi.text(ctx, (tr?.let { "Chosen: ${it.first.name}" } ?: "Find trails near you") + (if (saved > 0) " · $saved saved course" + (if (saved == 1) "" else "s") else "") + "  ▸",
                if (tr != null) 0xFF46C46E.toInt() else RunUi.MUTED, 13f))
            setOnClickListener { startActivity(Intent(ctx, TrailsActivity::class.java)) }
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) }
        })

        watchStatus(col)
        renderLibrary(col)

        setContentView(RunUi.tabbed(this, ScrollView(this).apply {
            setBackgroundColor(RunUi.BG)
            addView(col, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }, RunUi.TAB_PLAN))
    }

    /** Shows what the watch has confirmed receiving, with a button to send again. */
    private fun watchStatus(col: LinearLayout) {
        val ctx = this
        fun dp(v: Int) = RunUi.dp(ctx, v)
        val status = RunUi.text(this, "Watch: checking…", RunUi.MUTED, 13f)
        col.addView(RunUi.card(this).apply {
            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(status, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(RunUi.button(ctx, "Send to watch", RunUi.ACCENT) {
                    WorkoutStore.pushToWatch(ctx)
                    status.text = "Sending… open Run on the watch if it doesn't update in a minute"
                    android.os.Handler(mainLooper).postDelayed({ readWatchStatus(status) }, 8000)
                })
            })
        })
        readWatchStatus(status)
    }

    private fun readWatchStatus(view: android.widget.TextView) {
        val ctx = this
        Thread {
            val text = try {
                val items = com.google.android.gms.tasks.Tasks.await(com.google.android.gms.wearable.Wearable.getDataClient(ctx)
                    .getDataItems(android.net.Uri.parse("wear://*/watchinfo")))
                val m = items.map { com.google.android.gms.wearable.DataMapItem.fromDataItem(it).dataMap }.firstOrNull()
                items.release()
                when {
                    m == null -> "Watch hasn't confirmed yet. Open Run on the watch once."
                    m.getLong("receivedAt") == 0L -> "Watch hasn't received workouts yet."
                    else -> "✓ Watch has ${m.getInt("planDays")} planned days" +
                        (m.getString("planLast")?.takeIf { it.isNotBlank() }?.let { d ->
                            " through " + (WorkoutStore.dayFmt.parse(d)?.let { SimpleDateFormat("MMM d", Locale.getDefault()).format(it) } ?: d)
                        } ?: "") + " + ${m.getInt("library")} library workouts\n" +
                        "updated " + SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(java.util.Date(m.getLong("receivedAt")))
                }
            } catch (e: Exception) { "Watch not connected" }
            runOnUiThread { view.text = text }
        }.start()
    }

    private fun renderLibrary(col: LinearLayout) {
        val ctx = this
        fun dp(v: Int) = RunUi.dp(ctx, v)
        col.addView(RunUi.button(this, "+ New workout", RunUi.ACCENT) {
            startActivity(Intent(ctx, WorkoutEditActivity::class.java))
        }.apply { layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) } })
        col.addView(RunUi.text(this, "Tap to edit · hold to schedule or delete. Every workout here is on your watch under Workout.",
            RunUi.DIM, 12f).apply { setPadding(dp(4), dp(8), 0, 0) })
        WorkoutStore.library(this).forEach { w ->
            col.addView(RunUi.card(this).apply {
                addView(RunUi.text(ctx, w.optString("name"), Color.WHITE, 17f, true))
                w.optString("notes").takeIf { it.isNotBlank() }?.let { addView(RunUi.text(ctx, it, RunUi.DIM, 12f)) }
                addView(RunUi.text(ctx, outline(w).joinToString("\n"), RunUi.MUTED, 13f))
                setOnClickListener { startActivity(Intent(ctx, WorkoutEditActivity::class.java).putExtra("id", w.optString("id"))) }
                setOnLongClickListener {
                    AlertDialog.Builder(ctx).setTitle(w.optString("name"))
                        .setItems(arrayOf("Schedule on a date", "Duplicate", "Delete")) { _, which ->
                            when (which) {
                                0 -> pickDate { d -> WorkoutStore.setDay(ctx, d, JSONObject(w.toString()).put("edited", true)); tab = "plan"; render() }
                                1 -> { WorkoutStore.upsertLibrary(ctx, JSONObject(w.toString()).put("id", "w" + System.nanoTime())
                                        .put("name", w.optString("name") + " copy")); render() }
                                2 -> { WorkoutStore.deleteLibrary(ctx, w.optString("id")); render() }
                            }
                        }.show()
                    true
                }
            })
        }
    }

    private fun pickDate(then: (String) -> Unit) {
        val c = Calendar.getInstance()
        DatePickerDialog(this, { _, y, m, d ->
            then(String.format(Locale.US, "%04d-%02d-%02d", y, m + 1, d))
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show()
    }

    private fun chooseLibrary(then: (JSONObject) -> Unit) {
        val lib = WorkoutStore.library(this)
        if (lib.isEmpty()) { Toast.makeText(this, "Your library is empty", Toast.LENGTH_SHORT).show(); return }
        AlertDialog.Builder(this).setTitle("Choose a workout")
            .setItems(lib.map { it.optString("name") }.toTypedArray()) { _, i -> then(lib[i]) }.show()
    }

}
