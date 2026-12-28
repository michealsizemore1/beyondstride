package io.github.michealsizemore1.beyondstride.run

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import java.time.LocalDate

/**
 * 🌙 Full Daily AI Review for yesterday (Nov 22 2026). The phone writes a backup review at 11:50 PM from training, food
 * and sleep only. The fuller one (journal, Wellness, Bible study, habits, Library, Spiritual checks) used to be written
 * by the Command Center website and synced in; since the Life tab is disconnected, it's written here instead: the first
 * time the Life tab loads each day, if yesterday's review is empty or still just the phone's backup (and you haven't
 * edited it), a hidden copy of the page writes the full one with the Life tab's AI key. The Life tab you're using never
 * moves to another day.
 */
object LifeReviewUpgrade {
    private fun p(ctx: Context) = ctx.getSharedPreferences("lifereview", 0)
    private var running = false
    fun last(ctx: Context) = p(ctx).getString("last", "") ?: ""

    fun check(act: Activity) {
        val app = act.applicationContext; val today = LocalDate.now().toString()
        // Up to 3 tries a day, 20 minutes apart, while yesterday's review is still empty or just the phone's backup
        // (Nov 28 2026: one try a day wasn't enough when the first Life load came before the night's review).
        val tries = if (p(app).getString("triesDay", "") == today) p(app).getInt("tries", 0) else 0
        if (running || tries >= 3 || System.currentTimeMillis() - p(app).getLong("triedAt", 0L) < 20 * 60_000L) return
        p(app).edit().putString("triesDay", today).putInt("tries", tries + 1).putLong("triedAt", System.currentTimeMillis()).apply()
        val day = LocalDate.now().minusDays(1).toString()
        val main = try { CcEngine.get(act) } catch (e: Exception) { return }
        main.evaluateJavascript("window.ccNative&&ccNative.reviewNeeds?ccNative.reviewNeeds('$day'):'nopage'") { r ->
            if (r?.contains("yes") == true) fill(app, day) { }
            // Yesterday's review is already full: the job has done its part today (audit Dec 20 2026: it showed "missed").
            else if (r?.trim('"') == "no") SysHealth.mark(app, "fullreview")
        }
    }

    /** Writes [day]'s full review in a hidden copy of the page; [done] gets "done", "nokey", "busy" or what went wrong. */
    @SuppressLint("SetJavaScriptEnabled")
    fun fill(app: Context, day: String, done: (String) -> Unit) {
        if (running) { done("busy"); return }
        running = true
        val ui = Handler(Looper.getMainLooper())
        // 🔐 This hidden page's own BSNative token, given only to its main frame (see CcEngine.tokJs).
        val tok = CcEngine.newToken(); val tokJs = "window.__bsTok='$tok';"
        val w = WebView(app).apply {
            settings.javaScriptEnabled = true; settings.domStorageEnabled = true
            @Suppress("DEPRECATION") settings.databaseEnabled = true
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, req: WebResourceRequest) = CcEngine.serve(view.context, req.url)
                override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest) = !CcEngine.isBundled(view.context, req.url)
            }
            // Marks this as the app's copy, so the page doesn't sync with the website.
            addJavascriptInterface(object { @JavascriptInterface fun changed() {}
                @JavascriptInterface fun hasAiKey(): Boolean = LifeAiBridge.has(context)
                @JavascriptInterface fun aiStart(t: String?, id: String, body: String) { if (t != tok) return; LifeAiBridge.start(context, this@apply, id, body) }
                @JavascriptInterface fun aiResult(ok: Boolean, msg: String) { AiCheck.note(context.applicationContext, "life", ok, msg) } }, "BSNative")
        }
        fun finish(msg: String) {
            running = false
            p(app).edit().putString("last", "$day · $msg").apply()
            try { w.destroy() } catch (e: Exception) { }
            if (msg == "done") { CcEngine.notifyChanged(); SysHealth.mark(app, "fullreview") }
            try { done(msg) } catch (e: Exception) { }
        }
        var started = false
        w.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, req: WebResourceRequest) = CcEngine.serve(view.context, req.url)
            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest) = !CcEngine.isBundled(view.context, req.url)
            // Its renderer crashed (audit fix #14): end this try instead of letting the whole app close.
            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean { if (running) finish("page crashed"); return true }
            override fun onPageFinished(view: WebView, url: String) {
                try { view.evaluateJavascript(tokJs, null) } catch (e: Exception) { }
                if (started) return; started = true
                // Give the page a few seconds to set itself up, then write the review and wait (up to 3 minutes).
                // The page may still be starting on a slow phone: wait for it (up to ~25 s more) instead of failing at once.
                var waits = 0
                lateinit var go: Runnable
                go = Runnable {
                    w.evaluateJavascript(tokJs + "(window.ccNative&&ccNative.upgradeReview)?ccNative.upgradeReview('$day'):'nopage'") { r0 ->
                        if (r0?.contains("nopage") == true && ++waits < 12) { ui.postDelayed(go, 2000); return@evaluateJavascript }
                        if (r0?.contains("running") != true) { finish(r0?.trim('"')?.replace("nopage", "the Life page didn't start") ?: "error"); return@evaluateJavascript }
                        var n = 0
                        val poll = object : Runnable { override fun run() {
                            w.evaluateJavascript("window.__upg||''") { r ->
                                val st = r?.trim('"') ?: ""
                                if (st == "running" && ++n < 60) ui.postDelayed(this, 3000) else finish(if (st == "running") "timed out" else st)
                            }
                        } }
                        ui.postDelayed(poll, 3000)
                    }
                }
                ui.postDelayed(go, 5000)
            }
        }
        w.loadUrl(LifeActivity.CC_PAGE + (NutritionSync.linkPart(app).takeIf { it.isNotEmpty() }?.let { "#app=bs$it" } ?: ""))
        ui.postDelayed({ if (running && !started) finish("page didn't load") }, 60_000)
    }
}
