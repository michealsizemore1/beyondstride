package io.github.michealsizemore1.beyondstride.run

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 🗄 All-apps backup (Nov 28 2026): your other apps (M&C Money, Pet Care, Yahtzee, …) each keep a snapshot of their saved
 * data that only BeyondStride can read (their AllBackupProvider checks BeyondStride's signing certificate). The nightly
 * backup puts a copy of each one inside the same file, as apps/<package>.json, and restoring that file sends each app its
 * copy back (the app puts it back the next time it opens).
 *
 * Health Records goes only into the nightly backup on this phone — never into a file you save to Drive / OneDrive.
 */
object AppsBackup {
    data class App(val pkg: String, val name: String, val health: Boolean = false)
    val APPS = listOf(
        App("com.sizemore.mcmoney", "M&C Money"), App("com.sizemore.retirement", "Retirement Planner"), App("com.sizemore.msiz", "MSIZ Terminal"),
        App("com.sizemore.ebay", "MCS Treasures"), App("com.sizemore.spanish", "Luma Spanish"), App("com.sizemore.health", "Health Records", true),
        App("com.sizemore.upkeep", "Vehicle Upkeep"), App("com.sizemore.benefits", "Family Hub"), App("com.sizemore.range", "Range Log"),
        App("com.sizemore.pets", "Pet Care"), App("com.sizemore.cookbook", "Cindy's Cookbook"), App("com.sizemore.books", "Cindy's Books"),
        App("com.sizemore.records", "Cindy's Records"), App("com.sizemore.whodunit", "Whodunit"),
        App("com.sizemore.yahtzee", "Yahtzee"), App("com.sizemore.minigolf", "Mini Golf"), App("com.sizemore.racing", "Road Racer"), App("com.sizemore.frostbite", "Frostbite Rally"), App("com.sizemore.pacificace", "Pacific Ace"), App("com.sizemore.throttle", "Throttle Ridge"), App("com.sizemore.hopper", "Highway Hopper"), App("com.sizemore.strike", "Silent Strike"), App("com.sizemore.skypacer", "Sky Pacer"), App("com.sizemore.strength", "Stride Strength"), App("com.sizemore.spin", "Stride Spin"), App("com.sizemore.droneacademy", "Drone Academy"), App("com.sizemore.stickschool", "Stick School"), App("com.sizemore.guitar", "Six Strings"), App("com.sizemore.hiddenword", "Hidden Word"), App("com.sizemore.chronicle", "Chronicle"), App("com.sizemore.bookshelf", "Bookshelf"), App("com.sizemore.encore", "Encore"), App("com.sizemore.premiere", "Premiere"), App("com.sizemore.trivia", "Trivia Wheel"), App("com.sizemore.bibletrivia", "Bible Trivia Wheel"), App("com.sizemore.runstudio", "Run Studio"), App("com.sizemore.resolutions", "New Years Resolutions"), App("com.sizemore.words", "Word Puzzles"), App("com.sizemore.top25", "Saturday Top 25"),
        App("com.sizemore.thew", "The W"), App("com.sizemore.nfl", "NFL Gameday"), App("com.sizemore.nhl", "NHL Faceoff"),
        App("com.sizemore.trackfield", "Track & Field"), App("com.sizemore.xc", "Cross Country"), App("com.sizemore.ncaatf", "NCAA Track & Field"))

    private fun uri(pkg: String, path: String) = Uri.parse("content://$pkg.allbackup/$path")
    fun installed(ctx: Context, pkg: String) = try { ctx.packageManager.getPackageInfo(pkg, 0); true } catch (e: Exception) { false }
    /** The app's version has the backup hook (older versions need an update from App updates). */
    /** Audit fix #6 (Dec 7 2026): only a package signed with the Sizemore key whose allbackup provider is its own counts. */
    fun supported(ctx: Context, pkg: String) = try { ctx.packageManager.resolveContentProvider("$pkg.allbackup", 0) != null && SizemoreSig.trusted(ctx, pkg, "$pkg.allbackup") } catch (e: Exception) { false }
    /** One of the apps in [APPS] (restore never sends data to a package that isn't on the list). */
    fun known(pkg: String) = APPS.any { it.pkg == pkg }

    data class State(val app: App, val supported: Boolean, val at: Long, val bytes: Long, val info: String, val restorePending: Boolean, val restored: String, val restoredAt: Long = 0L)

    /** Every installed app and how its backup copy looks. Call off the main thread. */
    fun states(ctx: Context): List<State> = APPS.filter { installed(ctx, it.pkg) }.map { a ->
        if (!supported(ctx, a.pkg)) return@map State(a, false, 0L, 0L, "", false, "")
        try {
            ctx.contentResolver.query(uri(a.pkg, "info"), null, null, null, null)?.use { c ->
                if (c.moveToFirst()) State(a, true, c.getLong(0), c.getLong(1), c.getString(2) ?: "", c.getInt(3) == 1, c.getString(5) ?: "", c.getLong(4)) else null
            } ?: State(a, true, 0L, 0L, "", false, "")
        } catch (e: Exception) { State(a, true, 0L, 0L, "", false, "") }
    }

    /** Opens an app's snapshot to read (null if it has none yet). Call off the main thread. */
    fun open(ctx: Context, pkg: String): java.io.InputStream? = if (!supported(ctx, pkg)) null else try { ctx.contentResolver.openInputStream(uri(pkg, "snapshot")) } catch (e: Exception) { null }

    /** Adds each app's snapshot to the backup zip ([health] = include Health Records). Returns how many apps went in. */
    fun copyInto(ctx: Context, z: ZipOutputStream, health: Boolean): Int {
        val index = JSONArray(); var n = 0
        // Audit N8: each snapshot is read whole into a temp file and checked first, so a provider stream that fails
        // halfway can't leave a cut-off apps/<pkg>.json in the zip (that app is just left out, as if it had no copy).
        val tmp = File(ctx.cacheDir, "appsnap.tmp")
        states(ctx).filter { it.supported && it.at > 0L && (health || !it.app.health) }.forEach { s ->
            val ins = open(ctx, s.app.pkg) ?: return@forEach
            try {
                ins.use { i -> tmp.outputStream().use { i.copyTo(it) } }
                if (!completeJson(tmp)) return@forEach
                z.putNextEntry(ZipEntry("apps/${s.app.pkg}.json")); tmp.inputStream().use { it.copyTo(z) }; z.closeEntry()
                index.put(JSONObject().put("pkg", s.app.pkg).put("name", s.app.name).put("at", s.at).put("bytes", s.bytes).put("info", s.info)); n++
            } catch (e: Exception) { try { z.closeEntry() } catch (x: Exception) { } }
            finally { tmp.delete() }
        }
        z.putNextEntry(ZipEntry("apps/index.json")); z.write(index.toString(2).toByteArray()); z.closeEntry()
        ctx.getSharedPreferences("backup", 0).edit().putInt("appsN", n).apply(); SysHealth.mark(ctx, "appsbackup")
        return n
    }

    fun nameOf(pkg: String) = APPS.firstOrNull { it.pkg == pkg }?.name ?: pkg

    /** Sends one app its copy back; it's put back the next time that app opens. False if the app is missing or too old. */
    fun restore(ctx: Context, pkg: String, bytes: ByteArray): Boolean = restore(ctx, pkg) { it.write(bytes) }
    /** The same, streamed from a file (big snapshots with photos aren't held in memory). */
    fun restore(ctx: Context, pkg: String, src: File): Boolean = restore(ctx, pkg) { out -> src.inputStream().use { it.copyTo(out) } }
    private fun restore(ctx: Context, pkg: String, write: (java.io.OutputStream) -> Unit): Boolean {
        if (!known(pkg) || !installed(ctx, pkg) || !supported(ctx, pkg)) return false
        return try {
            ctx.contentResolver.openOutputStream(uri(pkg, "restore"), "w")!!.use { write(it) }
            ctx.contentResolver.call(uri(pkg, ""), "restoreReady", null, null)?.getBoolean("ok") == true
        } catch (e: Exception) { false }
    }

    /** The file is one whole JSON object or array: brackets balance (outside strings) and nothing is cut off. Streams the file. */
    fun completeJson(f: File): Boolean = try {
        var depth = 0; var started = false; var inStr = false; var esc = false; var closed = false; var ok = true
        f.inputStream().buffered().use { ins ->
            while (ok) {
                val b = ins.read(); if (b < 0) break
                val c = b.toChar()
                if (closed) { if (!c.isWhitespace()) ok = false; continue }
                if (inStr) { if (esc) esc = false else if (c == '\\') esc = true else if (c == '"') inStr = false; continue }
                when (c) {
                    '"' -> inStr = true
                    '{', '[' -> { depth++; started = true }
                    '}', ']' -> { depth--; if (depth < 0) ok = false else if (depth == 0) closed = true }
                    else -> if (!started && !c.isWhitespace()) ok = false
                }
            }
        }
        ok && started && closed && !inStr
    } catch (e: Exception) { false }
}
