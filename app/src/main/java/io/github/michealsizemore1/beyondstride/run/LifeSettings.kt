package io.github.michealsizemore1.beyondstride.run

import android.app.Activity
import android.graphics.Color
import android.text.InputType
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.LinearLayout
import org.json.JSONObject

/**
 * 🌱 Life tab settings, in BeyondStride's Settings (moved from Life → Tools): the Life AI's key (BeyondStride's own since
 * Dec 25 2026, owner's choice), whether the AI may read the journal, and that the Life tab is its own copy (not synced with the website).
 * Talks to the same shared Command Center page as the Life tab (CcEngine).
 */
object LifeSettings {
    fun card(act: Activity): LinearLayout {
        val d = { v: Int -> RunUi.dp(act, v) }
        val web = CcEngine.get(act)
        fun js(call: String, cb: (String) -> Unit = {}) = web.evaluateJavascript("window.ccNative&&ccNative.settings?$call:null") { cb(it ?: "") }
        val keyState = RunUi.text(act, "Loading…", Color.WHITE, 15f, true)
        val ctxToggle = RunUi.text(act, "", Color.WHITE, 14f)
        val status = RunUi.text(act, "", RunUi.MUTED, 12f)
        val storage = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        var aiContext = true
        lateinit var load: () -> Unit
        lateinit var oldKeyBtn: android.view.View
        load = {
            js("ccNative.settings()") { r ->
                val j = LifeUi.obj(r)
                if (j == null) { keyState.text = "Starting the Life tab…"; CcEngine.ui.postDelayed({ load() }, 1500); return@js }
                keyState.text = if (AiFood.hasKey(act)) "🔑 Life AI uses BeyondStride's AI key ✓" else "🔑 Life AI: add BeyondStride's AI key (Settings → 🔑 AI key) for AI Fill and Bible Study"
                oldKeyBtn.visibility = if (j.optBoolean("oldKey") && AiFood.hasKey(act)) android.view.View.VISIBLE else android.view.View.GONE
                aiContext = j.optBoolean("aiContext", true)
                ctxToggle.text = (if (aiContext) "☑" else "☐") + "  Let the AI read your journal for answers and reviews"
                status.text = listOfNotNull(
                    "🔌 The Life tab's data belongs to BeyondStride (no website, no sync). It's kept safe by BeyondStride's Backup.",
                    j.optString("status").takeIf { it.isNotBlank() }).joinToString("\n")
                // 💾 Storage, laid out line by line, colored by how full it is.
                storage.removeAllViews()
                j.optJSONObject("store")?.let { st -> val pct = st.optInt("pct")
                    val col = if (pct >= 85) 0xFFF87171.toInt() else if (pct >= 70) 0xFFF59E0B.toInt() else 0xFF4ADE80.toInt()
                    storage.addView(RunUi.text(act, "💾 Storage: ${pct}% full · ${st.optDouble("mb")} MB · ${st.optInt("entries")} daily entries", col, 13f, true))
                    if (st.optInt("invalid") > 0) storage.addView(RunUi.text(act, "⚠️ ${st.optInt("invalid")} daily entr${if (st.optInt("invalid") == 1) "y needs" else "ies need"} attention", 0xFFF87171.toInt(), 12f))
                    val top = st.optJSONArray("top")
                    if (top != null && top.length() > 0) { storage.addView(RunUi.text(act, "Largest items:", RunUi.MUTED, 12f).apply { setPadding(0, d(4), 0, 0) })
                        for (i in 0 until top.length()) { val o = top.getJSONObject(i)
                            storage.addView(RunUi.text(act, "• ${o.optString("key")} — ${o.optInt("kb")} KB" + (o.optString("field").takeIf { it.isNotBlank() }?.let { " (mostly $it)" } ?: ""), RunUi.MUTED, 12f)) } }
                    LifeTrim.note(act).takeIf { it.isNotBlank() }?.let { storage.addView(RunUi.text(act, it, 0xFF4ADE80.toInt(), 12f).apply { setPadding(0, d(4), 0, 0) }) }
                    storage.addView(RunUi.text(act, if (pct >= 80) "Getting full — when it's full, new saves fail. BeyondStride moves older days' meal logs into its archive by itself (nothing is lost: it's all in your backup)."
                        else "You'll get a heads-up at 80%.", if (pct >= 80) col else RunUi.DIM, 11f).apply { setPadding(0, d(4), 0, 0) })
                }
            }
        }
        return RunUi.card(act).apply {
            addView(RunUi.text(act, "⚙️ Life tab", Color.WHITE, 16f, true))
            addView(keyState.apply { setPadding(0, d(8), 0, d(4)) })
            oldKeyBtn = RunUi.button(act, "Remove the old Life tab key (no longer used)", 0xFF374151.toInt(), Color.WHITE) { js("ccNative.setKey('')") { load() } }
            addView(oldKeyBtn, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = d(6) }); oldKeyBtn.visibility = android.view.View.GONE
            addView(RunUi.text(act, "The Life tab's AI requests are sent by BeyondStride with its own key; the key never goes into the Life page, its data or its backups.", RunUi.DIM, 11f).apply { setPadding(0, d(6), 0, 0) })
            addView(ctxToggle.apply { setPadding(0, d(12), 0, d(4)); setOnClickListener { js("ccNative.setAIContext(${!aiContext})") { load() } } })
            addView(status.apply { setPadding(0, d(8), 0, 0) })
            addView(storage.apply { setPadding(0, d(8), 0, 0) })
            load()
        }
    }
}
