package io.github.michealsizemore1.beyondstride.run

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.Toast
import io.github.michealsizemore1.beyondstride.RunMath

/** Zones (sent to the watch), Command Center link, and Stryd connection. */
class RunSettingsActivity : Activity() {
    /** null = the list of setting groups; otherwise the open group. */
    private var page: String? = null

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (page != null) { page = null; render() } else @Suppress("DEPRECATION") super.onBackPressed() }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        page = intent.getStringExtra("page")
    }

    override fun onResume() {
        super.onResume()
        io.github.michealsizemore1.beyondstride.Theme.load(this, "runsettings")
        io.github.michealsizemore1.beyondstride.SettingsSync.watch(this, "runsettings", "phone")
        render()
    }

    private fun render() {
        val ctx = this
        fun dp(v: Int) = RunUi.dp(ctx, v)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(40), dp(16), dp(40))
        }
        val titles = mapOf("run" to "Run options", "audio" to "Audio prompts", "zones" to "Zones & power", "cc" to "Command Center", "standalone" to "Stand-alone & cloud copy", "ai" to "AI key", "backup" to "Backup", "life" to "🌱 Life tab", "about" to "About")
        col.addView(RunUi.text(this, page?.let { titles[it] } ?: "Settings", Color.WHITE, 26f, true))
        // Cards only: the Classic menu style (one long page) was removed Dec 12 2026, audit item 16.
        if (page == null) { renderList(col); return }
        fun on(key: String): Boolean = page == key
        val sync = RunUi.text(this, "Same on the watch — changes on either show on both.", RunUi.MUTED, 12f).apply { setPadding(dp(4), dp(4), 0, 0) }
        if (page in setOf("run", "audio", "zones")) col.addView(sync)

        fun input(label: String, value: String, type: Int, hint: String = ""): EditText {
            col.addView(RunUi.text(ctx, label, RunUi.MUTED, 13f).apply { setPadding(dp(4), dp(12), 0, dp(2)) })
            return EditText(ctx).apply {
                setText(value); this.hint = hint; inputType = type
                setTextColor(Color.WHITE); setHintTextColor(RunUi.DIM)
                background = RunUi.rounded(RunUi.CARD, dp(12).toFloat())
                setPadding(dp(14), dp(10), dp(14), dp(10))
                col.addView(this, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }
        }
        val num = InputType.TYPE_CLASS_NUMBER
        val dec = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        fun fmt(d: Double) = if (d % 1.0 == 0.0) d.toInt().toString() else d.toString()

        // ---- run options (same as the watch's Settings; changes on either show on both)
        fun switch(title: String, sub: String, checked: Boolean, onChange: (Boolean) -> Unit) =
            col.addView(RunUi.card(ctx).apply {
                addView(Switch(ctx).apply {
                    text = title; setTextColor(Color.WHITE); textSize = 15f
                    isChecked = checked
                    setOnCheckedChangeListener { _, on -> onChange(on) }
                })
                if (sub.isNotBlank()) addView(RunUi.text(ctx, sub, RunUi.MUTED, 12f))
            })
        if (on("run")) {
        switch("Use GPS for pace & distance", "Off = Stryd footpod (recommended)", RunSettings.source(this) == "gps") {
            RunSettings.setSource(ctx, if (it) "gps" else "stryd")
        }
        switch("Auto-pause", "Pauses when you stop, resumes when you run", RunSettings.bool(this, "autoPause")) { RunSettings.setBool(ctx, "autoPause", it) }
        switch("Record GPS map track", "With Stryd pace; uses more battery", RunSettings.bool(this, "track")) {
            RunSettings.setBool(ctx, "track", it)
        }
        switch("Chest strap (H10) with wrist backup", "Off = watch wrist sensor only", RunSettings.bool(this, "useStrap")) { RunSettings.setBool(ctx, "useStrap", it) }
        switch("Keep watch screen on in BeyondStride", "", RunSettings.bool(this, "keepOn")) { RunSettings.setBool(ctx, "keepOn", it) }
        switch("Bottom button: start · lap · double-press finish", "", RunSettings.bool(this, "bottomBtn")) { RunSettings.setBool(ctx, "bottomBtn", it) }

        // ---- watch text size (same setting as on the watch)
        col.addView(RunUi.card(this).apply {
            val p = getSharedPreferences("runsettings", 0)
            val k = p.getFloat("textScale", 1.25f)
            val opts = listOf(1f to "Normal", 1.25f to "Large", 1.5f to "Extra large")
            addView(RunUi.text(ctx, "Watch text size: " + (opts.minByOrNull { kotlin.math.abs(it.first - k) }?.second ?: "Large") + "  ›", RunUi.ACCENT, 15f, true))
            addView(RunUi.text(ctx, "Labels and small text on the watch (big run numbers stay sized to fit)", RunUi.MUTED, 12f))
            setOnClickListener {
                android.app.AlertDialog.Builder(ctx).setTitle("Watch text size").setItems(opts.map { it.second }.toTypedArray()) { _, i ->
                    p.edit().putFloat("textScale", opts[i].first).putLong("settingsAt", System.currentTimeMillis()).apply(); RunSettings.pushToWatch(ctx); render()
                }.show()
            }
        })

        // ---- easy-day heart-rate cap
        col.addView(RunUi.card(this).apply {
            val p = getSharedPreferences("runsettings", 0)
            val mode = p.getString("hrCap", "easy") ?: "easy"; val zone = p.getInt("hrCapZone", 2)
            val b = RunMath.hrBounds(RunSettings.hrMax(ctx), RunSettings.hrRest(ctx))
            val cap = if (zone in 1..4) b[zone] - 1 else RunSettings.hrMax(ctx).toInt()
            addView(RunUi.text(ctx, "Easy-day heart-rate cap: " + when (mode) { "off" -> "Off"; "all" -> "Easy days + free runs"; else -> "Easy days" } + "  ›", RunUi.ACCENT, 15f, true))
            addView(RunUi.text(ctx, "Buzz + \"ease up\" when you go over Zone $zone ($cap bpm) on easy runs, recovery runs, long runs " +
                "and the easy parts of workouts. No \"speed up\" nags on easy steps.", RunUi.MUTED, 12f))
            setOnClickListener {
                val opts = listOf("off" to "Off", "easy" to "Easy days (from your plan)", "all" to "Easy days + free runs")
                android.app.AlertDialog.Builder(ctx).setTitle("Easy-day heart-rate cap").setItems(opts.map { it.second }.toTypedArray()) { _, i ->
                    p.edit().putString("hrCap", opts[i].first).putLong("settingsAt", System.currentTimeMillis()).apply(); RunSettings.pushToWatch(ctx)
                    if (opts[i].first != "off") android.app.AlertDialog.Builder(ctx).setTitle("Stay at or below")
                        .setItems((1..3).map { z -> "Zone $z (under ${b[z] - 1} bpm)" }.toTypedArray()) { _, j ->
                            p.edit().putInt("hrCapZone", j + 1).putLong("settingsAt", System.currentTimeMillis()).apply(); RunSettings.pushToWatch(ctx); render()
                        }.setOnCancelListener { render() }.show()
                    else render()
                }.show()
            }
        })

        }
        // ---- audio prompts
        if (on("audio")) {
        col.addView(RunUi.text(this, "Spoken on the watch: through Bluetooth headphones when connected, otherwise the watch speaker.",
            RunUi.MUTED, 12f).apply { setPadding(dp(4), dp(6), dp(4), 0) })
        switch("Audio prompts", "", RunSettings.bool(this, "voice")) { RunSettings.setBool(ctx, "voice", it) }
        // 🔊 Test the voice on the watch (moved here from the watch's own audio settings, Dec 13 2026).
        col.addView(RunUi.button(this, "🔊 Test the voice on the watch", RunUi.CARD, Color.WHITE) {
            val app = applicationContext
            Thread { val n = try { val nodes = com.google.android.gms.tasks.Tasks.await(com.google.android.gms.wearable.Wearable.getNodeClient(app).connectedNodes)
                nodes.forEach { com.google.android.gms.tasks.Tasks.await(com.google.android.gms.wearable.Wearable.getMessageClient(app).sendMessage(it.id, "/voicetest", ByteArray(0))) }; nodes.size } catch (e: Exception) { 0 }
                runOnUiThread { Toast.makeText(app, if (n > 0) "Listen to the watch (or your headphones)…" else "The watch isn't connected right now", Toast.LENGTH_SHORT).show() } }.start()
        }.apply { layoutParams = android.widget.LinearLayout.LayoutParams(android.widget.LinearLayout.LayoutParams.MATCH_PARENT, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) } })
        switch("Each lap / mile", "Time, pace, heart rate, power", RunSettings.bool(this, "voiceLaps")) { RunSettings.setBool(ctx, "voiceLaps", it) }
        switch("Workout steps", "What's next, and step results", RunSettings.bool(this, "voiceSteps")) { RunSettings.setBool(ctx, "voiceSteps", it) }
        switch("Target alerts", "Speed up / ease off", RunSettings.bool(this, "voiceAlerts")) { RunSettings.setBool(ctx, "voiceAlerts", it) }
        switch("Mile alerts on easy (zone 2) days", "Each mile: time, pace and heart rate, during easy workouts from your plan", RunSettings.bool(this, "voiceMiles")) { RunSettings.setBool(ctx, "voiceMiles", it) }
        switch("Louder prompts", "Turns the volume up while speaking, then back", RunSettings.bool(this, "voiceBoost")) { RunSettings.setBool(ctx, "voiceBoost", it) }
        switch("Pause music while speaking", "Off = lower the music instead", getSharedPreferences("runsettings", 0).getString("voiceMusic", "duck") == "pause") {
            getSharedPreferences("runsettings", 0).edit().putString("voiceMusic", if (it) "pause" else "duck").putLong("settingsAt", System.currentTimeMillis()).apply()
            RunSettings.pushToWatch(ctx)
        }
        val everyOpts = listOf(0, 5, 10, 15, 20, 30)
        col.addView(RunUi.card(this).apply {
            val every = RunSettings.voiceEvery(ctx)
            addView(RunUi.text(ctx, "Time update every: " + (if (every == 0) "Off" else "$every minutes") + "  ›", RunUi.ACCENT, 15f, true))
            addView(RunUi.text(ctx, "Distance, time, average pace, heart rate", RunUi.MUTED, 12f))
            setOnClickListener {
                android.app.AlertDialog.Builder(ctx).setTitle("Time update every")
                    .setItems(everyOpts.map { if (it == 0) "Off" else "$it minutes" }.toTypedArray()) { _, i ->
                        RunSettings.setVoiceEvery(ctx, everyOpts[i]); render()
                    }.show()
            }
        })

        }
        // ---- zones
        if (on("zones")) {
        val maxHr = input("Max heart rate (bpm)", fmt(RunSettings.hrMax(this)), num)
        val restHr = input("Resting heart rate (bpm)", fmt(RunSettings.hrRest(this)), dec)
        val cp = input("Critical Power (W)", RunSettings.cp(this).toString(), num)
        val cal = input("Stryd calibration factor", String.format(java.util.Locale.US, "%.3f", RunSettings.cal(this)), dec)
        val preview = RunUi.text(this, "", RunUi.MUTED, 12f).apply { setPadding(dp(4), dp(8), 0, 0) }
        col.addView(preview)
        fun updatePreview() {
            val b = RunMath.hrBounds(maxHr.text.toString().toDoubleOrNull() ?: 185.0, restHr.text.toString().toDoubleOrNull() ?: 43.5)
            val p = RunMath.powerBounds(cp.text.toString().toIntOrNull() ?: 333)
            preview.text = "HR zones: " + (0..4).joinToString(" · ") { "Z${it + 1} ${b[it]}" + if (it == 4) "+" else "" } +
                "\nPower zones: " + (0..4).joinToString(" · ") { "Z${it + 1} ${p[it]}" + if (it == 4) "+ W" else "" }
        }
        updatePreview()
        listOf(maxHr, restHr, cp).forEach { it.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) = updatePreview()
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        }) }

        col.addView(RunUi.button(this, "🏁 Set CP from a race or time trial…", RunUi.CARD, android.graphics.Color.WHITE) {
            CpUpdate.pickRace(this@RunSettingsActivity) { cp.setText(RunSettings.cp(this@RunSettingsActivity).toString()) }
        }.apply { layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) } })
        col.addView(RunUi.button(this, "Save zones", RunUi.ACCENT) {
            val mh = maxHr.text.toString().toDoubleOrNull(); val rh = restHr.text.toString().toDoubleOrNull()
            val c = cp.text.toString().toIntOrNull(); val k = cal.text.toString().toDoubleOrNull()
            if (mh == null || rh == null || c == null || k == null || mh <= rh || k !in 0.8..1.2) {
                Toast.makeText(ctx, "Check the numbers (calibration is usually 0.95–1.05)", Toast.LENGTH_LONG).show(); return@button
            }
            RunSettings.save(ctx, mh, rh, c, k, RunSettings.ccUrl(ctx))
            Toast.makeText(ctx, "Saved — sent to your watch", Toast.LENGTH_SHORT).show()
        }.apply { layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(16) } })
        // What your sleep and runs suggest for resting HR and CP (moved here from Readiness, audit item 17).
        try { ZoneCards.add(this, col) { render() } } catch (e: Exception) { }
        }

        // ---- AI food search (Anthropic key, kept on this phone only)
        if (on("ai")) {
            val key = input("Anthropic API key", if (AiFood.hasKey(this)) "••••••••" + AiFood.key(this).takeLast(4) else "",
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, "sk-ant-…")
            col.addView(RunUi.text(this, "Turns on ✨ AI search and 🏷 Label photo in Add food (phone and watch). Use the same key as the Command Center " +
                "(console.anthropic.com → API keys). It stays on this phone: not in backups, not sent to the watch or the Command Center. Each search costs a fraction of a cent on your Anthropic account.",
                RunUi.MUTED, 12f).apply { setPadding(dp(4), dp(6), 0, 0) })
            col.addView(RunUi.button(this, "Save key", RunUi.ACCENT) {
                val k = key.text.toString().trim()
                if (k.startsWith("••")) { Toast.makeText(ctx, "Key unchanged", Toast.LENGTH_SHORT).show(); return@button }
                if (!k.startsWith("sk-")) { Toast.makeText(ctx, "That doesn't look like an Anthropic key (starts with sk-ant-)", Toast.LENGTH_LONG).show(); return@button }
                AiFood.setKey(ctx, k); Toast.makeText(ctx, "Saved", Toast.LENGTH_SHORT).show(); render()
            }.apply { layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(16) } })
            if (AiFood.hasKey(this)) col.addView(RunUi.button(this, "Remove key", RunUi.CARD, Color.WHITE) {
                AiFood.setKey(ctx, ""); Toast.makeText(ctx, "Removed", Toast.LENGTH_SHORT).show(); render()
            }.apply { layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) } })
        }

        // (Stryd account sign-in removed: Stryd only has runs after the pod's offline sync, which isn't used.
        //  The pod itself still pairs with the watch for pace, distance, power and cadence.)
        getSharedPreferences("strydcloud", 0).edit().clear().apply()   // forget any old Stryd login

        // ---- stand-alone & cloud copy
        if (on("standalone")) standalonePage(col)

        // ---- backup
        if (on("backup")) {
        col.addView(RunUi.card(this).apply {
            val at = Backup.lastAt(ctx)
            addView(RunUi.text(ctx, if (at == 0L) "No backup yet" else "Last backup: " +
                java.text.SimpleDateFormat("EEE, MMM d · h:mm a", java.util.Locale.getDefault()).format(java.util.Date(at)), Color.WHITE, 15f, true))
            Backup.lastInfo(ctx).takeIf { it.isNotBlank() }?.let { addView(RunUi.text(ctx, it, RunUi.MUTED, 12f)) }
            // 🔍 Check the newest nightly backup: reads every part, restores nothing (also weekly in the self-check).
            val chk = RunUi.text(ctx, getSharedPreferences("backupcheck", 0).let { p -> if (p.getLong("at", 0L) == 0L) "" else
                (if (p.getBoolean("ok", false)) "🔍 Last check " else "🔍 Last check found a problem · ") + java.text.SimpleDateFormat("MMM d, h:mm a", java.util.Locale.US).format(java.util.Date(p.getLong("at", 0L))) },
                RunUi.MUTED, 12f).apply { setPadding(0, dp(6), 0, 0) }
            addView(chk)
            addView(RunUi.button(ctx, "🔍 Check the newest backup", 0xFF374151.toInt(), Color.WHITE) {
                chk.text = "Checking… (reads the whole file, nothing is restored)"; val app = applicationContext
                Thread { val (ok, lines) = try { Backup.checkLatest(app) } catch (e: Exception) { false to listOf("❌ ${e.message}") }
                    runOnUiThread { chk.text = ""; android.app.AlertDialog.Builder(this@RunSettingsActivity).setTitle(if (ok) "✅ The newest backup is good" else "⚠️ The newest backup has a problem")
                        .setMessage(lines.joinToString("\n") + "\n\nNothing was restored or changed.").setPositiveButton("OK", null).show() } }.start()
            }.apply { layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) } })
            if (LifeTab.on(ctx)) addView(RunUi.text(ctx, CcEngine.lifeAt(ctx).let { at -> if (at == 0L || !CcEngine.lifeFile(ctx).exists()) "🌱 Life data: not saved yet" + (CcEngine.lifeLastTry(ctx).takeIf { it.isNotBlank() }?.let { " · last try $it" } ?: " — tap Back up now")
                else "🌱 Life data saved " + java.text.SimpleDateFormat("EEE, MMM d · h:mm a", java.util.Locale.getDefault()).format(java.util.Date(at)) + " · " + CcEngine.lifeInfo(ctx) }, 0xFF4ADE80.toInt(), 12f).apply { setPadding(0, dp(2), 0, 0) })
            addView(RunUi.text(ctx, "Runs, workouts & plan, courses, settings, zones, LiveTrack, morning checks, sleep, personal bests, your nutrition history (with food photos, favorites and notes), Activities and training plans, and the 🌱 Life tab (habits, journal, reviews, schedule, calendar, books with covers and documents, Bible studies, files) — in one file. Your AI keys are never included. " +
                "Save it to Google Drive so it's safe if the phone is lost.", RunUi.DIM, 12f).apply { setPadding(0, dp(6), 0, 0) })
            // 🗄 Your other apps in the same file (see AppsBackup).
            val appsLine = RunUi.text(ctx, "🗄 Your other apps: checking…", 0xFF93C5FD.toInt(), 12f).apply { setPadding(0, dp(6), 0, 0) }
            addView(appsLine)
            Thread {
                val st = try { AppsBackup.states(ctx) } catch (e: Exception) { emptyList() }
                val ready = st.count { it.supported && it.at > 0 }; val open = st.filter { it.supported && it.at == 0L }; val old = st.filter { !it.supported }
                val txt = "🗄 Your other apps: $ready of ${st.size} are in each backup" +
                    (if (open.isNotEmpty()) "\n   Open once to include: " + open.joinToString(", ") { it.app.name } else "") +
                    (if (old.isNotEmpty()) "\n   Update first (App updates in each app): " + old.joinToString(", ") { it.app.name } else "") +
                    "\n   The nightly backup in Downloads/BeyondStride has all of them. Files you save to Drive / OneDrive leave out Health Records — it stays on this phone." +
                    // ♻️ Restores: waiting for the app to be opened, and ones finished in the last week (Nov 29 2026).
                    (st.filter { it.restorePending }.takeIf { it.isNotEmpty() }?.let { l -> "\n⏳ Restore waiting — open " + l.joinToString(", ") { it.app.name } + " to finish" } ?: "") +
                    (st.filter { !it.restorePending && it.restoredAt > System.currentTimeMillis() - 7 * 86_400_000L }.takeIf { it.isNotEmpty() }?.let { l ->
                        "\n✅ Restored: " + l.joinToString(", ") { s -> s.app.name + " (" + java.text.SimpleDateFormat("MMM d, h:mm a", java.util.Locale.getDefault()).format(java.util.Date(s.restoredAt)) + ")" } } ?: "") +
                    (st.filter { !it.restorePending && (it.restored.startsWith("failed") || it.restored.startsWith("not a")) }.takeIf { it.isNotEmpty() }?.let { l -> "\n⚠️ Couldn't restore: " + l.joinToString(", ") { it.app.name } } ?: "")
                runOnUiThread { appsLine.text = txt }
            }.start()
            addView(RunUi.button(ctx, if (Backup.uri(ctx) == null) "Back up now…" else "Back up now", RunUi.ACCENT) { withLife {
                val u = Backup.uri(ctx)
                if (u == null) newBackup() else {
                    // Say what's happening: a 15+ MB file to Google Drive can take a minute (Nov 28 2026).
                    val prog = android.app.ProgressDialog(this@RunSettingsActivity).apply { setMessage("Backing up to your saved file…\nThis can take a minute on Google Drive. Keep this screen open."); setCancelable(false); show() }
                    Thread {
                        var err: String? = null
                        val r = try { "Backed up: " + Backup.write(ctx, u) } catch (e: Exception) { err = e.message ?: e.javaClass.simpleName; null }
                        runOnUiThread {
                            try { prog.dismiss() } catch (e: Exception) { }
                            if (r != null) { Toast.makeText(ctx, r, Toast.LENGTH_LONG).show(); render() }
                            else android.app.AlertDialog.Builder(this@RunSettingsActivity).setTitle("Couldn't update the saved backup file")
                                .setMessage("($err)\n\nThe file may have been moved, renamed or deleted, or Drive is offline. Pick where to save a new one?")
                                .setPositiveButton("Choose a file…") { _, _ -> newBackup() }.setNegativeButton("Not now", null).show()
                        }
                    }.start()
                }
            } }.apply { layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) } })
            // 📍 Where "Back up now" saves (Nov 28 2026).
            if (Backup.uri(ctx) != null) {
                val where = RunUi.text(ctx, "📍 Saves to: …", 0xFFFDE68A.toInt(), 12f).apply { setPadding(0, dp(6), 0, 0) }
                addView(where)
                Thread { val w = try { Backup.whereText(ctx) } catch (e: Exception) { null }; runOnUiThread { where.text = "📍 Back up now saves to: " + (w ?: "your saved file") } }.start()
            } else addView(RunUi.text(ctx, "📍 No saved backup file yet — Back up now asks where to put it (Google Drive is a good place).", 0xFFFDE68A.toInt(), 12f).apply { setPadding(0, dp(6), 0, 0) })
            if (Backup.uri(ctx) != null) addView(RunUi.button(ctx, "Back up to a new file…", RunUi.CARD, Color.WHITE) { newBackup() }
                .apply { layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) } })
            // ☁️ A separate copy, saved where you choose (Drive, OneDrive, a folder on the phone…) — Nov 28 2026: was a share sheet.
            addView(RunUi.button(ctx, "☁️ Save a copy to Drive / OneDrive…", RunUi.CARD, Color.WHITE) {
                @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/zip").putExtra(Intent.EXTRA_TITLE, Backup.fileName().replace("backup-", "copy-")), 83)
            }.apply { layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) } })
            ctx.getSharedPreferences("backup", 0).let { bp -> val at = bp.getLong("copyAt", 0L)
                addView(RunUi.text(ctx, if (at > 0L) "📍 Last copy saved: " + java.text.SimpleDateFormat("EEE, MMM d · h:mm a", java.util.Locale.getDefault()).format(java.util.Date(at)) + " → " + bp.getString("copyWhere", "") +
                    "\n   A separate copy (Back up now doesn't change it). You pick the place and name each time."
                    else "📍 Save a copy: you choose the place (Google Drive, OneDrive, a phone folder) and the name. It's separate from your saved backup file.", 0xFFFDE68A.toInt(), 12f).apply { setPadding(0, dp(6), 0, 0) }) }
            addView(RunUi.button(ctx, "Restore from a backup…", RunUi.CARD, Color.WHITE) {
                @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed")), 82)
            }.apply { layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) } })
        })
        switch("Update the backup after every run", "Keeps the saved backup file current automatically", Backup.auto(this)) { Backup.setAuto(ctx, it) }
        switch("🌙 Nightly backup", "A dated backup every night at 11:45 PM in Downloads › BeyondStride (last ${Backup.KEEP} days kept). Also refreshes your saved backup file.", Backup.dailyOn(this)) { Backup.setDailyOn(ctx, it) }
        if (Backup.dailyOn(this)) col.addView(RunUi.text(ctx, Backup.dailyLastAt(ctx).takeIf { it > 0 }?.let { "Last nightly backup: " +
            java.text.SimpleDateFormat("EEE, MMM d · h:mm a", java.util.Locale.getDefault()).format(java.util.Date(it)) + Backup.dailyInfo(ctx).let { i -> if (i.isNotBlank()) "\n$i" else "" } }
            ?: Backup.dailyInfo(ctx).ifBlank { "First nightly backup: tonight at 11:45 PM" }, RunUi.MUTED, 12f).apply { setPadding(dp(4), 0, 0, dp(6)) })
        // 🔔 Reminders (checked about once an hour; each one at most once).
        col.addView(RunUi.text(this, "🔔 Reminders", Color.WHITE, 15f, true).apply { setPadding(0, dp(14), 0, 0) })
        switch("⚖️ Weigh-in before a run", "15 minutes before your usual run time (" + java.time.LocalTime.of(Reminders.preTime(this) / 60, Reminders.preTime(this) % 60).format(java.time.format.DateTimeFormatter.ofPattern("h:mm a", java.util.Locale.US)) +
            "), on days with a planned run you haven't done yet — skipped if a pre-run weight is in", Reminders.preOn(this)) { Reminders.setPre(ctx, it) }
        col.addView(RunUi.text(this, "Usual run time: change ›", RunUi.ACCENT, 13f, true).apply { setPadding(dp(4), dp(2), 0, dp(6))
            setOnClickListener { val m = Reminders.preTime(ctx); android.app.TimePickerDialog(ctx, { _, h, mi -> Reminders.setPre(ctx, Reminders.preOn(ctx), h * 60 + mi); render() }, m / 60, m % 60, false).show() } })
        switch("⚖️ Weigh-in after a run", "5 minutes after a run is logged, a reminder to step on the scale (skipped if your Withings weight already came in)", Reminders.weighOn(this)) { Reminders.setWeighOn(ctx, it) }
        col.addView(RunUi.text(this, "Send everything to the watch now ›", RunUi.ACCENT, 13f, true).apply { setPadding(dp(4), 0, 0, dp(6))
            setOnClickListener { val app = applicationContext; Thread { try { TodayWeather.fetch(app); ActivityStore.watchSummary(app)?.let { io.github.michealsizemore1.beyondstride.NutritionStore.setActs(app, it) }
                io.github.michealsizemore1.beyondstride.NutritionStore.save(app, io.github.michealsizemore1.beyondstride.NutritionStore.days(app)) } catch (e: Exception) { } }.start()
                android.widget.Toast.makeText(ctx, "Sent — reopen BeyondStride on the watch", android.widget.Toast.LENGTH_LONG).show() } })
        Reminders.KINDS.forEach { (k, label) -> switch(label, when (k) {
            "prefuel" -> "5–9 pm the day before a long / hard workout: calories and carbs so far vs target"
            "rehydrate" -> "After a run with a post-run weight: how much more to drink"
            "shoes" -> "At 85% and 100% of a shoe's max miles"
            else -> "Sunday evening: miles vs goal, training load, food quality, streak" }, Reminders.on(this, k)) { Reminders.set(ctx, k, it) } }
        col.addView(RunUi.button(this, "Send all runs to the watch", RunUi.CARD, Color.WHITE) {
            Thread {
                val n = RunSettings.sendAllToWatch(ctx, force = true)
                runOnUiThread { Toast.makeText(ctx, if (n > 0) "Sending $n runs — they'll appear in the watch's History" else "Couldn't reach the watch", Toast.LENGTH_LONG).show() }
            }.start()
        }.apply { layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) } })
        }

        if (on("life")) {
            if (LifeTab.on(ctx)) col.addView(LifeSettings.card(this))
            else col.addView(RunUi.button(this, "Show the Life tab", RunUi.ACCENT) { LifeTab.setOn(ctx, true); render()
                android.widget.Toast.makeText(ctx, "Life tab is back", android.widget.Toast.LENGTH_SHORT).show() }
                .apply { layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) } })
            col.addView(RunUi.text(this, "The Life tab is the Command Center inside the app (phone only — never on the watch). Its data is in your Backup.", RunUi.DIM, 12f).apply { setPadding(dp(4), dp(10), 0, 0) })
            // Escape hatch, tucked at the bottom: hides the tab (nothing is deleted). Asks first, since a lot depends on it now.
            if (LifeTab.on(ctx)) col.addView(RunUi.text(this, "Hide the Life tab…", 0xFFF87171.toInt(), 13f, true).apply { setPadding(dp(4), dp(28), 0, dp(8))
                setOnClickListener {
                    android.app.AlertDialog.Builder(ctx).setTitle("Hide the Life tab?")
                        .setMessage("Nothing is deleted, and you can show it again here any time. While it's hidden:\n\n• the Life tab and the Today tab's Life section are gone\n• Wellness and its charts are hidden (resting HR goes back to Fitness)\n• the app stops syncing the Command Center with Chrome\n• your backup keeps the last Life copy but stops updating it\n\nCalendar reminders still come.")
                        .setPositiveButton("Hide it") { _, _ -> LifeTab.setOn(ctx, false); render(); android.widget.Toast.makeText(ctx, "Life tab hidden", android.widget.Toast.LENGTH_SHORT).show() }
                        .setNegativeButton("Keep it", null).show()
                } })
        }
        if (on("about")) {
        col.addView(RunUi.text(this, "Phone app " + packageManager.getPackageInfo(packageName, 0).versionName, RunUi.MUTED, 13f)
            .apply { setPadding(dp(4), dp(6), 0, 0) })
        val watchVer = RunUi.text(this, "Watch app: checking…", RunUi.MUTED, 13f).apply { setPadding(dp(4), dp(4), 0, 0) }
        col.addView(watchVer)
        Thread {
            val v = try {
                val items = com.google.android.gms.tasks.Tasks.await(com.google.android.gms.wearable.Wearable.getDataClient(ctx)
                    .getDataItems(android.net.Uri.parse("wear://*/watchinfo")))
                val found = items.map { com.google.android.gms.wearable.DataMapItem.fromDataItem(it).dataMap.getString("version") }.firstOrNull()
                items.release()
                found?.let { "Watch app $it" } ?: "Watch app: open Run on the watch once to show its build"
            } catch (e: Exception) { "Watch app: not connected" }
            runOnUiThread { watchVer.text = v }
        }.start()
        // ⬆️ App Updates card (from GitHub), styled like M&C Money's: status line and one button.
        val U = io.github.michealsizemore1.beyondstride.Updater
        val upStatus = RunUi.text(this, "", Color.WHITE, 15f).apply { setPadding(0, dp(8), 0, 0) }
        val upWhen = RunUi.text(this, "", RunUi.DIM, 11f).apply { setPadding(0, dp(8), 0, 0) }
        lateinit var upBtn: android.widget.TextView
        fun showUp() {
            val r = U.available(ctx)
            upStatus.text = if (r != null) "Build ${r.build} is ready (you're on build ${U.currentBuild(ctx)}). The watch shows its own update." else "You're up to date (build ${U.currentBuild(ctx)})."
            upBtn.text = if (r != null) "⬆ Install build ${r.build}" else "Check for updates"
            upBtn.background = RunUi.rounded(if (r != null) RunUi.ACCENT else 0xFF374151.toInt(), dp(14).toFloat())
            upBtn.setTextColor(if (r != null) Color.BLACK else Color.WHITE)
            upWhen.text = if (U.lastChecked(ctx) > 0) "Last checked " + android.text.format.DateUtils.getRelativeTimeSpanString(U.lastChecked(ctx)) else ""
        }
        upBtn = RunUi.button(this, "Check for updates", 0xFF374151.toInt(), Color.WHITE) {
            val r = U.available(ctx)
            if (r != null) U.start(this, r) { upStatus.text = it }
            else {
                upStatus.text = "Checking…"
                U.forceNext(ctx)
                Thread { U.check(ctx, false); runOnUiThread { showUp() } }.start()
            }
        }
        col.addView(RunUi.card(this).apply {
            addView(RunUi.text(ctx, "⬆️ App Updates", Color.WHITE, 18f, true))
            addView(upStatus)
            addView(upBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) })
            addView(upWhen)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(16) })
        showUp()
        }

        show(col)
    }

    /** 🎨 Seasonal theme picker (the old Command Center's themes, without "Original"). */
    private fun pickTheme() {
        val T = io.github.michealsizemore1.beyondstride.Theme
        val ids = listOf("") + T.PALETTES.map { it.id }
        val names = listOf("Off (usual colors)") + T.PALETTES.map { it.emoji + "  " + it.label }
        val cur = ids.indexOf(T.season?.id ?: "").coerceAtLeast(0)
        android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Theme")
            .setSingleChoiceItems(names.toTypedArray(), cur) { d, w -> d.dismiss(); Seasons.set(this, ids[w]); recreate() }
            .setNegativeButton("Cancel", null).show()
    }

    private fun toggleBg() {
        val T = io.github.michealsizemore1.beyondstride.Theme
        getSharedPreferences("runsettings", 0).edit().putString("bgStyle", if (T.light) "dark" else "light").putLong("settingsAt", System.currentTimeMillis()).apply()
        T.load(this, "runsettings"); RunSettings.pushToWatch(this); render()
    }

    private fun show(col: LinearLayout) = setContentView(RunUi.keepScroll(this, ScrollView(this).apply {
        setBackgroundColor(RunUi.BG)
        addView(col, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }))

    /** The list of setting groups: icon · name · current value · ›  (like Gear Tracker II). */
    private fun renderList(col: LinearLayout) {
        val ctx = this
        fun dp(v: Int) = RunUi.dp(ctx, v)
        val p = getSharedPreferences("runsettings", 0)
        fun onOff(b: Boolean) = if (b) "on" else "off"
        fun row(icon: String, title: String, value: String, onClick: () -> Unit) = col.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL
            background = RunUi.rounded(RunUi.CARD, dp(18).toFloat())
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) }
            addView(RunUi.text(ctx, icon, RunUi.ACCENT, 26f, true).apply { gravity = android.view.Gravity.CENTER }, LinearLayout.LayoutParams(dp(44), WRAP_CONTENT))
            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, dp(8), 0)
                addView(RunUi.text(ctx, title, Color.WHITE, 18f))
                if (value.isNotBlank()) addView(RunUi.text(ctx, value, 0xFF5FD38D.toInt(), 13f))
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(RunUi.text(ctx, "›", RunUi.MUTED, 28f))
            setOnClickListener { onClick() }
        })
        fun fmt(d: Double) = if (d % 1.0 == 0.0) d.toInt().toString() else d.toString()
        val screens = try { org.json.JSONArray(p.getString("screens", "[]")).length() } catch (e: Exception) { 0 }
        row("▦", "Watch data screens", if (screens > 0) "$screens screens" else "Choose what the watch shows") { startActivity(Intent(ctx, ScreensActivity::class.java)) }
        row("➤", "Run options", (if (RunSettings.source(ctx) == "gps") "GPS" else "Stryd") + " · auto-pause ${onOff(RunSettings.bool(ctx, "autoPause"))}" +
            " · HR cap " + when (p.getString("hrCap", "easy")) { "off" -> "off"; "all" -> "all runs"; else -> "easy days" }) { page = "run"; render() }
        row("♪", "Audio prompts", if (!RunSettings.bool(ctx, "voice")) "Off" else "On · mile alerts ${onOff(RunSettings.bool(ctx, "voiceMiles"))}" +
            (if (p.getString("voiceMusic", "duck") == "pause") " · pause music" else " · lower music")) { page = "audio"; render() }
        row("∿", "Zones & power", "Max ${fmt(RunSettings.hrMax(ctx))} · Rest ${fmt(RunSettings.hrRest(ctx))} · CP ${RunSettings.cp(ctx)} W") { page = "zones"; render() }
        row("◉", "LiveTrack", if (Live.db(ctx).isBlank()) "Not set up" else if (p.getBoolean("liveOn", false)) "On · ${Live.contacts(ctx).size} contact(s)" else "Off") {
            startActivity(Intent(ctx, LiveTrackActivity::class.java)) }
        row("🎙", "Thirty-One Miles podcast", if (!PodcastWeek.on(ctx)) "Off · tap to send your week to the podcast" else ("On · sends your week Saturday nights" +
            (PodcastWeek.lastAt(ctx).takeIf { it > 0 }?.let { " · last " + java.text.SimpleDateFormat("EEE MMM d", java.util.Locale.getDefault()).format(java.util.Date(it)) } ?: "") +
            PodcastWeek.lastError(ctx).let { if (it.isEmpty()) "" else " · $it" })) {
            // Buttons, not setItems: a dialog with a message hides its item list (Dec 24 2026, owner saw no options).
            android.app.AlertDialog.Builder(ctx).setTitle("🎙 Thirty-One Miles")
                .setMessage("Each Saturday night a training-only summary of your week (runs, plan, sleep, fueling, weight as a change only) goes to its own spot in your database for the weekly podcast. No blood pressure, health records or AI key." +
                    (if (PodcastWeek.on(ctx)) "\n\nIt's on." else "\n\nIt's off. Tap Turn on, then Send now, then Copy code."))
                .setPositiveButton(if (PodcastWeek.on(ctx)) "Turn off" else "Turn on") { _, _ ->
                    val turnOn = !PodcastWeek.on(ctx); PodcastWeek.setOn(ctx, turnOn); render()
                    android.widget.Toast.makeText(ctx, if (turnOn) "On ✓ Now tap the row again: Send now, then Copy code" else "Off", android.widget.Toast.LENGTH_LONG).show() }
                .setNeutralButton("Copy code") { _, _ ->
                    getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("podcast code", PodcastWeek.code(ctx)))
                    android.widget.Toast.makeText(ctx, "Code copied ✓", android.widget.Toast.LENGTH_LONG).show() }
                .setNegativeButton("Send now") { _, _ ->
                    android.widget.Toast.makeText(ctx, "Sending…", android.widget.Toast.LENGTH_SHORT).show()
                    Thread { val ok = PodcastWeek.send(applicationContext); runOnUiThread { android.widget.Toast.makeText(ctx, if (ok) "Sent ✓" else PodcastWeek.lastError(ctx).ifEmpty { "Couldn't send" }, android.widget.Toast.LENGTH_LONG).show(); if (!isFinishing) render() } }.start() }
                .show()
        }
        row("☁", "Stand-alone & cloud copy", CcStatus.line(ctx).first.removePrefix("Stand-alone · ").replaceFirstChar { it.uppercase() }) { page = "standalone"; render() }
        row("🔑", "AI key", if (AiFood.hasKey(ctx)) "Key saved · Ask AI, food search, label photos, plan adjust, reviews" else "Add your Anthropic key") { page = "ai"; render() }
        row("⇪", "Backup", Backup.lastAt(ctx).takeIf { it > 0 }?.let { "Last: " + java.text.SimpleDateFormat("MMM d, h:mm a", java.util.Locale.getDefault()).format(java.util.Date(it)) +
            (if (Backup.auto(ctx) && Backup.uri(ctx) != null) " · auto" else "") } ?: "Not set up") { page = "backup"; render() }
        row("🧰", "Tools", "Search everything · saved AI answers · files · full view") {
            startActivity(Intent(ctx, LifeActivity::class.java).putExtra("tools", true).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)) }
        row("🩺", "System health", SysHealth.problems(ctx).let { b -> if (b.isEmpty()) "Everything working · last sync, backups, background jobs" else "${b.size} need a look: " + b.joinToString(", ") { it.name } }) {
            startActivity(Intent(ctx, SystemHealthActivity::class.java)) }
        row("🕒", "Automatic updates", "When everything runs on its own, and when it last did") {
            startActivity(Intent(ctx, AutoUpdatesActivity::class.java)) }
        row("📓", "Life tab", if (LifeTab.on(ctx)) "Command Center settings, AI key, sync, storage" else "Hidden · tap to show it again") { page = "life"; render() }
        run { val L = io.github.michealsizemore1.beyondstride.AppLock
            row("🔒", "App lock", if (!L.available(ctx)) "Needs a screen lock on the phone (Settings → Lock screen)" else if (L.enabled(ctx)) "On · asks when you open the app after closing it, or after 5 minutes away · tap to turn off" + L.last(ctx).let { if (it.isEmpty()) "" else "\nLast: $it" } else "Off · tap to require fingerprint or screen lock") {
                L.setEnabled(ctx, !L.enabled(ctx)); render() } }
        row("ⓘ", "About", "Phone app " + packageManager.getPackageInfo(packageName, 0).versionName) { page = "about"; render() }
        run { val T = io.github.michealsizemore1.beyondstride.Theme; val S = T.season
            row(S?.emoji ?: "🎨", "Theme", if (S == null) "Off · tap for Halloween, Thanksgiving, Christmas, New Year's, Winter, Spring or 4th of July" else "${S.label} · on phone and watch · tap to change or turn off") { pickTheme() }
            if (S != null) row("✨", Seasons.effectName(S.id), if (T.effects) "On · tap to turn off (phone only)" else "Off · tap to turn on") { Seasons.setEffects(ctx, !T.effects); Seasons.apply(this@RunSettingsActivity); render() } }
        row("◐", "Background", if (io.github.michealsizemore1.beyondstride.Theme.light) "Lighter · tap for dark" else "Dark · tap for lighter") { toggleBg() }
        show(col)
    }

    private fun standalonePage(col: LinearLayout) {
        val ctx = this
        fun dp(v: Int) = RunUi.dp(ctx, v)
        fun lp(top: Int = 8) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(top) }
        col.addView(RunUi.card(this).apply {
            addView(RunUi.text(ctx, "BeyondStride is stand-alone", Color.WHITE, 15f, true))
                addView(RunUi.text(ctx, "Since " + java.text.SimpleDateFormat("EEE, MMM d, yyyy", java.util.Locale.getDefault()).format(java.util.Date(Standalone.since(ctx))) +
                    ". Nutrition, foods, Activities, training plans and settings are kept here and worked out here. The Command Center was left exactly as it was.", RunUi.MUTED, 12f).apply { setPadding(0, dp(4), 0, 0) })
        })
        // Cloud copy.
        col.addView(RunUi.text(this, "☁ Automatic cloud copy", Color.WHITE, 15f, true).apply { setPadding(0, dp(14), 0, 0) })
        col.addView(RunUi.card(this).apply {
            val ready = CloudCopy.ready(ctx); val at = CloudCopy.lastAt(ctx)
            addView(RunUi.text(ctx, when { !ready -> "Needs your Firebase database (set up in LiveTrack)"
                at <= 0 -> "No cloud copy yet"; else -> "Last copy: " + java.text.SimpleDateFormat("EEE, MMM d · h:mm a", java.util.Locale.getDefault()).format(java.util.Date(at)) }, Color.WHITE, 14f, true))
            CloudCopy.lastInfo(ctx).takeIf { it.isNotBlank() }?.let { addView(RunUi.text(ctx, it, RunUi.MUTED, 12f)) }
            CloudCopy.lastError(ctx).takeIf { it.isNotBlank() }?.let { addView(RunUi.text(ctx, "Last try didn't go through: $it — it retries automatically", 0xFFF2C94C.toInt(), 12f)) }
            addView(RunUi.text(ctx, "Kept in BeyondStride's own place in your Firebase database (not the Command Center's), updated a few minutes after anything changes. " +
                "Your Anthropic key is never included. On a new phone: set up the same database in LiveTrack, enter this code below, then Restore from cloud.", RunUi.DIM, 12f).apply { setPadding(0, dp(6), 0, 0) })
            addView(RunUi.text(ctx, "Cloud copy code: " + NutritionSync.key(ctx), RunUi.ACCENT, 13f, true).apply { setPadding(0, dp(8), 0, 0); setTextIsSelectable(true) })
            addView(RunUi.button(ctx, "Save this code (email, notes, Drive…)", RunUi.CARD, Color.WHITE) {
                val code = NutritionSync.key(ctx)
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "BeyondStride cloud copy code")
                    .putExtra(Intent.EXTRA_TEXT, "BeyondStride cloud copy code: $code\n\nTo restore on a new phone: set up the same Firebase database in LiveTrack, then Settings → Stand-alone & cloud copy → Use a code from another phone → Restore from cloud."), "Save the code"))
            }.apply { layoutParams = lp() })
            if (ready) addView(RunUi.button(ctx, "Copy to cloud now", RunUi.ACCENT) {
                Toast.makeText(ctx, "Copying…", Toast.LENGTH_SHORT).show()
                Thread { val ok = CloudCopy.sync(applicationContext, force = true); runOnUiThread { Toast.makeText(ctx, if (ok) "Cloud copy updated" else "Didn't go through: ${CloudCopy.lastError(ctx).ifEmpty { "some runs didn't upload" }} — it will retry", Toast.LENGTH_LONG).show(); render() } }.start()
            }.apply { layoutParams = lp(10) })
            if (ready) addView(RunUi.button(ctx, "Restore from cloud…", RunUi.CARD, Color.WHITE) {
                Thread {
                    val meta = CloudCopy.peek(applicationContext)
                    runOnUiThread {
                        if (meta == null) { Toast.makeText(ctx, "No cloud copy found for this code", Toast.LENGTH_LONG).show(); return@runOnUiThread }
                        android.app.AlertDialog.Builder(ctx).setTitle("Restore from cloud?")
                            .setMessage("Cloud copy from " + java.text.SimpleDateFormat("EEE, MMM d · h:mm a", java.util.Locale.getDefault()).format(java.util.Date(meta.optLong("at"))) + "\n" + meta.optString("info") +
                                "\n\nThis replaces BeyondStride's data on this phone with the cloud copy.")
                            .setPositiveButton("Restore") { _, _ -> Thread { val r = try { CloudCopy.restore(applicationContext) ?: "Couldn't read the cloud copy" } catch (e: Exception) { "Restore failed: ${e.message}" }
                                runOnUiThread { android.app.AlertDialog.Builder(ctx).setMessage(r).setPositiveButton("OK", null).show(); render() } }.start() }
                            .setNegativeButton("Cancel", null).show()
                    }
                }.start()
            }.apply { layoutParams = lp() })
            addView(RunUi.button(ctx, "Use a code from another phone…", RunUi.CARD, Color.WHITE) {
                val e = EditText(ctx).apply { hint = "Cloud copy code"; setText("") }
                android.app.AlertDialog.Builder(ctx).setTitle("Cloud copy code").setView(e).setPositiveButton("Use") { _, _ ->
                    val k = e.text.toString().trim().lowercase()
                    if (k.length < 16 || !k.all { it.isLetterOrDigit() }) Toast.makeText(ctx, "That doesn't look like a code", Toast.LENGTH_LONG).show()
                    else { getSharedPreferences("runsettings", 0).edit().putString("nutritionKey", k).apply(); Toast.makeText(ctx, "Code saved — now tap Restore from cloud", Toast.LENGTH_LONG).show(); render() }
                }.setNegativeButton("Cancel", null).show()
            }.apply { layoutParams = lp() })
        })
        // (📝 "Command Center Daily & Weekly Review" link removed Dec 13 2026, audit round 2: the website stopped reading BeyondStride data Nov 21.)
        // Smart scale (Health Connect).
        col.addView(RunUi.text(this, "⚖ Weight from your scale (Health Connect)", Color.WHITE, 15f, true).apply { setPadding(0, dp(14), 0, 0) })
        col.addView(RunUi.card(this).apply {
            addView(Switch(ctx).apply {
                text = "Fill in weights from the scale"; setTextColor(Color.WHITE); textSize = 15f
                isChecked = WeightImport.enabled(ctx)
                setOnCheckedChangeListener { _, v -> WeightImport.setEnabled(ctx, v)
                    if (v) Thread { val g = WeightImport.granted(applicationContext); runOnUiThread { if (!g) askHealth(WeightImport.PERMS) else syncWeights() } }.start() }
            })
            addView(RunUi.text(ctx, "Withings: in Health Mate, turn on Health Connect and allow Weight. The first weigh-in of the morning becomes your wake-up weight; " +
                "one within 2 hours after a run becomes post-run (for your sweat rate). A weight you type yourself is never replaced. Checks when you open the app and about every 15 minutes.", RunUi.MUTED, 12f))
            WeightImport.lastInfo(ctx).takeIf { it.isNotBlank() }?.let { addView(RunUi.text(ctx, it, RunUi.DIM, 12f).apply { setPadding(0, dp(4), 0, 0) }) }
            addView(RunUi.button(ctx, "Check the scale now", RunUi.CARD, Color.WHITE) {
                Thread { val g = WeightImport.granted(applicationContext); runOnUiThread { if (!g) askHealth(WeightImport.PERMS) else syncWeights() } }.start()
            }.apply { layoutParams = lp(10) })
        })
        // Blood pressure cuff (Health Connect).
        col.addView(RunUi.text(this, "🩺 Blood pressure (Health Connect)", Color.WHITE, 15f, true).apply { setPadding(0, dp(14), 0, 0) })
        col.addView(RunUi.card(this).apply {
            addView(Switch(ctx).apply {
                text = "Send blood pressure to the Command Center"; setTextColor(Color.WHITE); textSize = 15f
                isChecked = BpImport.enabled(ctx)
                setOnCheckedChangeListener { _, v -> BpImport.setEnabled(ctx, v)
                    if (v) Thread { val g = BpImport.granted(applicationContext); runOnUiThread { if (!g) askHealth(BpImport.PERMS) else syncBp() } }.start() }
            })
            addView(RunUi.text(ctx, "Your cuff's app (Withings, Omron Connect, Samsung Health…) must share Blood pressure with Health Connect. " +
                "All of the day's readings (up to 3 in a row) are averaged. It fills BP and Pulse in the Command Center's Wellness section (a value you typed there is never replaced). " +
                "Checks when you open the app and about every 15 minutes.", RunUi.MUTED, 12f))
            BpImport.lastInfo(ctx).takeIf { it.isNotBlank() }?.let { addView(RunUi.text(ctx, it, RunUi.DIM, 12f).apply { setPadding(0, dp(4), 0, 0) }) }
            if (BpImport.enabled(ctx)) addView(RunUi.button(ctx, "Check blood pressure now", RunUi.CARD, Color.WHITE) {
                Thread { val g = BpImport.granted(applicationContext); runOnUiThread { if (!g) askHealth(BpImport.PERMS) else syncBp() } }.start()
            }.apply { layoutParams = lp(10) })
        })
        // Health Connect import.
        col.addView(RunUi.text(this, "⤓ Import workouts from Health Connect", Color.WHITE, 15f, true).apply { setPadding(0, dp(14), 0, 0) })
        col.addView(RunUi.card(this).apply {
            addView(Switch(ctx).apply {
                text = "Add new workouts automatically"; setTextColor(Color.WHITE); textSize = 15f
                isChecked = ActivityImport.enabled(ctx)
                setOnCheckedChangeListener { _, v ->
                    ActivityImport.setEnabled(ctx, v)
                    if (v) Thread { val g = ActivityImport.granted(applicationContext); runOnUiThread { if (!g) askHealthConnect() } }.start()
                }
            })
            addView(RunUi.text(ctx, "Garmin, Strava, Samsung Health and others that write to Health Connect: each new workout (last 2 weeks) is added to Activities about once an hour. " +
                "BeyondStride's own runs and ones already in Activities are skipped. You can also import a CSV from the Activities tab.", RunUi.MUTED, 12f))
            ActivityImport.lastInfo(ctx).takeIf { it.isNotBlank() }?.let { addView(RunUi.text(ctx, it, RunUi.DIM, 12f).apply { setPadding(0, dp(4), 0, 0) }) }
            addView(RunUi.button(ctx, "Import now", RunUi.CARD, Color.WHITE) {
                Thread { if (!ActivityImport.granted(applicationContext)) { runOnUiThread { askHealthConnect() }; return@Thread }
                    val n = try { ActivityImport.fromHealthConnect(applicationContext) } catch (e: Exception) { 0 }
                    runOnUiThread { Toast.makeText(ctx, if (n > 0) "Added $n workout${if (n == 1) "" else "s"}" else if (!ActivityImport.granted(ctx)) "Allow BeyondStride to read workouts in Health Connect first" else "Nothing new", Toast.LENGTH_LONG).show(); render() } }.start()
            }.apply { layoutParams = lp(10) })
        })
    }

    private fun syncBp() {
        val app = applicationContext
        Toast.makeText(this, "Checking Health Connect…", Toast.LENGTH_SHORT).show()
        Thread { try { BpImport.sync(app, 14); DailySummary.publish(app, force = true) } catch (e: Exception) { }
            runOnUiThread { if (!isFinishing) { Toast.makeText(this, BpImport.lastInfo(app).substringAfter(" · ").ifBlank { "Done" }, Toast.LENGTH_LONG).show(); render() } } }.start()
    }
    /** A fresh copy of the 🌱 Life data first (so the backup has today's), then [go]. Waits at most a minute. */
    private fun withLife(go: () -> Unit) {
        if (!LifeTab.on(this)) { go(); return }
        var done = false
        val fin = { if (!done) { done = true; go() } }
        Toast.makeText(this, "Saving your Life data…", Toast.LENGTH_SHORT).show()
        CcEngine.exportLife(this, force = true) { msg -> runOnUiThread {
            if (msg.startsWith("error")) Toast.makeText(this, "Couldn't save the Life data ($msg) — backing up the rest", Toast.LENGTH_LONG).show()
            fin() } }
        android.os.Handler(mainLooper).postDelayed({ fin() }, 100_000L)
    }
    private fun syncWeights() {
        val app = applicationContext
        Thread { val n = try { WeightImport.sync(app, 7) } catch (e: Exception) { 0 }
            if (n > 0) try { DailySummary.publish(app, force = true) } catch (e: Exception) { }   // the Command Center's Weight fills in right away
            runOnUiThread { Toast.makeText(this, if (n > 0) "Filled $n weight${if (n == 1) "" else "s"} from the scale" else WeightImport.lastInfo(app).ifEmpty { "Nothing new from the scale" }, Toast.LENGTH_LONG).show(); render() } }.start()
    }
    private fun askHealth(p: Set<String>) {
        val code = if (p == BpImport.PERMS) 85 else 84
        if (android.os.Build.VERSION.SDK_INT >= 34) { requestPermissions(p.toTypedArray(), code); return }
        try { @Suppress("DEPRECATION") startActivityForResult(androidx.health.connect.client.PermissionController.createRequestPermissionResultContract().createIntent(this, p), code) }
        catch (e: Exception) { Toast.makeText(this, "Install or update Health Connect from the Play Store, then try again", Toast.LENGTH_LONG).show() }
    }

    /** Health Connect workout permissions: Android 14+ asks like any app permission; older phones open the Health Connect app. */
    private fun askHealthConnect() {
        val perms = ActivityImport.PERMS.toTypedArray()
        if (android.os.Build.VERSION.SDK_INT >= 34) { requestPermissions(perms, 83); return }
        try { @Suppress("DEPRECATION") startActivityForResult(androidx.health.connect.client.PermissionController.createRequestPermissionResultContract().createIntent(this, ActivityImport.PERMS), 83) }
        catch (e: Exception) { Toast.makeText(this, "Install or update Health Connect from the Play Store, then try again", Toast.LENGTH_LONG).show() }
    }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 85) { Thread { val g = BpImport.granted(applicationContext); runOnUiThread { if (g) syncBp() else Toast.makeText(this, "Blood pressure access wasn't allowed — turn it on in Settings → Apps → BeyondStride → Permissions → Health Connect", Toast.LENGTH_LONG).show() } }.start(); return }
        if (requestCode == 84) { if (WeightImport.granted(applicationContext)) syncWeights() else Toast.makeText(this, "Weight access wasn't allowed — turn it on in Settings → Apps → BeyondStride → Permissions → Health Connect", Toast.LENGTH_LONG).show(); return }
        if (requestCode != 83) return
        val app = applicationContext
        Thread { val g = ActivityImport.granted(app); val n = if (g) try { ActivityImport.fromHealthConnect(app) } catch (e: Exception) { 0 } else 0
            runOnUiThread { Toast.makeText(this, if (!g) "Workout access wasn't allowed — turn it on in Settings → Apps → BeyondStride → Permissions → Health Connect" else if (n > 0) "Allowed · added $n workout${if (n == 1) "" else "s"}" else "Allowed · nothing new to add", Toast.LENGTH_LONG).show(); render() } }.start()
    }

    private fun newBackup() {
        @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/zip").putExtra(Intent.EXTRA_TITLE, Backup.fileName()), 81)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        when (requestCode) {
            83 -> {
                Toast.makeText(this, "Saving the copy… (a minute on Drive)", Toast.LENGTH_LONG).show()
                withLife { Thread {
                    val r = try { "Copy saved: " + Backup.writeCopy(this, uri) } catch (e: Exception) { "Couldn't save the copy: ${e.message}" }
                    runOnUiThread { Toast.makeText(this, r, Toast.LENGTH_LONG).show(); render() }
                }.start() }
            }
            81 -> {
                Backup.remember(this, uri)
                Thread {
                    val r = try { "Backed up: " + Backup.write(this, uri) } catch (e: Exception) { "Backup failed: ${e.message}" }
                    runOnUiThread { Toast.makeText(this, r, Toast.LENGTH_LONG).show(); render() }
                }.start()
            }
            82 -> Thread {
                val meta = Backup.peek(this, uri)
                val apps = if (meta == null) emptyList() else Backup.peekApps(this, uri)
                runOnUiThread {
                    if (meta == null) { Toast.makeText(this, "That isn't a BeyondStride backup", Toast.LENGTH_LONG).show(); return@runOnUiThread }
                    val df = java.text.SimpleDateFormat("MMM d, yyyy h:mm a", java.util.Locale.getDefault())
                    val made = df.format(java.util.Date(meta.optLong("created")))
                    // 🗄 Pick what to restore (nothing ticked to start), so one lost app can come back without rolling back the rest.
                    val labels = listOf("🏃 BeyondStride — ${meta.optInt("runs")} runs, settings, plan, nutrition, Life tab") +
                        apps.map { "${it.second} · saved ${java.text.SimpleDateFormat("MMM d, h:mm a", java.util.Locale.getDefault()).format(java.util.Date(it.third))}" }
                    val on = BooleanArray(labels.size)
                    android.app.AlertDialog.Builder(this)
                        .setTitle("Restore from $made — what should come back?")
                        .setMultiChoiceItems(labels.toTypedArray(), on) { _, i, v -> on[i] = v }
                        .setPositiveButton("Next") { _, _ ->
                            val bs = on[0]; val pick = apps.filterIndexed { i, _ -> on[i + 1] }
                            if (!bs && pick.isEmpty()) { Toast.makeText(this, "Nothing picked — nothing was changed", Toast.LENGTH_LONG).show(); return@setPositiveButton }
                            val what = (if (bs) listOf("BeyondStride") else emptyList()) + pick.map { it.second }
                            android.app.AlertDialog.Builder(this)
                                .setTitle("Replace with the backup's copy?")
                                .setMessage("${what.joinToString(", ")} will be put back the way ${if (what.size == 1) "it was" else "they were"} on $made. Anything added since then in ${if (what.size == 1) "it" else "them"} is replaced. Everything else stays as it is." +
                                    (if (bs) "\n\nBeyondStride: runs and courses are added back; settings, zones, workouts and plan are replaced, and the watch gets them too." else "") +
                                    (if (pick.isNotEmpty()) "\n\nThen open ${if (pick.size == 1) pick[0].second else "each app"} once to finish (install ${if (pick.size == 1) "it" else "any missing one"} first from Apps → ⬆️ App updates)." else ""))
                                .setPositiveButton("Restore") { _, _ ->
                                    Thread {
                                        val r = try { Backup.restore(this, uri, bs = bs, apps = pick.map { it.first }.toSet()) } catch (e: Exception) { "Restore failed: ${e.message}" }
                                        runOnUiThread { Toast.makeText(this, r, Toast.LENGTH_LONG).show(); render() }
                                    }.start()
                                }
                                .setNegativeButton("Cancel", null).show()
                        }
                        .setNegativeButton("Cancel", null).show()
                }
            }.start()
        }
    }
}

