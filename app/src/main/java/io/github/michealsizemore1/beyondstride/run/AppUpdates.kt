package io.github.michealsizemore1.beyondstride.run

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * ⬆️ Update all my apps (Nov 28 2026): one check for every Sizemore app's newest release on GitHub, compared with the version
 * on this phone, and an "Update" that downloads it and hands it to Android's installer (one tap to confirm per app).
 * Also the way out when an app's own App updates can't install (the small apps hit a size check that was too strict).
 */
object AppUpdates {
    data class Rel(val pkg: String, val name: String, val prefix: String, val asset: String)
    val LIST = listOf(
        Rel("com.sizemore.mcmoney", "M&C Money", "money-app-", "MC-Money.apk"), Rel("com.sizemore.retirement", "Retirement Planner", "retirement-app-", "Retirement-Planner.apk"),
        Rel("com.sizemore.msiz", "MSIZ Terminal", "msiz-app-", "MSIZ-Terminal.apk"), Rel("com.sizemore.ebay", "MCS Treasures", "ebay-app-", "MCS-Treasures.apk"),
        Rel("com.sizemore.spanish", "Luma Spanish", "spanish-app-", "Luma-Spanish.apk"), Rel("com.sizemore.health", "Health Records", "health-app-", "Health-Records.apk"),
        Rel("com.sizemore.upkeep", "Vehicle Upkeep", "upkeep-app-", "Vehicle-Upkeep.apk"), Rel("com.sizemore.benefits", "Family Hub", "benefits-app-", "Family-Benefits-Hub.apk"),
        Rel("com.sizemore.range", "Range Log", "range-app-", "Range-Log.apk"), Rel("com.sizemore.pets", "Pet Care", "pets-app-", "Pet-Care.apk"),
        Rel("com.sizemore.cookbook", "Cindy's Cookbook", "cookbook-app-", "Cindys-Cookbook.apk"), Rel("com.sizemore.books", "Cindy's Books", "books-app-", "Cindys-Books.apk"),
        Rel("com.sizemore.records", "Cindy's Records", "records-app-", "Cindys-Records.apk"), Rel("com.sizemore.whodunit", "Whodunit", "whodunit-app-", "Whodunit.apk"),
        Rel("com.sizemore.yahtzee", "Yahtzee", "yahtzee-app-", "Yahtzee.apk"), Rel("com.sizemore.minigolf", "Mini Golf", "minigolf-app-", "Mini-Golf.apk"), Rel("com.sizemore.racing", "Road Racer", "racer-app-", "Road-Racer.apk"), Rel("com.sizemore.frostbite", "Frostbite Rally", "frostbite-app-", "Frostbite-Rally.apk"), Rel("com.sizemore.pacificace", "Pacific Ace", "ace-app-", "Pacific-Ace.apk"), Rel("com.sizemore.throttle", "Throttle Ridge", "moto-app-", "Throttle-Ridge.apk"), Rel("com.sizemore.hopper", "Highway Hopper", "hopper-app-", "Highway-Hopper.apk"), Rel("com.sizemore.strike", "Silent Strike", "strike-app-", "Silent-Strike.apk"), Rel("com.sizemore.skypacer", "Sky Pacer", "skypacer-app-", "Sky-Pacer.apk"), Rel("com.sizemore.strength", "Stride Strength", "strength-app-", "Stride-Strength.apk"), Rel("com.sizemore.droneacademy", "Drone Academy", "drone-app-", "Drone-Academy.apk"), Rel("com.sizemore.stickschool", "Stick School", "stickschool-app-", "Stick-School.apk"), Rel("com.sizemore.guitar", "Six Strings", "guitar-app-", "Six-Strings.apk"), Rel("com.sizemore.hiddenword", "Hidden Word", "hiddenword-app-", "Hidden-Word.apk"), Rel("com.sizemore.chronicle", "Chronicle", "chronicle-app-", "Chronicle.apk"), Rel("com.sizemore.bookshelf", "Bookshelf", "bookshelf-app-", "Bookshelf.apk"), Rel("com.sizemore.encore", "Encore", "encore-app-", "Encore.apk"), Rel("com.sizemore.premiere", "Premiere", "premiere-app-", "Premiere.apk"), Rel("com.sizemore.trivia", "Trivia Wheel", "trivia-app-", "TriviaWheel.apk"), Rel("com.sizemore.bibletrivia", "Bible Trivia Wheel", "bibletrivia-app-", "BibleTriviaWheel.apk"), Rel("com.sizemore.runstudio", "Run Studio", "runstudio-app-", "Run-Studio.apk"),
        Rel("com.sizemore.words", "Word Puzzles", "words-app-", "Word-Puzzles.apk"), Rel("com.sizemore.top25", "Saturday Top 25", "top25-app-", "Saturday-Top-25.apk"),
        Rel("com.sizemore.thew", "The W", "thew-app-", "The-W.apk"), Rel("com.sizemore.nfl", "NFL Gameday", "nfl-app-", "NFL-Gameday.apk"),
        Rel("com.sizemore.nhl", "NHL Faceoff", "nhl-app-", "NHL-Faceoff.apk"), Rel("com.sizemore.trackfield", "Track & Field", "trackfield-app-", "Track-Field.apk"),
        Rel("com.sizemore.xc", "Cross Country", "xc-app-", "Cross-Country.apk"), Rel("com.sizemore.ncaatf", "NCAA Track & Field", "ncaatf-app-", "NCAA-Track-Field.apk"))

