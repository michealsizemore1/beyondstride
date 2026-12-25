package io.github.michealsizemore1.beyondstride.run

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import io.github.michealsizemore1.beyondstride.R
import io.github.michealsizemore1.beyondstride.RunMath
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import com.google.android.gms.tasks.Tasks
import org.json.JSONObject
import java.io.File
import java.util.zip.GZIPInputStream

/** Runs received from the watch, stored as JSON in the phone app's private storage. */
object PhoneRuns {
    private fun dir(ctx: Context) = File(ctx.filesDir, "runs").apply { mkdirs() }
    private fun flags(ctx: Context) = ctx.getSharedPreferences("runflags", 0)

    fun save(ctx: Context, json: JSONObject): File =
        File(dir(ctx), "${json.optLong("start")}.json").apply { writeText(json.toString()); parsed.remove(path) }

    // 🔒 One lock per run (audit Dec 20 2026): a slow weather lookup read the run, waited on the network, then saved its old
    // copy over a trim or 📏 Fix distance made meanwhile. Changes that take time go through [update]; RunTrim holds the lock.
    private val locks = java.util.concurrent.ConcurrentHashMap<Long, Any>()
    fun lock(start: Long): Any = locks.getOrPut(start) { Any() }
    /** Read → change → save one run under its lock. [change] returns true when it changed something worth saving. */
    fun update(ctx: Context, start: Long, change: (JSONObject) -> Boolean): Boolean = synchronized(lock(start)) {
        val run = read(ctx, start) ?: return false
        if (change(run)) { save(ctx, run); true } else false
    }

    fun list(ctx: Context): List<File> =
        dir(ctx).listFiles { f -> f.name.endsWith(".json") }?.sortedByDescending { it.name }.orEmpty()

    fun file(ctx: Context, start: Long) = File(dir(ctx), "$start.json")
    /**
     * For scanning the list (Today, Fitness, insights…): runs that haven't changed are kept in memory instead of being
     * re-read and re-parsed on every screen (each run holds every GPS point and heartbeat). Treat the result as read-only;
     * to change a run use read(ctx, start), which always gives a fresh copy, then save().
     */
    fun read(f: File): JSONObject? {
        val stamp = f.lastModified() * 31 + f.length()
        parsed[f.path]?.let { (st, o) -> if (st == stamp) return o }
        val o = try { JSONObject(f.readText()) } catch (e: Exception) { null } ?: return null
        parsed[f.path] = stamp to o
        if (parsed.size > 300) parsed.keys.firstOrNull()?.let { parsed.remove(it) }
        return o
    }
    private val parsed = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, JSONObject>>()

    /**
     * ⚡ A light copy of a run for scans like the Fitness tab: everything except the per-second samples, GPS track, RR
     * intervals and logs (each full run can be megabytes), with its Zone 2, best efforts, best powers and decoupling
     * worked out once and saved. Kept on disk in runs_light/ (and in memory), rebuilt when the run or heart-rate settings
     * change. Read-only.
     */
    fun light(ctx: Context, f: File): JSONObject? {
        val hm = RunSettings.hrMax(ctx); val hr = RunSettings.hrRest(ctx)
        val stamp = "${f.lastModified()}.${f.length()}.$hm.$hr"
        lightMem[f.name]?.let { (st, o) -> if (st == stamp) return o }
        val lf = File(File(ctx.filesDir, "runs_light").apply { mkdirs() }, f.name)
        val disk = try { if (lf.exists()) JSONObject(lf.readText()).takeIf { it.optString("_src") == stamp } else null } catch (e: Exception) { null }
        val o = disk ?: try {
            val full = parsed[f.path]?.second ?: JSONObject(f.readText())
            val I = io.github.michealsizemore1.beyondstride.Insights
            // Copy everything but the heavy arrays (the old way serialised the whole run, samples and all, just to copy it).
            val l = JSONObject()
            for (k in full.keys()) { if (k in LIGHT_DROP) continue
                l.put(k, when (val v = full.opt(k)) { is JSONObject -> JSONObject(v.toString()); is org.json.JSONArray -> org.json.JSONArray(v.toString()); else -> v }) }
            if (l.optJSONObject("z2")?.has("pace") != true) I.zone2(full, hm, hr)?.let { z ->
                l.put("z2", JSONObject().put("pace", z.secPerMile).put("power", z.power).put("minutes", z.minutes).put("hr", z.hr)) }
            if (!l.has("bests")) l.put("bests", JSONObject().apply { I.bestEfforts(full).forEach { (k, v) -> put(k, v) } })
            if (!l.has("mmp")) l.put("mmp", JSONObject().apply { io.github.michealsizemore1.beyondstride.CriticalPower.bests(full).forEach { (k, v) -> put("$k", v) } })
            if (!l.has("decoupling")) io.github.michealsizemore1.beyondstride.Decoupling.of(full)?.let { l.put("decoupling", it.toJson()) }
            l.put("_src", stamp)
            try { lf.writeText(l.toString()) } catch (e: Exception) { }
            l
        } catch (e: Exception) { null } ?: return null
        lightMem[f.name] = stamp to o
        return o
    }
    /** The light copy only if it's already in memory and current (no disk work: safe on the main thread). */
    fun lightReady(ctx: Context, f: File): JSONObject? {
        val (st, o) = lightMem[f.name] ?: return null
        return o.takeIf { st == "${f.lastModified()}.${f.length()}.${RunSettings.hrMax(ctx)}.${RunSettings.hrRest(ctx)}" }
    }
    private val LIGHT_DROP = setOf("samples", "track", "rr", "strydLog", "liveLog")
    private val lightMem =java.util.concurrent.ConcurrentHashMap<String, Pair<String, JSONObject>>()
    fun read(ctx: Context, start: Long): JSONObject? = file(ctx, start).takeIf { it.exists() }?.let { try { JSONObject(it.readText()) } catch (e: Exception) { null } }

