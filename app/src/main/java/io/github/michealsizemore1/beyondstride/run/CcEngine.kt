package io.github.michealsizemore1.beyondstride.run

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.MutableContextWrapper
import android.net.Uri
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * The one Command Center page the whole phone app shares (Life tab and the Today tab's Life card).
 *
 * There must be only ONE copy of the page running: it keeps the day in memory and saves it whole, so two copies would
 * overwrite each other's changes. Each screen borrows this WebView (the Life tab shows it; Today only talks to it).
 * Phone only — nothing here goes to the watch.
 */
object CcEngine {
    interface Listener { fun changed() {}; fun files(json: String) {}; fun file(name: String, type: String, b64: String) {} }

    /** Main-thread runner for work on the hidden Life page. WebView.post/postDelayed wait until the page is on a
     *  screen, so anything run while it's hidden (System health's AI test, backups, checks) must use this instead. */
    val ui = android.os.Handler(android.os.Looper.getMainLooper())
    private val listeners = LinkedHashSet<Listener>()
    private var wrapper: MutableContextWrapper? = null
    var web: WebView? = null
        private set
    private var loaded = false
    private var bundled: Set<String> = emptySet()
    /** The Life tab's file picker for the page's own upload buttons. */
    var fileChooser: ((ValueCallback<Array<Uri>>, WebChromeClient.FileChooserParams) -> Boolean)? = null

    // ── 🔐 BSNative token (audit fix): addJavascriptInterface reaches every frame of the page, the meditation's YouTube
    // iframe too. The sensitive calls (AI, writes into BeyondStride's Life copy) need this random token, made fresh for each
    // page load and given only to the main frame (evaluateJavascript), so another frame can't use them. ──
    fun newToken(): String { val b = ByteArray(18); java.security.SecureRandom().nextBytes(b); return b.joinToString("") { "%02x".format(it) } }
    @Volatile private var tok = newToken()
    /** JS that hands this page load's token to the main frame (put in front of anything that calls the sensitive methods). */
    fun tokJs() = "window.__bsTok='$tok';"
    fun tokOk(t: String?) = t != null && java.security.MessageDigest.isEqual(t.toByteArray(), tok.toByteArray())

    fun add(l: Listener) { listeners += l }
    fun remove(l: Listener) { listeners -= l }

    /** The shared page, now using [act] for its dialogs. Loads the built-in Command Center the first time. */
    @SuppressLint("SetJavaScriptEnabled")
    fun get(act: Activity): WebView {
        val w = web ?: run {
            bundled = (try { act.assets.list("cc")?.toSet() } catch (e: Exception) { null }) ?: emptySet()
            val wr = MutableContextWrapper(act); wrapper = wr
            WebView(wr).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true      // the Command Center keeps its data in localStorage
                @Suppress("DEPRECATION") settings.databaseEnabled = true
                settings.mediaPlaybackRequiresUserGesture = false
                setBackgroundColor(RunUi.BG)
                webViewClient = object : WebViewClient() {
                    // Only the built-in Command Center pages (assets/cc) stay here. Everything else, the rest of the website
                    // too, opens in the browser, so no outside page runs next to the Life data and BSNative.
                    override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                        val u = req.url
                        if (isBundled(view.context, u)) return false
                        try { view.context.startActivity(Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { }
                        return true
                    }
                    // The Command Center lives inside the app (assets/cc), served at the same web address so its saved data stays put.
                    override fun shouldInterceptRequest(view: WebView, req: WebResourceRequest): android.webkit.WebResourceResponse? = serve(view.context, req.url)
                    // 🔐 A new page load gets a new token; the main frame gets it once loaded (and again at every [ready]).
                    override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) { tok = newToken(); super.onPageStarted(view, url, favicon) }
                    override fun onPageFinished(view: WebView, url: String?) { try { view.evaluateJavascript(tokJs(), null) } catch (e: Exception) { }; super.onPageFinished(view, url) }
                    // The page's renderer crashed or was killed for memory (audit fix #14). Without this the whole app closes.
                    // The dead page is thrown away; the next screen that needs it loads a fresh one, and an open Life screen
                    // is rebuilt around the new page (LifeActivity.onResume does the same for one further back).
                    override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                        (view.parent as? ViewGroup)?.removeView(view)
                        if (web === view) {
                            val act = wrapper?.baseContext as? Activity
                            web = null; loaded = false; wrapper = null
                            ui.post { if (act is LifeActivity && !act.isFinishing && !act.isDestroyed) try { act.recreate() } catch (e: Exception) { } }
                        }
                        try { view.destroy() } catch (e: Exception) { }
                        return true
                    }
                }
                webChromeClient = object : WebChromeClient() {   // alert / confirm boxes use the current screen
                    override fun onShowFileChooser(v: WebView, cb: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean =
                        fileChooser?.invoke(cb, params) ?: false
                }
                // The Command Center tells us when it saves, so every screen showing its data updates.
                addJavascriptInterface(object {
                    @JavascriptInterface fun changed() { ui.post { listeners.toList().forEach { it.changed() } } }
                    @JavascriptInterface fun files(json: String) { ui.post { listeners.toList().forEach { it.files(json) } } }
                    @JavascriptInterface fun file(name: String, type: String, b64: String) { ui.post { listeners.toList().forEach { it.file(name, type, b64) } } }
                    // 💾 Life data for BeyondStride's Backup, sent in parts.
                    @JavascriptInterface fun lifePart(part: String) { synchronized(lifeBuf) { lifeBuf.append(part) } }
                    @JavascriptInterface fun lifeDone(msg: String) { ui.post { lifeFinished(context.applicationContext, msg) } }
                    // 🔔 Calendar events, kept on the phone for reminders (the Life tab no longer syncs through the cloud).
                    @JavascriptInterface fun calendar(json: String) { val app = context.applicationContext
                        if (CalendarReminders.saveEvents(app, json)) Thread { try { CalendarReminders.refresh(app) } catch (e: Exception) { } }.start() }
                    // 📅 The next two weeks of the calendar for Today's Calendar card.
                    @JavascriptInterface fun upcoming(json: String) { val app = context.applicationContext; TodayCalendar.save(app, json) }
                    // 🤖 Each Life-tab AI call's result, for System health → AI check (never the key or the text).
                    @JavascriptInterface fun aiResult(ok: Boolean, msg: String) { AiCheck.note(context.applicationContext, "life", ok, msg) }
                    // 🔑 Life AI on BeyondStride's key (LifeAiBridge); the key never enters the page.
                    @JavascriptInterface fun hasAiKey(): Boolean = LifeAiBridge.has(context)
                    // 🔐 These need the page load's token as their first argument (wrong token = ignored).
                    @JavascriptInterface fun aiStart(t: String?, id: String, body: String) { if (!tokOk(t)) return; web?.let { LifeAiBridge.start(context, it, id, body) } }
                    // 🌱 BeyondStride's own copy of the Life data (LifeStore, assets/life/life-mirror.js).
                    @JavascriptInterface fun lsPut(t: String?, json: String) { if (tokOk(t)) LifeStore.put(context.applicationContext, json) }
                    @JavascriptInterface fun lsBigStart(t: String?, k: String) { if (tokOk(t)) LifeStore.bigStart(k) }
                    @JavascriptInterface fun lsBigPart(t: String?, s: String) { if (tokOk(t)) LifeStore.bigPart(s) }
                    @JavascriptInterface fun lsBigEnd(t: String?, h: String) { if (tokOk(t)) LifeStore.bigEnd(context.applicationContext, h) }
                    @JavascriptInterface fun lsIdbManifest(t: String?, json: String) { if (tokOk(t)) LifeStore.idbManifest(context.applicationContext, json) }
                    @JavascriptInterface fun lsIdbGone(t: String?, db: String, store: String, keyJson: String) { if (tokOk(t)) LifeStore.idbGone(context.applicationContext, db, store, keyJson) }
                }, "BSNative")
            }.also { web = it }
        }
        wrapper?.baseContext = act
        if (!loaded) {
            loaded = true
            // The #app=bs link part tells the Command Center where BeyondStride's daily summaries are.
            w.loadUrl(LifeActivity.CC_PAGE + (NutritionSync.linkPart(act).takeIf { it.isNotEmpty() }?.let { "#app=bs$it" } ?: ""))
        }
        return w
    }

    /** The assets/cc file name [u] points to, or null when it isn't one of the built-in Command Center files. */
    private fun bundledName(ctx: android.content.Context, u: Uri): String? {
        if (u.host != "michealsizemore1.github.io") return null
        val path = u.path ?: return null
        if (!path.startsWith(LifeActivity.CC_DIR)) return null
        val name = path.removePrefix(LifeActivity.CC_DIR)
        if (bundled.isEmpty()) bundled = (try { ctx.assets.list("cc")?.toSet() } catch (e: Exception) { null }) ?: emptySet()
        return name.takeIf { it.isNotEmpty() && it in bundled }
    }
    fun isBundled(ctx: android.content.Context, u: Uri) = bundledName(ctx, u) != null

    /** A built-in Command Center file (assets/cc) for [u], or null to load it normally. */
    fun serve(ctx: android.content.Context, u: Uri): android.webkit.WebResourceResponse? {
        val name = bundledName(ctx, u) ?: return null
        val mime = if (name.endsWith(".html")) "text/html" else "application/javascript"
        return try { android.webkit.WebResourceResponse(mime, "utf-8", ctx.applicationContext.assets.open("cc/$name")).apply {
            responseHeaders = mapOf("Cache-Control" to "no-store", "Access-Control-Allow-Origin" to "*") } } catch (e: Exception) { null }
    }
    /** Tell every screen showing Life data to refresh. */
    fun notifyChanged() { web?.let { ui.post { listeners.toList().forEach { it.changed() } } } }

    /** [act] is going away: take the page off its screen (it keeps running for the other screens). */
    fun release(act: Activity) {
        val w = web ?: return
        (w.parent as? ViewGroup)?.let { p -> if (p.context === act) p.removeView(w) }
        if (wrapper?.baseContext === act) wrapper?.baseContext = act.applicationContext
    }

    fun detachFromParent(w: WebView) { (w.parent as? ViewGroup)?.removeView(w) }

    /**
     * Today's body numbers from the phone (sleep, sleep score, morning HR, weight, steps, BP and pulse) go straight into
     * Wellness — no trip through the cloud. Same rule as before: a value you typed yourself is never replaced.
     */
    private var pushedAt = 0L
    fun pushWellness(act: Activity, force: Boolean = false) {
        val now = System.currentTimeMillis(); if (!force && now - pushedAt < 60_000L) return; pushedAt = now
        val app = act.applicationContext
        Thread {
            val date = java.time.LocalDate.now().toString()
            val w = try { DailySummary.build(app, date).optJSONObject("wellness") } catch (e: Exception) { null } ?: return@Thread
            // ❤️ Dec 25 2026: filled by BeyondStride into its own copy (LifeAutoWellness), page or no page.
            LifeAutoWellness.fill(app, date, w)
        }.start()
    }

    // ── 💾 Life data in BeyondStride's Backup ──
    // The Command Center keeps its data inside its page (saved items + pictures/files). A copy is written to
    // life_backup.json (now and then, and when you leave Life or Today), and the Backup .zip includes that file.
    // Never the AI key or other secrets. Restoring a backup puts it back the next time the page opens.
    private val lifeBuf = StringBuilder()
    private var lifeBusy = false
    private var lifeStarted = 0L
    fun lifeLastTry(ctx: android.content.Context) = lp(ctx).getString("try", "") ?: ""
    private var lifeCb: ((String) -> Unit)? = null
    fun lifeFile(ctx: android.content.Context) = java.io.File(ctx.filesDir, "life_backup.json")
    private fun lp(ctx: android.content.Context) = ctx.getSharedPreferences("lifebackup", 0)
    fun lifeInfo(ctx: android.content.Context) = lp(ctx).getString("info", "") ?: ""
    fun lifeAt(ctx: android.content.Context) = lp(ctx).getLong("at", 0L)
    /** Saves a fresh copy of the Life data (at most every 20 minutes unless [force]). */
    fun exportLife(act: Activity, force: Boolean = false, done: (String) -> Unit = {}) {
        val now = System.currentTimeMillis()
        if (!force && now - lifeAt(act) < 20 * 60_000L) return
        if (lp(act).getBoolean("pending", false)) { done("error: a restore is waiting to be put back first (open Life once)"); return }
        if (lifeBusy && now - lifeStarted < 90_000L) { val prev = lifeCb; lifeCb = { m -> prev?.invoke(m); done(m) }; return }   // one already running: tell both when it ends
        lifeBusy = true; lifeStarted = now; lifeCb = done; synchronized(lifeBuf) { lifeBuf.setLength(0) }
        // 💾 Dec 25 2026: made by BeyondStride from its own copy when that copy matches the page (LifeBackupNative);
        // otherwise (or if that fails) the Command Center page makes it, as before.
        if (LifeBackupNative.ready(act)) { val app = act.applicationContext
            Thread { val info = try { exportLifeNative(app) } catch (e: Exception) { null }
                ui.post { if (info != null) { lifeBusy = false; val cb = lifeCb; lifeCb = null; cb?.invoke(info) } else exportLifeFromPage(act) } }.start()
            return }
        exportLifeFromPage(act)
    }
    /** Writes life_backup.json from BeyondStride's copy (not while a restore waits). Returns the summary, or null. Off the main thread. */
    private fun exportLifeNative(app: android.content.Context): String? {
        if (lp(app).getBoolean("pending", false)) return null
        val info = LifeBackupNative.write(app, lifeFile(app)) ?: return null
        val msg = "$info · made by BeyondStride"
        lp(app).edit().putLong("at", System.currentTimeMillis()).putString("info", msg)
            .putString("try", java.text.SimpleDateFormat("h:mm a", java.util.Locale.US).format(java.util.Date()) + ": " + msg).apply()
        return msg
    }
    /** For the nightly backup (no screen needed): a fresh Life file from the copy if it's ready and the file is over 20 min old. */
    fun refreshLifeQuietly(ctx: android.content.Context) {
        val app = ctx.applicationContext
        if (!LifeBackupNative.ready(app) || System.currentTimeMillis() - lifeAt(app) < 20 * 60_000L || lifeBusy) return
        try { exportLifeNative(app) } catch (e: Exception) { }
    }
    private fun exportLifeFromPage(act: Activity) {
        val w = get(act)
        // The page may still be starting (e.g. straight from Settings): wait for it, up to 40 seconds.
        fun attempt(n: Int) {
            w.evaluateJavascript("(window.ccNative&&ccNative.lifeBackup&&typeof load==='function'&&typeof getBooks==='function')?ccNative.lifeBackup():'wait'") { r ->
                if (r == null || r.contains("wait")) { if (n > 0) ui.postDelayed({ attempt(n - 1) }, 1000) else { lifeBusy = false; lifeFinished(act.applicationContext, "error: the Life tab didn't start") } }
            }
        }
        attempt(40)
        ui.postDelayed({ if (lifeBusy && System.currentTimeMillis() - lifeStarted >= 115_000L) { lifeBusy = false; lifeFinished(act.applicationContext, "error: took too long (no answer from the Life tab)") } }, 120_000L)
    }
    private fun lifeFinished(ctx: android.content.Context, msg: String) {
        val cb = lifeCb; lifeCb = null
        lp(ctx).edit().putString("try", java.text.SimpleDateFormat("h:mm a", java.util.Locale.US).format(java.util.Date()) + ": " + msg.take(160)).apply()
        if (msg.startsWith("error")) { lifeBusy = false; cb?.invoke(msg); return }
        val txt = synchronized(lifeBuf) { lifeBuf.toString().also { lifeBuf.setLength(0) } }
        Thread {
            try {
                // A backup was restored while this copy was being made: keep the restored file for the restore (audit fix #8).
                if (lp(ctx).getBoolean("pending", false)) throw IllegalStateException("restore pending")
                val tmp = java.io.File(ctx.filesDir, "life_backup.json.tmp"); tmp.writeText(txt)
                if (tmp.length() > 50) { tmp.renameTo(lifeFile(ctx)); lp(ctx).edit().putLong("at", System.currentTimeMillis()).putString("info", "$msg · made by the Life page").apply() }
            } catch (e: Exception) { }
            lifeBusy = false
            ui.post { cb?.invoke(msg) }
        }.start()
    }
    /** After a backup was restored: put the Life data back into the page (once), then it reloads. */
    /** Audit fix #1 follow-up (Dec 7 2026): Google backup and phone-to-phone transfer leave out app_webview/ (it holds the
     *  Command Center's ai_key), so on a phone set up from a backup or transfer the Life page starts empty while
     *  files/life_backup.json did come across. The marker lives in noBackupFilesDir, which is never backed up or transferred:
     *  if it's missing and there is no WebView storage yet but there is a Life backup file, the Life data is put back from
     *  that file the first time Life opens. An existing install (WebView storage present) just gets the marker. Called from
     *  BsApp.onCreate, before any WebView exists. */
    fun checkMovedPhone(ctx: android.content.Context) {
        try {
            val marker = java.io.File(ctx.noBackupFilesDir, "life_webview_marker")
            if (marker.exists()) return
            val hasWebStorage = java.io.File(ctx.applicationInfo.dataDir, "app_webview").exists()
            if (!hasWebStorage && lifeFile(ctx).length() > 0) markLifeRestorePending(ctx)
            marker.writeText(System.currentTimeMillis().toString())
        } catch (e: Exception) { }
    }
    fun markLifeRestorePending(ctx: android.content.Context) = lp(ctx).edit().putBoolean("pending", true).putInt("restoreTries", 0).remove("restoreErr").apply()
    // ── 🧘 Meditation timed on the watch (Nov 29 2026). The one Life thing the watch sends: date + minutes, nothing comes back. ──
    private fun mq(ctx: android.content.Context) = ctx.getSharedPreferences("ccmedit", 0)
    /** Keeps a watch session until the Life page is running, then adds it to the meditation log (see [flushMeditation]). */
    fun queueMeditation(ctx: android.content.Context, date: String, mins: Int, ts: Long) {
        val p = mq(ctx); val a = try { org.json.JSONArray(p.getString("q", "[]")) } catch (e: Exception) { org.json.JSONArray() }
        for (i in 0 until a.length()) if (a.optJSONObject(i)?.optLong("ts") == ts) return
        a.put(org.json.JSONObject().put("date", date).put("mins", mins).put("ts", ts))
        p.edit().putString("q", a.toString()).apply()
        android.os.Handler(android.os.Looper.getMainLooper()).post { flushMeditation(ctx.applicationContext) }
    }
    fun flushMeditation(ctx: android.content.Context) {
        val p = mq(ctx); val q = p.getString("q", "[]") ?: "[]"
        if (q == "[]") return
        // 🧘 Dec 25 2026: saved into BeyondStride's copy (the master) — no need to wait for the Life page.
        val list = try { org.json.JSONArray(q) } catch (e: Exception) { org.json.JSONArray() }
        val app = ctx.applicationContext
        Thread { if (LifeMedit.addWatch(app, list)) synchronized(this) {
            val ids = (0 until list.length()).map { list.optJSONObject(it)?.optLong("ts") }.toSet()
            val now = try { org.json.JSONArray(p.getString("q", "[]")) } catch (e: Exception) { org.json.JSONArray() }
            val left = org.json.JSONArray(); for (i in 0 until now.length()) now.optJSONObject(i)?.takeIf { it.optLong("ts") !in ids }?.let { left.put(it) }
            p.edit().putString("q", left.toString()).apply() } }.start()
    }
    @Suppress("unused") private fun flushMeditationViaPage(ctx: android.content.Context) {
        val w = web ?: return; val p = mq(ctx); val q = p.getString("q", "[]") ?: "[]"
        if (q == "[]") return
        w.evaluateJavascript("(window.ccNative&&ccNative.addMeditation)?ccNative.addMeditation(${org.json.JSONObject.quote(q)}):null") { r ->
            // Added (or already there): clear only what was sent, in case another session arrived meanwhile.
            if (r?.contains("ok") == true) {
                val sent = try { org.json.JSONArray(q) } catch (e: Exception) { org.json.JSONArray() }
                val ids = (0 until sent.length()).map { sent.optJSONObject(it)?.optLong("ts") }.toSet()
                val now = try { org.json.JSONArray(p.getString("q", "[]")) } catch (e: Exception) { org.json.JSONArray() }
                val left = org.json.JSONArray(); for (i in 0 until now.length()) now.optJSONObject(i)?.takeIf { it.optLong("ts") !in ids }?.let { left.put(it) }
                p.edit().putString("q", left.toString()).apply()
            }
        }
    }

    fun ready(act: Activity) {
        web?.let { try { it.evaluateJavascript(tokJs(), null) } catch (e: Exception) { } }
        checkStorage(act)
        web?.let { LifeStore.hook(act, it); LifeStore.sync(act, it); LifeWrite.flush(act, it) }
        flushMeditation(act.applicationContext)
        ChronicleLink.sync(act.applicationContext)
        LifeReviewUpgrade.check(act)
        if (!lp(act).getBoolean("pending", false) || (restoring && System.currentTimeMillis() - restoringAt < 120_000L)) return
        // Audit fix #8: "pending" is cleared only once the page says the restore worked. A failure keeps it pending, so the
        // next time the page is ready it tries again (life_backup.json isn't overwritten meanwhile: exportLife waits);
        // after 3 failed tries it gives up, keeps the restored file aside and shows the error in System health.
        restoring = true; restoringAt = System.currentTimeMillis()
        val app = act.applicationContext; val w = web ?: run { restoring = false; return }
        Thread {
            val txt = try { lifeFile(app).readText() } catch (e: Exception) { ui.post { restoreFailed(app, "couldn't read the backup's Life file (${e.message})") }; return@Thread }
            // 👑 Into BeyondStride's copy first (it's the master): the saved items count as BeyondStride's own, so the page is
            // filled from them even if its own restore below fails. Pictures/files go in through the page and come back as usual.
            try { org.json.JSONObject(txt).optJSONObject("localStorage")?.let { LifeStore.restoreLocal(app, it) } } catch (e: Throwable) { }
            ui.post {
                w.evaluateJavascript("window.ccNative&&ccNative.lifeRestoreStart()", null)
                // Parts never end between the two halves of an emoji (a surrogate pair), or that character would arrive broken.
                var i = 0; while (i < txt.length) { var e = minOf(txt.length, i + 400_000); if (e < txt.length && Character.isHighSurrogate(txt[e - 1])) e--
                    w.evaluateJavascript("ccNative.lifeRestorePart(${org.json.JSONObject.quote(txt.substring(i, e))})", null); i = e }
                w.evaluateJavascript("ccNative.lifeRestoreEnd()") { r ->
                    if (r?.contains("ok") == true) {
                        restoring = false
                        lp(app).edit().putBoolean("pending", false).putInt("restoreTries", 0).remove("restoreErr").apply()
                        android.widget.Toast.makeText(app, "🌱 Life data restored from the backup", android.widget.Toast.LENGTH_LONG).show()
                    } else restoreFailed(app, "the Life page answered ${r ?: "nothing"}")
                }
            }
        }.start()
    }
    @Volatile private var restoring = false
    private var restoringAt = 0L
    /** A Life restore attempt failed: try again next time (up to 3 tries), then give up and say so in System health. */
    private fun restoreFailed(app: android.content.Context, why: String) {
        restoring = false
        val tries = lp(app).getInt("restoreTries", 0) + 1
        val stamp = java.text.SimpleDateFormat("EEE h:mm a", java.util.Locale.US).format(java.util.Date())
        if (tries < 3) {
            lp(app).edit().putInt("restoreTries", tries).putString("restoreErr", "$stamp: try $tries of 3 failed ($why); trying again when Life opens").apply()
            android.widget.Toast.makeText(app, "Couldn't restore the Life data yet: $why. It will try again.", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        // Give up, but keep the restored data aside so the next normal Life save can't wipe it.
        try { lifeFile(app).takeIf { it.exists() }?.copyTo(java.io.File(app.filesDir, "life_backup_unrestored.json"), overwrite = true) } catch (e: Exception) { }
        lp(app).edit().putBoolean("pending", false).putInt("restoreTries", 0)
            .putString("restoreErr", "$stamp: gave up after 3 tries ($why). The backup's Life data is kept as life_backup_unrestored.json; restore the backup again to retry.").apply()
        android.widget.Toast.makeText(app, "Couldn't restore the Life data: $why", android.widget.Toast.LENGTH_LONG).show()
    }
    /** What went wrong with the last Life restore from a backup ("" when nothing did). For System health. */
    fun lifeRestoreErr(ctx: android.content.Context) = lp(ctx).getString("restoreErr", "") ?: ""

    // ── 💾 Storage heads-up: the Command Center's storage is about 10 MB; when full, new saves fail. ──
    fun storagePct(ctx: android.content.Context) = lp(ctx).getInt("pct", 0)
    private var storageAt = 0L
    fun checkStorage(act: Activity) {
        val now = System.currentTimeMillis(); if (now - storageAt < 30 * 60_000L) return; storageAt = now
        val app = act.applicationContext
        web?.evaluateJavascript("window.ccNative&&ccNative.storage?ccNative.storage():''") { r ->
            val o = LifeUi.obj(r) ?: return@evaluateJavascript
            val pct = o.optInt("pct"); lp(app).edit().putInt("pct", pct).apply()
            LifeTrim.maybe(app, pct)   // 💾 moves old days' big meal logs into the archive when the page is 70%+ full
            val today = java.time.LocalDate.now().toString()
            if (pct >= 80 && lp(app).getString("warned", "") != today) {
                lp(app).edit().putString("warned", today).apply()
                try {
                    val nm = app.getSystemService(android.app.NotificationManager::class.java) ?: return@evaluateJavascript
                    nm.createNotificationChannel(android.app.NotificationChannel("reminders", "Reminders", android.app.NotificationManager.IMPORTANCE_DEFAULT))
                    val pi = android.app.PendingIntent.getActivity(app, 961, Intent(app, RunSettingsActivity::class.java).putExtra("page", "life").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
                    nm.notify(961, android.app.Notification.Builder(app, "reminders").setSmallIcon(io.github.michealsizemore1.beyondstride.R.drawable.ic_stat_run)
                        .setContentTitle("🌱 Life storage is $pct% full").setContentText("When it's full, new saves fail. Tap to see what's taking the room.")
                        .setLocalOnly(true)   // phone only: Life never goes to the watch
                        .setContentIntent(pi).setAutoCancel(true).build())
                } catch (e: Exception) { }
            }
        }
    }
}
