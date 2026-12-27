package io.github.michealsizemore1.beyondstride.run

import android.content.Context
import android.net.Uri
import io.github.michealsizemore1.beyondstride.ReadinessSync
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Backup of everything BeyondStride keeps on the phone, as one .zip file the person picks a place for
 * (Google Drive, Downloads, …): runs, workouts & plan, saved courses, settings (zones, CP, LiveTrack…),
 * morning checks, sleep and personal bests. The watch gets its data back from the phone after a restore.
 * The same file will move everything into the stand-alone BeyondStride app.
 */
object Backup {
    const val VERSION = 2
    /** BeyondStride settings files. */
    private val PREFS = listOf("runsettings", "readiness", "runflags", "trailsel",
        // Nutrition (recent days, food photos & favorites), Activities, training plans, reminders — the Anthropic key is never included.
        "nutrition", "foodlib", "activities", "plans", "reminders", "foodlog", "activitiesUi", "standalone", "nutritionEngine", "hcimport", "nutHistory", "planadjust", "hcweight", "mynotes", "evening", "coach")
    /** Folders and files in the app's storage. */
    private val DIRS = listOf("runs", "courses", "life_archive")   // life_archive: old Life meal logs moved out of the page (LifeTrim)
    private val FILES = listOf("workout_library.json", "workout_plan.json", "nutrition_history.json")