    /** Deletes the run here and tells the watch to delete its copy too. */
    fun deleteEverywhere(ctx: Context, start: Long) {
        delete(ctx, start)
        tellWatchDeleted(ctx, start)
    }
    /** Deleted here in the last 60 days (audit Dec 20 2026: the watch's resend of runs the phone lacks brought deleted runs back). */
    fun deletedRecently(ctx: Context, start: Long) = System.currentTimeMillis() - flags(ctx).getLong("del_$start", 0L) < 60L * 86_400_000L
    fun tellWatchDeleted(ctx: Context, start: Long) {
        val app = ctx.applicationContext
        Thread {
            try {
                val req = PutDataMapRequest.create("/deleted/$start").apply { dataMap.putLong("at", System.currentTimeMillis()) }
                    .asPutDataRequest().setUrgent()
                Tasks.await(Wearable.getDataClient(app).putDataItem(req))
            } catch (e: Exception) { }
        }.start()
    }

    fun delete(ctx: Context, start: Long) {
        file(ctx, start).delete()
        flags(ctx).edit().remove("cc_$start").putLong("del_$start", System.currentTimeMillis()).apply()
    }

    // Where each run has been sent.
    /** Sent: opened in the Command Center, or put in the cloud for it to pick up. */
    fun sentToCommandCenter(ctx: Context, start: Long) = flags(ctx).getBoolean("cc_$start", false) || flags(ctx).getBoolean("ccup_$start", false)
    fun setUploadedToCommandCenter(ctx: Context, start: Long) = flags(ctx).edit().putBoolean("ccup_$start", true).apply()
    fun setSentToCommandCenter(ctx: Context, start: Long) = flags(ctx).edit().putBoolean("cc_$start", true).apply()

    fun title(json: JSONObject): String {
        // Planned workout's name (e.g. "Easy Run 7 Miles"), same as in your plan.
        json.optJSONObject("workout")?.optString("name")?.takeIf { it.isNotBlank() && it != "Free run" }?.let { w ->
            json.optJSONObject("trail")?.optString("name")?.takeIf { it.isNotBlank() }?.let { return "$w · $it" }
            return w
        }
        json.optJSONObject("trail")?.optString("name")?.takeIf { it.isNotBlank() }?.let { return it }
        val h = java.util.Calendar.getInstance().apply { timeInMillis = json.optLong("start") }.get(java.util.Calendar.HOUR_OF_DAY)
        return when (h) { in 4..11 -> "Morning Run"; in 12..16 -> "Afternoon Run"; in 17..20 -> "Evening Run"; else -> "Night Run" }
    }

    fun shortLine(json: JSONObject) =
        "${RunMath.miles(json.optDouble("distance"))} mi · ${RunMath.clock(json.optInt("movingSeconds"))} · " +
            "${RunMath.paceFor(json.optInt("movingSeconds"), json.optDouble("distance"))} /mi"
}

