package io.github.michealsizemore1.beyondstride.run

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * 📱 Apps (its own bottom tab since Nov 27 2026; before that a tab inside Life): shortcuts to your other apps, grouped by
 * category. Each opens as its own app, with its own app lock. Rebuilt each time it's shown so a newly installed app gets
 * its real icon.
 */
class AppsActivity : Activity() {
    @Deprecated("Deprecated in Java") override fun onBackPressed() { RunUi.backToToday(this) }
    override fun onResume() {
        super.onResume()
        // ⏱ Dec 10 2026: this used to rebuild every visit, asking Android ~90 times whether each app is installed and loading
        // every icon on the spot. Now icons/installed states are kept, checked again in the background, and the page is
        // rebuilt only when something changed (a new app installed, an update with a new icon…).
        if (drawnSig == null) render()
        Thread { scan(); runOnUiThread { if (!isFinishing && !isDestroyed && sigNow() != drawnSig) render() } }.start()
        if (queue.isNotEmpty()) window.decorView.postDelayed({ nextInstall() }, 600)
        else if (upStatus.startsWith("Installing")) { upStatus = ""; checkUpdates() }   // all done: re-check so the list is current
    }

    private fun render() {
        val d = { v: Int -> RunUi.dp(this, v) }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(d(14), d(40), d(14), d(28)) }
        // 📱 Shortcuts to your other apps (they open as their own apps, with their own app lock).
        // The total, next to the title (and how many are on this phone, when some aren't).
        val total = MY_APPS.size
        val missing = MY_APPS.filterNot { installed(it.first) }
        val onPhone = total - missing.size
        col.addView(RunUi.text(this, "📱 Apps", Color.WHITE, 26f, true))
        col.addView(RunUi.text(this, "$total apps" + (if (onPhone < total) " · $onPhone on this phone (not installed: ${missing.joinToString(", ") { it.second }})" else ""), RunUi.ACCENT, 15f, true).apply { setPadding(0, d(2), 0, 0) })
        col.addView(RunUi.text(this, "Your other apps. Tap one to open it (each keeps its own app lock).", RunUi.MUTED, 12f).apply { setPadding(0, d(4), 0, d(6)) })
        col.addView(updatesCard())
        // 🔎 Search: narrows the tiles as you type (by app name or category).
        val listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val search = android.widget.EditText(this).apply {
            hint = "🔎 Search apps"; setText(query); setTextColor(Color.WHITE); setHintTextColor(RunUi.DIM); textSize = 15f; isSingleLine = true
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            background = RunUi.rounded(RunUi.CARD, d(12).toFloat()); setPadding(d(14), d(10), d(14), d(10))
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(e: android.text.Editable?) { query = e?.toString().orEmpty(); fillTiles(listBox) }
            })
        }
        col.addView(search, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = d(6) })
        col.addView(listBox)
        fillTiles(listBox)
        setContentView(RunUi.tabbed(this, ScrollView(this).apply { setBackgroundColor(RunUi.BG); addView(col) }, RunUi.TAB_APPS))
        drawnSig = sigNow()
    }

    // ── ⬆️ Update all my apps (see AppUpdates) ──────────────────────────
    private var upStatus = ""; private var busy = false
    private val queue = ArrayDeque<java.io.File>()
    private fun updatesCard(): View {
        val d = { v: Int -> RunUi.dp(this, v) }
        val card = RunUi.card(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = d(6); bottomMargin = d(4) } }
        val all = AppUpdates.last; val ups = all?.filter { !it.missing }; val miss = all?.filter { it.missing }
        card.addView(RunUi.text(this, "⬆️ App updates", Color.WHITE, 15f, true))
        card.addView(RunUi.text(this, when {
            upStatus.isNotEmpty() -> upStatus
            all == null -> "Check all your apps for new versions at once (and reinstall any that are missing)."
            else -> (if (ups!!.isEmpty()) "✅ All your apps are up to date." else "${ups.size} update${if (ups.size == 1) "" else "s"}: " + ups.joinToString(", ") { it.r.name }) +
                (if (!miss.isNullOrEmpty()) "\nNot on this phone: " + miss.joinToString(", ") { it.r.name } + " — Install puts it back; then restore its data from Settings → Backup." else "")
        }, RunUi.MUTED, 12.5f).apply { setPadding(0, d(4), 0, d(8)) })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(RunUi.button(this, "Check", RunUi.CARD, Color.WHITE) { if (!busy) checkUpdates() }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = d(8) })
        if (!ups.isNullOrEmpty()) row.addView(RunUi.button(this, "Update all (${ups.size})", RunUi.ACCENT) { if (!busy) updateAll(ups) }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(row)
        if (!miss.isNullOrEmpty()) card.addView(RunUi.button(this, "Install missing apps (${miss.size})…", RunUi.CARD, Color.WHITE) { if (!busy) pickMissing(miss) }
            .apply { layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = d(8) } })
        return card
    }
    /** Pick which missing apps to install (none ticked to start: some may be gone on purpose). */
    private fun pickMissing(miss: List<AppUpdates.Upd>) {
        val on = BooleanArray(miss.size)
        android.app.AlertDialog.Builder(this).setTitle("Install which apps?")
            .setMultiChoiceItems(miss.map { it.r.name }.toTypedArray(), on) { _, i, v -> on[i] = v }
            .setPositiveButton("Install") { _, _ -> val pick = miss.filterIndexed { i, _ -> on[i] }; if (pick.isNotEmpty()) updateAll(pick) }
            .setNegativeButton("Cancel", null).show()
    }
    private fun checkUpdates() {
        busy = true; upStatus = "Checking…"; render()
        Thread { val r = AppUpdates.check(applicationContext); runOnUiThread { busy = false; upStatus = if (r == null) AppUpdates.lastError else ""; render() } }.start()
    }
    private fun updateAll(ups: List<AppUpdates.Upd>) {
        if (!AppUpdates.canInstall(this)) {
            android.widget.Toast.makeText(this, "Allow BeyondStride to install apps, then tap Update all again", android.widget.Toast.LENGTH_LONG).show()
            startActivity(AppUpdates.allowIntent(this)); return
        }
        busy = true
        Thread {
            val files = ArrayList<java.io.File>(); val failed = ArrayList<String>()
            ups.forEachIndexed { i, u ->
                runOnUiThread { upStatus = "Downloading ${i + 1} of ${ups.size}: ${u.r.name}…"; render() }
                AppUpdates.download(applicationContext, u)?.let { files += it } ?: run { failed += u.r.name }
            }
            runOnUiThread {
                busy = false; queue.clear(); queue.addAll(files)
                upStatus = (if (files.isNotEmpty()) "Installing: tap Update on each screen Android shows (${files.size})." else "") + (if (failed.isNotEmpty()) " Couldn't download: ${failed.joinToString(", ")}." else "")
                AppUpdates.last = null; render(); nextInstall()
            }
        }.start()
    }
    /** One installer screen at a time; the next opens when you come back to this screen. */
    private fun nextInstall() { val f = queue.removeFirstOrNull() ?: return; try { AppUpdates.install(this, f) } catch (e: Exception) { nextInstall() } }

    private var query = ""
    /** On this phone? (One check for both the count and the tiles: the app is installed and can be opened.) */
    private fun installed(pkg: String) = inst[pkg] ?: isInstalled(pkg).also { inst[pkg] = it }
    private fun isInstalled(pkg: String) = try { packageManager.getLaunchIntentForPackage(pkg) != null } catch (e: Exception) { false }
    private var drawnSig: String? = null
    private fun sigNow() = MY_APPS.joinToString(",") { "${it.first}:${inst[it.first]}:${icons[it.first]?.first}" }
    /** The app's icon, kept until the app is updated (lastUpdateTime changes). */
    private fun iconOf(pkg: String): android.graphics.drawable.Drawable? {
        val t = try { packageManager.getPackageInfo(pkg, 0).lastUpdateTime } catch (e: Exception) { icons.remove(pkg); return null }
        icons[pkg]?.let { if (it.first == t) return it.second }
        val d = try { packageManager.getApplicationIcon(pkg) } catch (e: Exception) { null } ?: return null
        icons[pkg] = t to d; return d
    }
    /** Background: installed states and icons up to date. */
    private fun scan() { MY_APPS.forEach { (pkg) -> val i = isInstalled(pkg); inst[pkg] = i; if (i) iconOf(pkg) else icons.remove(pkg) } }
    companion object {
        private val inst = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
        private val icons = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, android.graphics.drawable.Drawable>>()
    }

    /** The tiles, grouped by category, two per row; only the ones matching the search (name or category). */
    private fun fillTiles(box: LinearLayout) {
        val d = { v: Int -> RunUi.dp(this, v) }
        val col = box; col.removeAllViews()
        val q = query.trim().lowercase()
        var shown = 0
        // Grouped by category, two per row. (MSIZ Terminal: if the app isn't installed, the web page opens in Chrome.)
        APP_GROUPS.forEach { (heading, pkgs) ->
        val tiles = pkgs.mapNotNull { p -> MY_APPS.firstOrNull { it.first == p } }
            .filter { q.isEmpty() || it.second.lowercase().contains(q) || heading.lowercase().contains(q) }
        if (tiles.isEmpty()) return@forEach
        shown += tiles.size
        // ▾/▸ Collapsible sections (Dec 24 2026, owner): tap a heading to fold it; remembered (prefs apps "collapsed").
        // A search always shows every matching section open.
        val folded = q.isEmpty() && heading in collapsed()
        col.addView(LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL; setPadding(d(2), d(16), 0, d(2))
            addView(RunUi.text(this@AppsActivity, heading, RunUi.ACCENT, 13f, true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(RunUi.text(this@AppsActivity, (if (folded) "${tiles.size}  ▸" else "▾"), RunUi.ACCENT, 15f, true).apply { setPadding(d(12), 0, d(6), 0) })
            setOnClickListener { if (q.isNotEmpty()) return@setOnClickListener
                val c = collapsed().toMutableSet(); if (!c.add(heading)) c.remove(heading)
                getSharedPreferences("apps", 0).edit().putStringSet("collapsed", c).apply(); fillTiles(box) } })
        if (folded) return@forEach
        tiles.chunked(2).forEach { row ->
            col.addView(LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, d(8), 0, 0)
                row.forEachIndexed { i, (pkg, name, emoji) ->
                    addView(LinearLayout(this@AppsActivity).apply {
                        orientation = LinearLayout.VERTICAL; gravity = android.view.Gravity.CENTER_HORIZONTAL
                        setPadding(d(8), d(14), d(8), d(12)); background = RunUi.rounded(RunUi.CARD, d(16).toFloat())
                        val icon = (icons[pkg]?.second ?: if (installed(pkg)) iconOf(pkg) else null)?.let { it.constantState?.newDrawable(resources) ?: it }
                        when {
                            icon != null -> addView(android.widget.ImageView(this@AppsActivity).apply { setImageDrawable(icon) }, LinearLayout.LayoutParams(d(56), d(56)))
                            emoji == "msiz" -> addView(TextView(this@AppsActivity).apply {   // a terminal-style icon: green MSIZ on black
                                text = "MSIZ"; setTextColor(0xFF22E07A.toInt()); textSize = 14f; typeface = android.graphics.Typeface.create(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD)
                                gravity = android.view.Gravity.CENTER; background = RunUi.rounded(0xFF05090F.toInt(), d(16).toFloat()).apply { setStroke(d(1), 0xFF1F7A4A.toInt()) }
                            }, LinearLayout.LayoutParams(d(56), d(56)))
                            else -> addView(RunUi.text(this@AppsActivity, emoji, Color.WHITE, 36f))
                        }
                        addView(RunUi.text(this@AppsActivity, name, Color.WHITE, 13f, true).apply { gravity = android.view.Gravity.CENTER; setPadding(0, d(8), 0, 0) })
                        if (!installed(pkg)) addView(RunUi.text(this@AppsActivity, if (emoji == "msiz") "Not installed · opens the website" else "Not installed", 0xFFFBBF24.toInt(), 10f).apply { gravity = android.view.Gravity.CENTER })
                        setOnClickListener {
                            if (emoji == "msiz" && packageManager.getLaunchIntentForPackage(pkg) == null) {
                                val url = android.net.Uri.parse("https://michealsizemore1.github.io/ChatGPT-The-Master-App/msiz-terminal.html")
                                try { startActivity(Intent(Intent.ACTION_VIEW, url).setPackage("com.android.chrome")) } catch (e: Exception) { try { startActivity(Intent(Intent.ACTION_VIEW, url)) } catch (e2: Exception) { } }
                                return@setOnClickListener }
                            val go = packageManager.getLaunchIntentForPackage(pkg)
                            if (go != null) startActivity(go)
                            else android.widget.Toast.makeText(this@AppsActivity, "$name isn't installed on this phone", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (i == 0) marginEnd = d(8) })
                }
                if (row.size == 1) addView(View(this@AppsActivity), LinearLayout.LayoutParams(0, 1, 1f))
            })
        }
        }
        if (shown == 0) col.addView(RunUi.text(this, "No apps match \"${query.trim()}\".", RunUi.MUTED, 13f).apply { setPadding(d(2), d(16), 0, 0) })
    }
    private fun collapsed(): Set<String> = getSharedPreferences("apps", 0).getStringSet("collapsed", emptySet()) ?: emptySet()
    /** 🗂 The Apps tab's categories (Nov 27 2026), in order. Every app in MY_APPS belongs to one. */
    private val APP_GROUPS = listOf(
        "💰 Money & Business" to listOf("com.sizemore.mcmoney", "com.sizemore.retirement", "com.sizemore.msiz", "com.sizemore.ebay"),
        "❤️ Health & Fitness" to listOf("com.sizemore.health", "com.sizemore.strength"),
        "🎬 Creator" to listOf("com.sizemore.runstudio"),
        "🎮 Games" to listOf("com.sizemore.whodunit", "com.sizemore.minigolf", "com.sizemore.racing", "com.sizemore.frostbite", "com.sizemore.skypacer", "com.sizemore.pacificace", "com.sizemore.throttle", "com.sizemore.hopper", "com.sizemore.strike", "com.sizemore.yahtzee", "com.sizemore.words", "com.sizemore.trivia"),
        "🏠 Home & Hobbies" to listOf("com.sizemore.upkeep", "com.sizemore.benefits", "com.sizemore.cookbook", "com.sizemore.books", "com.sizemore.records", "com.sizemore.pets"),
        "🎭 My Entertainment" to listOf("com.sizemore.bookshelf", "com.sizemore.encore", "com.sizemore.premiere"),
        "🙏 Spirituality" to listOf("com.sizemore.chronicle", "com.sizemore.hiddenword", "com.sizemore.bibletrivia"),
        "🎓 Training" to listOf("com.sizemore.spanish", "com.sizemore.droneacademy", "com.sizemore.stickschool", "com.sizemore.guitar", "com.sizemore.range"),
        "🏟️ Sports" to listOf("com.sizemore.top25", "com.sizemore.nfl", "com.sizemore.nhl", "com.sizemore.thew"),
        "🏃 Running & Athletics" to listOf("com.sizemore.trackfield", "com.sizemore.ncaatf", "com.sizemore.xc"))
    /** Your other apps (package, name, fallback icon). Listed in the manifest's <queries> so Android lets us open them. */
    private val MY_APPS = listOf(
        Triple("com.sizemore.mcmoney", "M&C Money", "💵"),
        Triple("com.sizemore.retirement", "Retirement", "📈"),
        Triple("com.sizemore.benefits", "Family Hub", "🏠"),
        Triple("com.sizemore.msiz", "MSIZ Terminal", "msiz"),
        Triple("com.sizemore.spanish", "Luma Spanish", "🇪🇸"),
        Triple("com.sizemore.ebay", "MCS Treasures", "🏷️"),
        Triple("com.sizemore.cookbook", "Cindy's Cookbook", "📖"),
        Triple("com.sizemore.top25", "Saturday Top 25", "🏈"),
        Triple("com.sizemore.thew", "The W", "🏀"),
        Triple("com.sizemore.nfl", "NFL Gameday", "🏈"),
        Triple("com.sizemore.nhl", "NHL Faceoff", "🏒"),
        Triple("com.sizemore.trackfield", "Track & Field", "🏃"),
        Triple("com.sizemore.xc", "Cross Country", "🌲"),
        Triple("com.sizemore.ncaatf", "NCAA Track & Field", "🏅"),
        Triple("com.sizemore.books", "Cindy's Books", "📚"),
        Triple("com.sizemore.records", "Cindy's Records", "💿"),
        Triple("com.sizemore.health", "Health Records", "❤️"),
        Triple("com.sizemore.upkeep", "Vehicle Upkeep", "🔧"),
        Triple("com.sizemore.range", "Range Log", "🎯"),
        Triple("com.sizemore.pets", "Pet Care", "🐾"),
        Triple("com.sizemore.whodunit", "Whodunit", "🔍"),
        Triple("com.sizemore.yahtzee", "Yahtzee", "🎲"),
        Triple("com.sizemore.minigolf", "Mini Golf", "⛳"),
        Triple("com.sizemore.racing", "Road Racer", "🏎️"),
        Triple("com.sizemore.frostbite", "Frostbite Rally", "🏔️"),
        Triple("com.sizemore.pacificace", "Pacific Ace", "✈️"),
        Triple("com.sizemore.throttle", "Throttle Ridge", "🏍️"),
        Triple("com.sizemore.hopper", "Highway Hopper", "🚗"),
        Triple("com.sizemore.strike", "Silent Strike", "🔪"),
        Triple("com.sizemore.skypacer", "Sky Pacer", "🚁"),
        Triple("com.sizemore.strength", "Stride Strength", "🏋️"),
        Triple("com.sizemore.droneacademy", "Drone Academy", "🚁"),
        Triple("com.sizemore.stickschool", "Stick School", "🕹️"),
        Triple("com.sizemore.guitar", "Six Strings", "🎸"),
        Triple("com.sizemore.hiddenword", "Hidden Word", "📜"),
        Triple("com.sizemore.chronicle", "Chronicle", "📖"),
        Triple("com.sizemore.bookshelf", "Bookshelf", "📚"),
        Triple("com.sizemore.encore", "Encore", "🎵"),
        Triple("com.sizemore.premiere", "Premiere", "🎬"),
        Triple("com.sizemore.bibletrivia", "Bible Trivia Wheel", "✝️"),
        Triple("com.sizemore.words", "Word Puzzles", "✏️"),
        Triple("com.sizemore.trivia", "Trivia Wheel", "🥧"),
        Triple("com.sizemore.runstudio", "Run Studio", "🎥"))
}