    data class Upd(val r: Rel, val have: Long, val latest: Int, val url: String, val size: Long) { val missing get() = have < 0 }

    private fun versionOf(ctx: Context, pkg: String): Long? = try {
        val pi = ctx.packageManager.getPackageInfo(pkg, 0)
        // % 1,000,000: Bookshelf's phone app is 5,000,000 + N since Dec 24 2026 (its watch app is 2,000,000 + N, and once
        // replaced the phone app); the release number is still N.
        (if (android.os.Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()) % 1_000_000L
    } catch (e: Exception) { null }

    @Volatile var last: List<Upd>? = null
    @Volatile var lastError = ""

    /** Installed apps with a newer release (release number = the app's version code). Blocking — call off the main thread. */
    fun check(ctx: Context): List<Upd>? {
        // Installed apps with their version; apps that aren't on the phone count as version -1 (offered as "Install").
        val installed = LIST.map { r -> r to (versionOf(ctx, r.pkg) ?: -1L) }
        val best = HashMap<String, Triple<Int, String, Long>>()
        try {
            for (page in 1..3) {
                val c = URL("https://api.github.com/repos/michealsizemore1/ChatGPT-The-Master-App/releases?per_page=100&page=$page").openConnection() as HttpURLConnection
                c.connectTimeout = 15_000; c.readTimeout = 30_000; c.setRequestProperty("Accept", "application/vnd.github+json"); c.setRequestProperty("User-Agent", "BeyondStride")
                if (c.responseCode != 200) { lastError = "GitHub didn't answer (${c.responseCode}). Try again later."; return null }
                val a = JSONArray(c.inputStream.bufferedReader().use { it.readText() })
                for (i in 0 until a.length()) {
                    val rel = a.getJSONObject(i); if (rel.optBoolean("draft") || rel.optBoolean("prerelease")) continue
                    val tag = rel.optString("tag_name"); val r = LIST.firstOrNull { tag.startsWith(it.prefix) } ?: continue
                    val n = tag.removePrefix(r.prefix).toIntOrNull() ?: continue
                    if ((best[r.pkg]?.first ?: 0) >= n) continue
                    val assets = rel.optJSONArray("assets") ?: continue
                    for (j in 0 until assets.length()) { val x = assets.getJSONObject(j); if (x.optString("name") == r.asset) best[r.pkg] = Triple(n, x.optString("browser_download_url"), x.optLong("size")) }
                }
                if (a.length() < 100 || installed.all { best.containsKey(it.first.pkg) }) break
            }
        } catch (e: Exception) { lastError = "Couldn't check. Make sure you're online."; return null }
        lastError = ""
        SysHealth.mark(ctx, "appupdates")
        return installed.mapNotNull { (r, have) -> best[r.pkg]?.takeIf { it.first > have }?.let { Upd(r, have, it.first, it.second, it.third) } }.also { last = it }
    }

    /** Downloads one update to the cache (checked against GitHub's size). Blocking. */
    fun download(ctx: Context, u: Upd): File? {
        val dir = File(ctx.cacheDir, "apkupd").apply { mkdirs() }
        val f = File(dir, u.r.asset)
        return try {
            val c = URL(u.url).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = true; c.connectTimeout = 15_000; c.readTimeout = 60_000; c.setRequestProperty("User-Agent", "BeyondStride")
            c.inputStream.use { ins -> f.outputStream().use { ins.copyTo(it) } }
            if (f.length() < 20_000 || (u.size > 0 && f.length() != u.size)) { f.delete(); null } else f
        } catch (e: Exception) { f.delete(); null }
    }

    fun canInstall(ctx: Context) = android.os.Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls()
    fun allowIntent(ctx: Context) = Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))

    /** Opens Android's installer for a downloaded update (the person confirms). */
    fun install(act: Activity, f: File) {
        val uri = androidx.core.content.FileProvider.getUriForFile(act, "${act.packageName}.files", f)
        act.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