/** Zone settings, kept on the phone and sent to the watch. */
object RunSettings {
    private fun p(ctx: Context) = ctx.getSharedPreferences("runsettings", 0)
    fun hrMax(ctx: Context) = p(ctx).getFloat("hrMax", 185f).toDouble()
    fun hrRest(ctx: Context) = p(ctx).getFloat("hrRest", 43.5f).toDouble()
    fun cp(ctx: Context) = p(ctx).getInt("cp", 333)
    fun cal(ctx: Context) = p(ctx).getFloat("cal", 1f).toDouble()
    fun ccUrl(ctx: Context) = p(ctx).getString("ccUrl", null)
        ?: "https://michealsizemore1.github.io/ChatGPT-The-Master-App/daily-planner.html"

    /** Watch data screens (layout + metric in each spot). */
    fun screens(ctx: Context): org.json.JSONArray = try {
        org.json.JSONArray(p(ctx).getString("screens", null) ?: "").takeIf { it.length() > 0 }
    } catch (e: Exception) { null } ?: io.github.michealsizemore1.beyondstride.RunFields.defaults()
    fun saveScreens(ctx: Context, a: org.json.JSONArray) {
        p(ctx).edit().putString("screens", a.toString()).putLong("settingsAt", System.currentTimeMillis()).apply(); pushToWatch(ctx)
    }

    fun save(ctx: Context, hrMax: Double, hrRest: Double, cp: Int, cal: Double, ccUrl: String) {
        p(ctx).edit().putFloat("hrMax", hrMax.toFloat()).putFloat("hrRest", hrRest.toFloat())
            .putInt("cp", cp).putFloat("cal", cal.toFloat()).putString("ccUrl", ccUrl)
            .putLong("settingsAt", System.currentTimeMillis()).apply()
        pushToWatch(ctx)
        // One set of zones — Activities / Fitness and the plan's TRAINING ZONES follow these numbers.
        val st = ActivityStore.settings(ctx)
        if (st.optDouble("maxHr", 0.0) != hrMax || st.optDouble("restHr", 0.0) != hrRest || st.optDouble("cp", 0.0) != cp.toDouble())
            ActivityStore.saveSettings(ctx, org.json.JSONObject().put("maxHr", hrMax).put("restHr", hrRest).put("cp", cp))
    }

    // Shared with the watch (same names): run options and audio prompts.
    fun bool(ctx: Context, key: String) = p(ctx).getBoolean(key, (io.github.michealsizemore1.beyondstride.SettingsSync.KEYS[key]?.second as? Boolean) ?: true)
    fun setBool(ctx: Context, key: String, v: Boolean) { p(ctx).edit().putBoolean(key, v).putLong("settingsAt", System.currentTimeMillis()).apply(); pushToWatch(ctx) }
    fun source(ctx: Context) = p(ctx).getString("source", "stryd") ?: "stryd"
    fun setSource(ctx: Context, v: String) { p(ctx).edit().putString("source", v).putLong("settingsAt", System.currentTimeMillis()).apply(); pushToWatch(ctx) }
    fun voiceEvery(ctx: Context) = p(ctx).getInt("voiceEvery", 0)
    fun setVoiceEvery(ctx: Context, v: Int) { p(ctx).edit().putInt("voiceEvery", v).putLong("settingsAt", System.currentTimeMillis()).apply(); pushToWatch(ctx) }

    /** Send the settings to the watch (it picks them up whenever it's connected). */
    fun pushToWatch(ctx: Context) {
        val app = ctx.applicationContext
        io.github.michealsizemore1.beyondstride.SettingsSync.push(app, "runsettings", "phone")
    }

    /**
     * Copies the phone's runs to the watch (after a restore, or a new watch app), so History, personal
     * bests and trends show there too. The watch keeps its own copy of any run it already has.
     */
    fun sendAllToWatch(ctx: Context, force: Boolean = false): Int {
        val app = ctx.applicationContext
        val sent = app.getSharedPreferences("torunsent", 0)
        var n = 0
        PhoneRuns.list(app).forEach { f: java.io.File ->
            val start = f.nameWithoutExtension
            if (!force && sent.getBoolean(start, false)) return@forEach
            try {
                val bytes = java.io.ByteArrayOutputStream().also { bo -> java.util.zip.GZIPOutputStream(bo).use { it.write(f.readBytes()) } }.toByteArray()
                val req = com.google.android.gms.wearable.PutDataMapRequest.create("/torun/$start").apply {
                    dataMap.putAsset("run", com.google.android.gms.wearable.Asset.createFromBytes(bytes))
                    dataMap.putLong("at", System.currentTimeMillis())
                }.asPutDataRequest().setUrgent()
                Tasks.await(Wearable.getDataClient(app).putDataItem(req))
                sent.edit().putBoolean(start, true).apply(); n++
            } catch (e: Exception) { }
        }
        return n
    }
}