    private fun meta(ctx: Context) = ctx.getSharedPreferences("backup", 0)
    fun uri(ctx: Context): Uri? = meta(ctx).getString("uri", null)?.let { Uri.parse(it) }
    fun lastAt(ctx: Context) = meta(ctx).getLong("at", 0L)
    fun lastInfo(ctx: Context) = meta(ctx).getString("info", "") ?: ""
    fun auto(ctx: Context) = meta(ctx).getBoolean("auto", true)
    fun setAuto(ctx: Context, on: Boolean) = meta(ctx).edit().putBoolean("auto", on).apply()
    fun fileName() = "BeyondStride-backup-" + java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date()) + ".zip"

    /** Where the saved backup file is, in words ("Google Drive · BeyondStride-backup-….zip"), or null. Call off the main thread. */
    fun whereText(ctx: Context): String? = uri(ctx)?.let { whereOf(ctx, it) }
    /** "Google Drive · name.zip" for any file you picked. Call off the main thread. */
    fun whereOf(ctx: Context, u: Uri): String {
        val name = try { ctx.contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } } catch (e: Exception) { null }
            ?: u.lastPathSegment?.substringAfterLast('/') ?: "backup file"
        val place = when {
            u.authority?.contains("com.google.android.apps.docs") == true -> "Google Drive"
            u.authority?.contains("skydrive") == true || u.authority?.contains("onedrive") == true -> "OneDrive"
            u.authority == "com.android.externalstorage.documents" -> "This phone · " + (try { android.provider.DocumentsContract.getDocumentId(u).substringAfter(':').substringBeforeLast('/', "") } catch (e: Exception) { "" }).ifEmpty { "storage" }
            u.authority?.contains("downloads") == true -> "This phone · Downloads"
            else -> u.authority ?: "your chosen place"
        }
        return "$place · $name"
    }

    /** A separate one-off copy to a file you picked (Save a copy…). Never Health Records. Returns a summary. */
    fun writeCopy(ctx: Context, u: Uri): String {
        val (runs, courses) = ctx.contentResolver.openOutputStream(u, "wt")!!.use { writeTo(ctx, it, apps = 1) }
        val where = try { whereOf(ctx, u) } catch (e: Exception) { "your chosen place" }
        meta(ctx).edit().putLong("copyAt", System.currentTimeMillis()).putString("copyWhere", where).apply()
        return info(ctx, runs, courses)
    }

    /** Remember the chosen file so later backups (and automatic ones) update it. */
    fun remember(ctx: Context, uri: Uri) {
        try {
            ctx.contentResolver.takePersistableUriPermission(uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        } catch (e: Exception) { }
        meta(ctx).edit().putString("uri", uri.toString()).apply()
    }

    private fun prefsJson(ctx: Context): JSONObject {
        val out = JSONObject()
        PREFS.forEach { name ->
            val o = JSONObject()
            ctx.getSharedPreferences(name, 0).all.forEach { (k, v) ->
                val t = when (v) { is Boolean -> "b"; is Int -> "i"; is Long -> "l"; is Float -> "f"; is String -> "s"; is Set<*> -> "set"; else -> return@forEach }
                o.put(k, JSONObject().put("t", t).put("v", if (v is Set<*>) JSONArray(v.toList()) else v))
            }
            out.put(name, o)
        }
        return out
    }

    /** Writes the backup zip to [os] (with or without the runs / courses folders). Returns (runs, courses). */
    /** [apps]: 0 = BeyondStride only, 1 = plus your other apps (not Health Records), 2 = plus all your apps (nightly file on this phone only). */
    fun writeTo(ctx: Context, os: java.io.OutputStream, dirs: Boolean = true, apps: Int = 0): Pair<Int, Int> {
        var runs = 0; var courses = 0; var appsN = 0
        ZipOutputStream(os.buffered()).use { z ->
            fun put(name: String, bytes: ByteArray) { z.putNextEntry(ZipEntry(name)); z.write(bytes); z.closeEntry() }
            if (dirs) DIRS.forEach { d ->
                File(ctx.filesDir, d).listFiles()?.filter { it.isFile }?.forEach { f ->
                    put("$d/${f.name}", f.readBytes()); if (d == "runs") runs++ else if (d == "courses") courses++
                }
            }
            FILES.forEach { n -> File(ctx.filesDir, n).takeIf { it.exists() }?.let { put(n, it.readBytes()) } }
            // 🌱 Life tab (the Command Center inside the app): its saved data and pictures/files — never the AI key. File backups only.
            if (dirs) CcEngine.lifeFile(ctx).takeIf { it.exists() }?.let { f -> z.putNextEntry(ZipEntry("life_backup.json")); f.inputStream().use { it.copyTo(z) }; z.closeEntry() }   // streamed: a big library never sits in memory
            put("prefs.json", prefsJson(ctx).toString().toByteArray())
            // 🗄 Your other apps (see AppsBackup).
            if (apps > 0) appsN = try { AppsBackup.copyInto(ctx, z, health = apps >= 2) } catch (e: Exception) { 0 }
            put("backup.json", JSONObject().put("app", "BeyondStride").put("version", VERSION)
                .put("created", System.currentTimeMillis()).put("runs", runs).put("courses", courses).put("apps", appsN).toString(2).toByteArray())
        }
        return runs to courses
    }
    fun info(ctx: Context, runs: Int, courses: Int) = (meta(ctx).getInt("appsN", 0).takeIf { it > 0 }?.let { "🗄 $it other apps · " } ?: "") + "$runs runs · $courses courses · ${ReadinessSync.checks(ctx).size} morning checks · ${NutriDay.historyCount(ctx) + io.github.michealsizemore1.beyondstride.NutritionStore.days(ctx).size} nutrition days · ${ActivityStore.list(ctx).size} activities" + (CcEngine.lifeInfo(ctx).takeIf { it.isNotBlank() && CcEngine.lifeFile(ctx).exists() }?.let { " · Life: $it" } ?: "")

    /** Writes the backup to [uri]. Returns a short summary ("42 runs · 3 courses"). */
    fun write(ctx: Context, uri: Uri): String {
        val (runs, courses) = ctx.contentResolver.openOutputStream(uri, "wt")!!.use { writeTo(ctx, it, apps = 1) }
        val info = info(ctx, runs, courses)
        meta(ctx).edit().putLong("at", System.currentTimeMillis()).putString("info", info).apply()
        return info
    }

    /** After a new run arrives: refresh the saved backup file (if the person turned that on). */
    fun autoUpdate(ctx: Context) {
        val u = uri(ctx) ?: return
        if (!auto(ctx)) return
        try { write(ctx, u) } catch (e: Exception) { meta(ctx).edit().putString("info", "Automatic backup failed — tap Back up now").apply() }
    }

    // ---------------------------------------------------------------- 🌙 nightly backups
    /** A dated backup every night (about 11:45 PM) in Downloads/BeyondStride — the last [KEEP] days are kept. */
    const val KEEP = 14
    const val FOLDER = "Download/BeyondStride/"
    fun dailyOn(ctx: Context) = meta(ctx).getBoolean("daily", true)
    fun setDailyOn(ctx: Context, on: Boolean) { meta(ctx).edit().putBoolean("daily", on).apply(); if (on) scheduleDaily(ctx) else try { androidx.work.WorkManager.getInstance(ctx).cancelUniqueWork("dailyBackup") } catch (e: Exception) { } }
    fun dailyLast(ctx: Context) = meta(ctx).getString("dailyDate", "") ?: ""
    fun dailyLastAt(ctx: Context) = meta(ctx).getLong("dailyAt", 0L)
    fun dailyInfo(ctx: Context) = meta(ctx).getString("dailyInfo", "") ?: ""

    /** Books tonight's backup (11:45 PM). Safe to call often — a waiting one is kept. */
    fun scheduleDaily(ctx: Context) {
        if (!dailyOn(ctx)) return
        // Zoned (audit N7): on a daylight-saving night the delay still lands at 11:45 PM local time.
        val now = java.time.ZonedDateTime.now(java.time.ZoneId.systemDefault())
        var at = now.toLocalDate().atTime(23, 45).atZone(now.zone)
        if (!at.isAfter(now)) at = at.plusDays(1)
        try { androidx.work.WorkManager.getInstance(ctx).enqueueUniqueWork("dailyBackup", androidx.work.ExistingWorkPolicy.KEEP,
            androidx.work.OneTimeWorkRequestBuilder<DailyWork>().setInitialDelay(java.time.Duration.between(now, at).toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS).build()) } catch (e: Exception) { }
    }
    class DailyWork(c: Context, w: androidx.work.WorkerParameters) : androidx.work.Worker(c, w) {
        override fun doWork(): Result {
            try { daily(applicationContext, force = true) } catch (e: Exception) { }
            return Result.success()   // tomorrow night's is booked by the hourly check once this one has finished
        }
    }

    /**
     * Makes tonight's backup when it's due: from 11:30 PM, or straight away if a night was missed (phone off).
     * Also refreshes your chosen backup file. Returns a summary, or null if nothing was due. Call off the main thread.
     */
    fun daily(ctx: Context, force: Boolean = false): String? {
        if (!dailyOn(ctx)) return null
        val today = java.time.LocalDate.now(); val t = java.time.LocalTime.now(); val last = dailyLast(ctx)
        val due = force || (last < today.toString() && t.hour * 60 + t.minute >= 23 * 60 + 30) || last < today.minusDays(1).toString()
        if (!due || (last == today.toString() && !force)) return null
        val name = "BeyondStride-daily-$today.zip"
        try { if (LifeTab.on(ctx)) CcEngine.refreshLifeQuietly(ctx) } catch (e: Exception) { }   // 💾 tonight's Life data, made from BeyondStride's copy
        val info = try {
            val (runs, courses) = writeDaily(ctx, name)
            info(ctx, runs, courses)
        } catch (e: Exception) { meta(ctx).edit().putString("dailyInfo", "Nightly backup failed: ${e.message}").apply(); return null }
        meta(ctx).edit().putString("dailyDate", today.toString()).putLong("dailyAt", System.currentTimeMillis()).putString("dailyInfo", info).apply()
        try { autoUpdate(ctx) } catch (e: Exception) { }
        return info
    }

    private fun writeDaily(ctx: Context, name: String): Pair<Int, Int> {
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            val cr = ctx.contentResolver; val col = android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI
            // Ours from earlier nights (newest first): replace tonight's, keep the last KEEP.
            val mine = ArrayList<Pair<Long, String>>()
            cr.query(col, arrayOf(android.provider.MediaStore.MediaColumns._ID, android.provider.MediaStore.MediaColumns.DISPLAY_NAME),
                "${android.provider.MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${android.provider.MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?",
                arrayOf(FOLDER, "BeyondStride-daily-%"), null)?.use { c -> while (c.moveToNext()) mine += c.getLong(0) to c.getString(1) }
            mine.filter { it.second == name }.forEach { try { cr.delete(android.content.ContentUris.withAppendedId(col, it.first), null, null) } catch (e: Exception) { } }
            val v = android.content.ContentValues().apply {
                put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name); put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/zip")
                put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, FOLDER); put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = cr.insert(col, v) ?: throw java.io.IOException("couldn't create the file")
            val r = try { cr.openOutputStream(uri, "w")!!.use { writeTo(ctx, it, apps = 2) } } catch (e: Exception) { cr.delete(uri, null, null); throw e }
            cr.update(uri, android.content.ContentValues().apply { put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            mine.filter { it.second != name }.sortedByDescending { it.second }.drop(KEEP - 1)
                .forEach { try { cr.delete(android.content.ContentUris.withAppendedId(col, it.first), null, null) } catch (e: Exception) { } }
            return r
        }
        val dir = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "backups").apply { mkdirs() }
        val r = File(dir, name).outputStream().use { writeTo(ctx, it, apps = 2) }
        dir.listFiles()?.filter { it.name.startsWith("BeyondStride-daily-") }?.sortedByDescending { it.name }?.drop(KEEP)?.forEach { it.delete() }
        return r
    }

    /**
     * 📋 The training plan's text in each nightly backup (newest first): ("Nightly backup Dec 9", text). Only reads.
     * Dec 11 2026: lets "↩ Earlier version" bring back a plan from before an AI change. Call off the main thread.
     */
    fun nightlyPlanTexts(ctx: Context, key: String): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        fun fromPrefs(p: JSONObject?): String? { val v = p?.optJSONObject("plans")?.optJSONObject("local")?.optString("v") ?: return null
            return try { JSONObject(v).optJSONObject(key)?.optString("text") } catch (e: Exception) { null } }
        fun label(name: String) = "Nightly backup " + (try { java.time.LocalDate.parse(name.removePrefix("BeyondStride-daily-").removeSuffix(".zip")).format(java.time.format.DateTimeFormatter.ofPattern("MMM d", java.util.Locale.US)) } catch (e: Exception) { name })
        fun readStream(ins: java.io.InputStream): String? { ZipInputStream(ins.buffered()).use { z -> var e = z.nextEntry
            while (e != null) { if (e.name == "prefs.json") return fromPrefs(JSONObject(z.readBytes().toString(Charsets.UTF_8))); e = z.nextEntry } }; return null }
        fun readFile(f: File): String? = try { java.util.zip.ZipFile(f).use { zf -> zf.getEntry("prefs.json")?.let { fromPrefs(JSONObject(zf.getInputStream(it).readBytes().toString(Charsets.UTF_8))) } } } catch (e: Exception) { null }
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            val cr = ctx.contentResolver; val col = android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI; val mine = ArrayList<Pair<Long, String>>()
            try { cr.query(col, arrayOf(android.provider.MediaStore.MediaColumns._ID, android.provider.MediaStore.MediaColumns.DISPLAY_NAME),
                "${android.provider.MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${android.provider.MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?",
                arrayOf(FOLDER, "BeyondStride-daily-%"), null)?.use { c -> while (c.moveToNext()) mine += c.getLong(0) to c.getString(1) } } catch (e: Exception) { }
            val dl = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
            mine.sortedByDescending { it.second }.forEach { (id, name) ->
                val t = File(dl, "BeyondStride/$name").takeIf { it.canRead() }?.let { readFile(it) }
                    ?: try { cr.openInputStream(android.content.ContentUris.withAppendedId(col, id))?.use { readStream(it) } } catch (e: Exception) { null }
                t?.takeIf { it.isNotBlank() }?.let { out += label(name) to it }
            }
        } else File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "backups").listFiles()?.filter { it.name.startsWith("BeyondStride-daily-") }?.sortedByDescending { it.name }
            ?.forEach { f -> readFile(f)?.takeIf { it.isNotBlank() }?.let { out += label(f.name) to it } }
        return out
    }

    /**
     * 🔍 Backup check (Dec 13 2026, owner): opens the newest nightly backup and reads every part without restoring anything —
     * settings (prefs.json), the Life tab (life_backup.json), runs, courses and the other apps — and compares with the phone.
     * Returns (all good, summary lines).
     */
    fun checkLatest(ctx: Context): Pair<Boolean, List<String>> {
        fun scan(ins: java.io.InputStream): MutableMap<String, Any> {
            val r = HashMap<String, Any>(); var runs = 0; var courses = 0; var apps = 0; val bad = ArrayList<String>()
            // Streams every entry through a small buffer (the zip's CRC check catches damage) instead of loading it:
            // big app copies and the Life file loaded whole ran the phone out of memory (Dec 24 2026, System health crashed).
            val buf = ByteArray(64 * 1024)
            fun drain(z: ZipInputStream): Pair<Long, Int> { var n = 0L; var first = -1
                while (true) { val k = z.read(buf); if (k < 0) break; if (first < 0 && k > 0) first = buf.indexOfFirst { !it.toInt().toChar().isWhitespace() }.let { i -> if (i >= 0) buf[i].toInt() else -1 }; n += k }
                return n to first }
            ZipInputStream(ins.buffered()).use { z -> var e = z.nextEntry
                while (e != null) { val n = e.name
                    try { when {
                        n == "prefs.json" -> { JSONObject(z.readBytes().toString(Charsets.UTF_8)); r["prefs"] = true }
                        n == "life_backup.json" -> { val (sz, f) = drain(z); if (f != '{'.code) throw Exception("not JSON"); r["life"] = sz.toInt() }
                        n.startsWith("runs/") -> { drain(z); runs++ }
                        n.startsWith("courses/") -> { drain(z); courses++ }
                        n.startsWith("apps/") && n.endsWith(".json") && n != "apps/index.json" -> { val (_, f) = drain(z); if (f != '{'.code) throw Exception("not JSON"); apps++ }
                        else -> drain(z)
                    } } catch (ex: Exception) { bad += n }
                    e = z.nextEntry } }
            r["runs"] = runs; r["courses"] = courses; r["apps"] = apps; r["bad"] = bad; return r
        }
        var name = ""; var res: MutableMap<String, Any>? = null
        try {
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                val cr = ctx.contentResolver; val col = android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI; val mine = ArrayList<Pair<Long, String>>()
                cr.query(col, arrayOf(android.provider.MediaStore.MediaColumns._ID, android.provider.MediaStore.MediaColumns.DISPLAY_NAME),
                    "${android.provider.MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${android.provider.MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?",
                    arrayOf(FOLDER, "BeyondStride-daily-%"), null)?.use { c -> while (c.moveToNext()) mine += c.getLong(0) to c.getString(1) }
                mine.maxByOrNull { it.second }?.let { (id, n) -> name = n
                    res = cr.openInputStream(android.content.ContentUris.withAppendedId(col, id))?.use { scan(it) } }
            } else File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "backups").listFiles()?.filter { it.name.startsWith("BeyondStride-daily-") }
                ?.maxByOrNull { it.name }?.let { f -> name = f.name; res = f.inputStream().use { scan(it) } }
        } catch (e: Exception) { return false to listOf("❌ Couldn't open the newest backup: ${e.message ?: e.javaClass.simpleName}") }
        val r = res ?: return false to listOf("❌ No nightly backup found in Downloads/BeyondStride")
        val lines = ArrayList<String>(); var ok = true
        lines += "📦 $name"
        val day = name.removePrefix("BeyondStride-daily-").removeSuffix(".zip")
        val age = try { java.time.temporal.ChronoUnit.DAYS.between(java.time.LocalDate.parse(day), java.time.LocalDate.now()) } catch (e: Exception) { -1 }
        if (age > 2) { ok = false; lines += "⚠️ It's $age days old — the nightly backup may have stopped" }
        if (r["prefs"] == true) lines += "✅ Settings, plan, nutrition and workouts" else { ok = false; lines += "❌ Settings file missing or unreadable" }
        (r["life"] as? Int)?.let { lines += "✅ Life tab (${it / 1024} KB)" } ?: run { ok = false; lines += "❌ Life tab copy missing or unreadable" }
        val runs = r["runs"] as Int; val phone = PhoneRuns.list(ctx).size
        if (runs >= phone - 2) lines += "✅ $runs runs (phone has $phone)" else { ok = false; lines += "⚠️ $runs runs in the backup, $phone on the phone" }
        lines += "✅ ${r["courses"]} courses · ${r["apps"]} other apps"
        @Suppress("UNCHECKED_CAST") (r["bad"] as List<String>).takeIf { it.isNotEmpty() }?.let { ok = false; lines += "❌ Unreadable: " + it.take(5).joinToString(", ") }
        ctx.getSharedPreferences("backupcheck", 0).edit().putLong("at", System.currentTimeMillis()).putBoolean("ok", ok).putString("lines", lines.joinToString("\n")).apply()
        return ok to lines
    }

    /** Reads a backup file without changing anything: what's in it. */
    fun peek(ctx: Context, uri: Uri): JSONObject? = try {
        ctx.contentResolver.openInputStream(uri)!!.use { ins ->
            ZipInputStream(ins.buffered()).use { z ->
                var e = z.nextEntry; var meta: JSONObject? = null
                while (e != null) { if (e.name == "backup.json") meta = JSONObject(z.readBytes().toString(Charsets.UTF_8)); e = z.nextEntry }
                meta
            }
        }
    } catch (e: Exception) { null }

    /**
     * Restores a backup: runs and courses are added (existing ones with the same name are replaced, others kept),
     * workouts/plan and settings are replaced. Then everything is sent to the watch.
     */
    fun restore(ctx: Context, uri: Uri, bs: Boolean = true, apps: Set<String>? = null): String = ctx.contentResolver.openInputStream(uri)!!.use { restoreFrom(ctx, it, bs = bs, apps = apps) }

    /** The other apps inside a backup file: (package, name, saved at). */
    fun peekApps(ctx: Context, uri: Uri): List<Triple<String, String, Long>> = try {
        ctx.contentResolver.openInputStream(uri)!!.use { ins -> ZipInputStream(ins.buffered()).use { z ->
            var e = z.nextEntry; var out = emptyList<Triple<String, String, Long>>()
            while (e != null) {
                if (e.name == "apps/index.json") { val a = JSONArray(z.readBytes().toString(Charsets.UTF_8))
                    out = (0 until a.length()).map { a.getJSONObject(it) }.map { Triple(it.optString("pkg"), it.optString("name"), it.optLong("at")) } }
                e = z.nextEntry
            }
            out
        } }
    } catch (e: Exception) { emptyList() }

    /** Restores from a backup zip stream (a file, or the cloud copy). */
    /** [bs] = put back BeyondStride's own data; [apps] = which other apps to send back (null = all in the file). */
    fun restoreFrom(ctx: Context, ins: java.io.InputStream, push: Boolean = true, bs: Boolean = true, apps: Set<String>? = null): String {
        var runs = 0; var courses = 0; val appsOk = mutableListOf<String>(); val appsMissed = mutableListOf<String>()
        var prefs: JSONObject? = null
        val base = ctx.filesDir.canonicalPath
        // Audit N8: the big entries (Life backup, other apps' copies) are streamed to temp files instead of held in memory,
        // and only handed over once the whole zip has been read — a cut-off file then sends nothing half-done to them.
        val tmpDir = File(ctx.cacheDir, "restore_tmp").apply { deleteRecursively(); mkdirs() }
        val appFiles = LinkedHashMap<String, File>(); var lifeTmp: File? = null; var listed: Set<String>? = null
        try {
        ZipInputStream(ins.buffered()).use { z ->
            var e = z.nextEntry
            while (e != null) {
                val name = e.name
                when {
                    !bs && !name.startsWith("apps/") -> { }   // only some apps picked: leave BeyondStride as it is
                    name == "prefs.json" -> prefs = JSONObject(z.readBytes().toString(Charsets.UTF_8))
                    name == "backup.json" -> { }
                    name == "apps/index.json" -> listed = try { JSONArray(z.readBytes().toString(Charsets.UTF_8)).let { a ->
                        (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("pkg")?.takeIf { p -> p.isNotEmpty() } }.toSet() } } catch (x: Exception) { null }
                    // 🗄 Your other apps: each gets its copy back (put back the next time it opens).
                    name.startsWith("apps/") && name.endsWith(".json") && !name.contains("..") -> {
                        val pkg = name.removePrefix("apps/").removeSuffix(".json")
                        if (!AppsBackup.known(pkg)) { }   // audit fix #6: never a package that isn't in AppsBackup.APPS
                        else if (apps != null && pkg !in apps) { }
                        else { val f = File(tmpDir, "app${appFiles.size}.json"); f.outputStream().use { z.copyTo(it) }; appFiles[pkg] = f }
                    }
                    name == "life_backup.json" -> { val f = File(tmpDir, "life.json"); f.outputStream().use { z.copyTo(it) }; lifeTmp = f }
                    (DIRS.any { name.startsWith("$it/") } || name in FILES) && !name.contains("..") -> {
                        val f = File(ctx.filesDir, name)
                        if (f.canonicalPath.startsWith(base)) {
                            val bytes = z.readBytes()
                            f.parentFile?.mkdirs(); f.writeBytes(bytes)
                            if (name.startsWith("runs/")) runs++ else if (name.startsWith("courses/")) courses++
                        }
                    }
                }
                e = z.nextEntry
            }
        }
        // The whole file was read: now the Life backup and the other apps' copies.
        lifeTmp?.let { f -> val dst = CcEngine.lifeFile(ctx); if (!f.renameTo(dst)) f.copyTo(dst, overwrite = true); CcEngine.markLifeRestorePending(ctx) }
        val inIndex = listed
        appFiles.forEach { (pkg, f) ->
            if (inIndex != null && pkg !in inIndex) return@forEach   // only apps the backup's own list says went in whole
            if (AppsBackup.restore(ctx, pkg, f)) appsOk += AppsBackup.nameOf(pkg) else appsMissed += AppsBackup.nameOf(pkg)
        }
        } finally { try { tmpDir.deleteRecursively() } catch (x: Exception) { } }
        if (bs) NutriDay.forget()
        prefs?.let { all ->
            PREFS.forEach { name ->
                val o = all.optJSONObject(name) ?: return@forEach
                val ed = ctx.getSharedPreferences(name, 0).edit()
                o.keys().forEach { k ->
                    // Sync bookkeeping is left out, so the restored settings count as new and reach the watch.
                    if (k.startsWith("at_") || k.startsWith("syn_")) return@forEach
                    val x = o.getJSONObject(k)
                    when (x.getString("t")) {
                        "b" -> ed.putBoolean(k, x.getBoolean("v"))
                        "i" -> ed.putInt(k, x.getInt("v"))
                        "l" -> ed.putLong(k, x.getLong("v"))
                        "f" -> ed.putFloat(k, x.getDouble("v").toFloat())
                        "s" -> ed.putString(k, x.getString("v"))
                        "set" -> ed.putStringSet(k, x.getJSONArray("v").let { a -> (0 until a.length()).map { a.getString(it) }.toSet() })
                    }
                }
                if (name == "runsettings") {
                    ctx.getSharedPreferences(name, 0).all.keys.filter { it.startsWith("at_") || it.startsWith("syn_") }.forEach { ed.remove(it) }
                    ed.putLong("settingsAt", System.currentTimeMillis())
                }
                ed.commit()
            }
        }
        if (push && bs) pushAll(ctx)
        return (if (bs) "$runs runs · $courses courses restored" else "Restored") +
            (if (appsOk.isNotEmpty()) " · ${appsOk.size} other apps sent back (open each once to finish)" else "") +
            (if (appsMissed.isNotEmpty()) " · not restored (install or update first): ${appsMissed.joinToString(", ")}" else "")
    }

    /** Sends it all to the watch. */
    fun pushAll(ctx: Context) {
        RunSettings.pushToWatch(ctx)
        WorkoutStore.pushToWatch(ctx)
        io.github.michealsizemore1.beyondstride.Courses.list(ctx).forEach { io.github.michealsizemore1.beyondstride.Courses.save(ctx, it, "phone") }
        ReadinessSync.pushAll(ctx)
        RunSettings.sendAllToWatch(ctx, force = true)
    }
}