/** Receives finished runs from the watch. */
class RunReceiverService : WearableListenerService() {
    /** Buttons tapped on the watch (Command Center, Stryd). */
    override fun onMessageReceived(event: com.google.android.gms.wearable.MessageEvent) {
        if (event.path.startsWith("/cmd/")) PhoneStatus.command(this, event.path, event.data)
        // LiveTrack text sent: tell the watch, so it doesn't text a second time.
        if (event.path.startsWith("/cmd/live") && Live.contacts(this).isNotEmpty() && Live.smsOn(this) &&
            checkSelfPermission(android.Manifest.permission.SEND_SMS) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            try { Wearable.getMessageClient(this).sendMessage(event.sourceNodeId, "/live/ack", event.path.toByteArray()) } catch (e: Exception) { }
        }
    }

    override fun onDataChanged(events: DataEventBuffer) {
        // Trail chosen on the watch.
        events.filter { it.type == DataEvent.TYPE_CHANGED && it.dataItem.uri.path == io.github.michealsizemore1.beyondstride.TrailSync.PATH }
            .forEach { io.github.michealsizemore1.beyondstride.TrailSync.apply(this, "phone", DataMapItem.fromDataItem(it.dataItem).dataMap) }
        // Course saved/removed on the watch.
        events.filter { it.type == DataEvent.TYPE_CHANGED && it.dataItem.uri.path?.startsWith(io.github.michealsizemore1.beyondstride.Courses.PREFIX) == true }
            .map { it.dataItem.freeze() }
            .forEach { io.github.michealsizemore1.beyondstride.Courses.apply(this, "phone", it.uri.path ?: "", DataMapItem.fromDataItem(it).dataMap) }
        // Morning check made on the watch (and sleep, kept in step).
        events.filter { it.type == DataEvent.TYPE_CHANGED && (it.dataItem.uri.path == io.github.michealsizemore1.beyondstride.ReadinessSync.CHECKS ||
                it.dataItem.uri.path == io.github.michealsizemore1.beyondstride.ReadinessSync.NIGHTS) }
            .forEach { io.github.michealsizemore1.beyondstride.ReadinessSync.apply(this, it.dataItem.uri.path ?: "", DataMapItem.fromDataItem(it.dataItem).dataMap) }
        // A morning check just came in: the morning report goes out now if the weigh-in is in, else in 15 minutes.
        if (events.any { it.type == DataEvent.TYPE_CHANGED && it.dataItem.uri.path == io.github.michealsizemore1.beyondstride.ReadinessSync.CHECKS }) {
            try { WeightImport.takeIf { it.enabled(this) }?.sync(this) } catch (e: Exception) { }
            Reminders.morningLater(this)
        }
        // The watch's own step count for today (the phone keeps the higher of it and Samsung Health's).
        events.filter { it.type == DataEvent.TYPE_CHANGED && it.dataItem.uri.path == "/steps" }.forEach { e ->
            val m = DataMapItem.fromDataItem(e.dataItem).dataMap
            if (DayStress.watchSteps(this, m.getString("date") ?: "", m.getLong("steps"), m.getLong("at"))) try { DailySummary.publish(this, force = true) } catch (x: Exception) { } }
        // 🩺 The watch app crashed (Dec 18 2026): keep the reason for System health.
        events.filter { it.type == DataEvent.TYPE_CHANGED && it.dataItem.uri.path == "/watchcrash" }.forEach { e ->
            val m = DataMapItem.fromDataItem(e.dataItem).dataMap
            getSharedPreferences("watchcrash", 0).edit().putLong("at", m.getLong("at")).putString("what", m.getString("what") ?: "")
                .putString("trace", m.getString("trace") ?: "").putBoolean("run", m.getBoolean("run")).putInt("sec", m.getInt("sec"))
                .putString("thread", m.getString("thread") ?: "").apply() }
        // Settings changed on the watch.
        events.filter { it.type == DataEvent.TYPE_CHANGED && it.dataItem.uri.path == io.github.michealsizemore1.beyondstride.SettingsSync.PATH }
            .forEach { io.github.michealsizemore1.beyondstride.SettingsSync.apply(this, "runsettings", "phone", DataMapItem.fromDataItem(it.dataItem).dataMap) }
        // 🧘 A meditation timed on the watch: into the Life tab's meditation log (date + minutes only).
        events.filter { it.type == DataEvent.TYPE_CHANGED && it.dataItem.uri.path?.startsWith("/medit/") == true }.forEach { e ->
            val m = DataMapItem.fromDataItem(e.dataItem).dataMap
            val mins = m.getInt("mins"); val date = m.getString("date") ?: ""
            if (mins > 0 && date.isNotEmpty()) CcEngine.queueMeditation(this, date, mins, m.getLong("ts")) }
        // A run deleted on the watch: delete the phone's copy too.
        events.filter { it.type == DataEvent.TYPE_CHANGED && it.dataItem.uri.path?.startsWith("/deleted/") == true }
            .forEach { e -> e.dataItem.uri.lastPathSegment?.toLongOrNull()?.let { PhoneRuns.delete(this, it); PhoneStatus.push(this) } }
        val items = events.filter { it.type == DataEvent.TYPE_CHANGED && it.dataItem.uri.path?.startsWith("/run/") == true }
            .map { it.dataItem.freeze() }
        items.forEach { item ->
            try {
                val map = DataMapItem.fromDataItem(item).dataMap
                val asset = map.getAsset("run") ?: return@forEach
                val input = Tasks.await(Wearable.getDataClient(this).getFdForAsset(asset)).inputStream
                val text = GZIPInputStream(input).use { it.readBytes().toString(Charsets.UTF_8) }
                val json = JSONObject(text)
                val isNew = !PhoneRuns.file(this, json.optLong("start")).exists()
                // A run deleted here that the watch sent again (it hadn't heard about the delete yet): ignore it and tell the
                // watch again to delete its copy (audit Dec 20 2026).
                if (isNew && PhoneRuns.deletedRecently(this, json.optLong("start"))) {
                    Tasks.await(Wearable.getDataClient(this).deleteDataItems(item.uri)); PhoneRuns.tellWatchDeleted(this, json.optLong("start")); return@forEach }
                // ✂️ A run trimmed here isn't replaced by the watch's untrimmed copy.
                val keepTrim = !isNew && !json.has("trimmed") && PhoneRuns.read(this, json.optLong("start"))?.has("trimmed") == true
                if (keepTrim) { Tasks.await(Wearable.getDataClient(this).deleteDataItems(item.uri)); return@forEach }
                PhoneRuns.save(this, json)
                Tasks.await(Wearable.getDataClient(this).deleteDataItems(item.uri))
                PhoneStatus.push(this)
                if (isNew) {
                    // Into Activities FIRST (Dec 20 2026, owner: a free run reached the phone but only showed as "Add 1"):
                    // the weather lookup, critical-power update and backup refresh used to run before it, and the system can
                    // stop this listener partway, leaving the run outside Activities. upload() fills the weather itself.
                    val sent = try { CommandCenter.upload(this, listOf(json.optLong("start"))) > 0 } catch (e: Exception) { false }
                    try { RunWeather.fill(this, json.optLong("start")) } catch (e: Exception) { }
                    try { CpUpdate.afterRun(this) } catch (e: Exception) { }
                    try { Backup.autoUpdate(this) } catch (e: Exception) { }
                    notifyRun(PhoneRuns.read(this, json.optLong("start")) ?: json, sent)
                    // ⚖️ Weigh-in reminder a few minutes after the run is logged (if it was today).
                    try { if (java.time.Instant.ofEpochMilli(json.optLong("start")).atZone(java.time.ZoneId.systemDefault()).toLocalDate() == java.time.LocalDate.now()) Reminders.afterRun(this) } catch (e: Exception) { }
                    // (Automatic Stryd lookups are off: Stryd only has runs after an offline sync, which isn't used.)
                }
            } catch (e: Exception) { android.util.Log.w("RunReceiver", "run sync failed", e) }
        }
    }

    private fun notifyRun(json: JSONObject, sentToCc: Boolean = false) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("runs", "Runs from watch", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(this, json.optLong("start").toInt(),
            Intent(this, RunDetailActivity::class.java).putExtra("start", json.optLong("start")),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = android.app.Notification.Builder(this, "runs")
            .setSmallIcon(R.drawable.ic_stat_run)
            .setContentTitle("${PhoneRuns.title(json)} saved")
            .setContentText(PhoneRuns.shortLine(json) + if (sentToCc) " · added to Activities" else "")
            .setContentIntent(open).setAutoCancel(true).build()
        try { nm.notify(json.optLong("start").toInt(), n) } catch (e: SecurityException) { }
    }
}
