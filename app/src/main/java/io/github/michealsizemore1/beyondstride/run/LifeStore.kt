package io.github.michealsizemore1.beyondstride.run

import android.app.Activity
import android.content.Context
import android.webkit.WebView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/**
 * 🌱 BeyondStride's own copy of the Life data — stage 1 of making the Life tab independent of the Command Center code
 * (owner's request, Dec 4 2026: "start the process, but don't remove anything yet").
 *
 * The Command Center (assets/cc, running hidden behind the Life tab) is still the one in charge: it keeps its data in its
 * own storage and nothing about that changes. assets/life/life-mirror.js listens to every save it makes and sends it here;
 * this keeps the same items as files on the phone (files/life_data, one file per item + index.json of length:hash).
 * [sync] compares both sides by length+hash and re-copies anything missing or different, and drops items the Command
 * Center no longer has, so the copy always matches. Never the AI key or secrets (same rule as the Life backup).
 * Later stages will read from here instead of the Command Center, one area at a time.
 */
object LifeStore {
    private val ex = Executors.newSingleThreadExecutor()
    @Volatile private var index: MutableMap<String, String>? = null
    private fun dir(ctx: Context) = File(ctx.applicationContext.filesDir, "life_data").apply { mkdirs() }
    private fun idxFile(ctx: Context) = File(dir(ctx), "index.json")
    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences("lifestore", 0)
    private fun name(k: String) = java.security.MessageDigest.getInstance("SHA-1").digest(k.toByteArray()).joinToString("") { "%02x".format(it) }
    /** Same as the page's: length + Java/JS string hash (UTF-16), so both sides compare exactly. */
    fun hc(s: String) = "${s.length}:${s.hashCode()}"
    /** Items from the picture/file and journal stores (IndexedDB) start with this; their value is JSON [key, value]. */
    const val IDB = "\u0001idb|"
    @Volatile private var webRef: java.lang.ref.WeakReference<WebView>? = null

    private fun idx(ctx: Context): MutableMap<String, String> = index ?: synchronized(this) {
        // Concurrent map (audit fix N4): the copy's thread writes it while screens on the main thread read and loop over it.
        index ?: java.util.concurrent.ConcurrentHashMap<String, String>().also { m ->
            try { JSONObject(idxFile(ctx).readText()).let { o -> o.keys().forEach { k -> m[k] = o.getString(k) } } } catch (e: Exception) { }
            index = m }
    }
    private fun saveIdx(ctx: Context) {
        val tmp = File(dir(ctx), "index.json.tmp")
        try { tmp.writeText(JSONObject(idx(ctx) as Map<*, *>).toString()); tmp.renameTo(idxFile(ctx)) } catch (e: Exception) { }
    }
    private fun write(ctx: Context, k: String, v0: String?, fromPage: Boolean = true) {
        val f = File(dir(ctx), name(k))
        // ✍️ Step 2 (Dec 10 2026): a day's planner arriving from the page keeps any newer change BeyondStride saved itself
        // that the page hasn't taken yet (LifeWrite).
        val v = if (fromPage && v0 != null && (k.startsWith("planner_") || k == "habits2_state" || k == "journal_calendar_events" || k == "library_books" || LifeWrite.isReviewKey(k) || LifeWrite.isStudyKey(k))) LifeWrite.overlay(ctx, k, v0) else v0
        if (v == null) { f.delete(); idx(ctx).remove(k); return }
        val tmp = File(dir(ctx), name(k) + ".tmp")
        // An IndexedDB record is compared by the page's cheap stand-in hash (Blobs by type + size, audit fix #14), so keep
        // the hash the page listed for it; anything else keeps the hash of its value.
        tmp.writeText(v); tmp.renameTo(f); idx(ctx)[k] = (if (k.startsWith(IDB)) idbSig.remove(k) else null) ?: hc(v)
    }
    /** IndexedDB records asked for by [idbManifest] → the hash the page listed for each, used when the record arrives. */
    private val idbSig = java.util.concurrent.ConcurrentHashMap<String, String>()

    // ── Never secrets (audit fix N14): the same name rule as the Life backup and life-mirror.js, plus any value holding an
    // Anthropic key. Such an item is dropped from the copy instead of saved. (IndexedDB items are named by record, not by
    // setting, so only their value is checked.)
    private val SECRET = Regex("api[_-]?key|apikey|secret|token|password|service_role")
    fun safeName(k: String): Boolean { if (k.startsWith(IDB)) return true
        val l = k.lowercase(); if (l.isEmpty()) return false
        if (l == "ai_key" || l.startsWith("sb-") || l.startsWith("journal_cloud_") || l.startsWith("journal_google_")) return false
        return !SECRET.containsMatchIn(l) }
    private fun safeValue(v: String?) = v == null || !v.contains("sk-ant-")

    // ── From the page (BSNative) ──
    fun put(ctx: Context, json: String) = ex.execute {
        try { val o = JSONObject(json); o.keys().forEach { k -> val v = if (o.isNull(k)) null else o.getString(k)
                write(ctx, k, if (safeName(k) && safeValue(v)) v else null) }; saveIdx(ctx)
            p(ctx).edit().putLong("put", System.currentTimeMillis()).apply() } catch (e: Exception) { }
    }
    private var bigKey: String? = null; private val big = StringBuilder()
    fun bigStart(k: String) = synchronized(big) { bigKey = k; big.setLength(0) }
    fun bigPart(s: String) = synchronized(big) { big.append(s) }
    fun bigEnd(ctx: Context, hash: String) { val (k, v) = synchronized(big) { (bigKey to big.toString()).also { bigKey = null; big.setLength(0) } }
        if (k == null || hc(v) != hash) return   // a broken transfer: the next check copies it again
        ex.execute { try { write(ctx, k, if (safeName(k) && safeValue(v)) v else null); saveIdx(ctx) } catch (e: Exception) { } } }

    /** ✍️ BeyondStride saving a Life item itself (LifeWrite): read → change → write, on the copy's thread, in order with the page's saves. */
    fun edit(ctx: Context, k: String, f: (String?) -> String?) = ex.execute {
        try { val nv = f(get(ctx, k)); if (nv != null && safeName(k) && safeValue(nv)) { write(ctx, k, nv, fromPage = false); saveIdx(ctx) } } catch (e: Exception) { } }

    // ── Reading (for later stages) ──
    fun get(ctx: Context, k: String): String? = try { File(dir(ctx), name(k)).takeIf { it.exists() }?.readText() } catch (e: Exception) { null }
    fun keys(ctx: Context): Set<String> = idx(ctx).keys.filter { !it.startsWith(IDB) }.toSet()
    /** Records of one IndexedDB store: key (as JSON) → the record's JSON [key, value]. */
    fun idbKeys(ctx: Context, db: String, store: String): List<String> = "$IDB$db|$store|".let { pre -> idx(ctx).keys.filter { it.startsWith(pre) }.map { it.removePrefix(pre) } }
    fun count(ctx: Context) = idx(ctx).keys.count { !it.startsWith(IDB) }
    /** Every IndexedDB record's item name (for the Life backup made from the copy). */
    fun idbAll(ctx: Context): List<String> = idx(ctx).keys.filter { it.startsWith(IDB) }
    /** When the picture/file stores were last compared with the page. */
    fun idbOkAt(ctx: Context) = p(ctx).getLong("idbOk", 0L)
    fun idbInStep(ctx: Context) = p(ctx).getBoolean("idbInStep", false)
    /** The last localStorage check found the copy exactly like the page (nothing re-copied or removed) and how many items it had. */
    fun inStep(ctx: Context) = p(ctx).getBoolean("inStep", false)
    fun pageItems(ctx: Context) = p(ctx).getInt("pageItems", -1)
    /** Runs [block] on the copy's own thread (after every save already handed over) and waits up to [ms]. Never call it from that thread. */
    fun <T> onCopy(ms: Long, block: () -> T): T? = try { ex.submit(java.util.concurrent.Callable { block() }).get(ms, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (e: Exception) { null }
    fun idbCount(ctx: Context) = idx(ctx).keys.count { it.startsWith(IDB) }
    fun bytes(ctx: Context) = dir(ctx).listFiles()?.sumOf { it.length() } ?: 0L
    /** When the last check found both sides matching (or fixed them). */
    fun lastOk(ctx: Context) = p(ctx).getLong("ok", 0L)
    fun lastInfo(ctx: Context) = listOf(p(ctx).getString("info", "") ?: "", p(ctx).getString("idbinfo", "") ?: "").filter { it.isNotBlank() }.joinToString(" · ")

    /** The page's list of IndexedDB records (key → length:hash): drop what's gone, ask for what's new or changed. */
    fun idbManifest(ctx: Context, json: String) = ex.execute {
        val o = try { JSONObject(json) } catch (e: Exception) { p(ctx).edit().putString("idbinfo", "files: " + json.take(80)).apply(); return@execute }
        // Audit fix #14: the page now sends {v:2, m:{key→hash}, dbs:{db:{names:[stores], ok:[stores read completely]}}}.
        // Missing records are dropped only from stores that were read completely (or no longer exist), so a store that
        // timed out keeps its copy. The old shape (just key→hash, everything read) still works as before.
        val v2 = o.optInt("v") == 2 && o.optJSONObject("m") != null
        val m = if (v2) o.getJSONObject("m") else o
        val dbs = if (v2) o.optJSONObject("dbs") ?: JSONObject() else null
        fun droppable(k: String): Boolean {
            if (dbs == null) return true
            val parts = k.removePrefix(IDB).split('|', limit = 3); if (parts.size < 3) return false
            val d = dbs.optJSONObject(parts[0]) ?: return false   // that database wasn't read: leave its records alone
            fun has(a: JSONArray?, s: String) = a != null && (0 until a.length()).any { a.optString(it) == s }
            return has(d.optJSONArray("ok"), parts[1]) || !has(d.optJSONArray("names"), parts[1])
        }
        if (idbSig.size > 20_000) idbSig.clear()   // never grows without end if asked-for records keep not arriving
        val have = idx(ctx)
        val need = JSONArray(); m.keys().forEach { k -> val h = m.getString(k); if (have[k] != h) { need.put(k); idbSig[k] = h } }
        val gone = have.keys.filter { it.startsWith(IDB) && !m.has(it) && droppable(it) }
        gone.forEach { write(ctx, it, null) }; if (gone.isNotEmpty()) saveIdx(ctx)
        p(ctx).edit().putLong("idbOk", System.currentTimeMillis()).putBoolean("idbInStep", need.length() + gone.size == 0).putString("idbinfo", "${m.length()} journal/picture/file records" +
            (if (need.length() + gone.size == 0) " · all match" else " · re-copied ${need.length()}, removed ${gone.size}")).apply()
        val w = webRef?.get() ?: return@execute
        if (need.length() == 0) return@execute
        CcEngine.ui.post { w.evaluateJavascript("window.__bsmIdbSend?__bsmIdbSend(${JSONObject.quote(need.toString())}):''", null) }
    }

    /** Runs [block] on the copy's own thread, after every save already handed over (so it sees them). */
    fun after(block: () -> Unit) = ex.execute { try { block() } catch (e: Exception) { } }
    /** Installs the save listener in the Command Center page if this page load doesn't have it yet (cheap; every CcEngine.ready). */
    fun hook(act: Activity, web: WebView) {
        web.evaluateJavascript("window.__bsm?1:0") { r -> if (r?.contains("1") == true) return@evaluateJavascript
            val js = try { act.assets.open("life/life-mirror.js").bufferedReader().readText() } catch (e: Exception) { return@evaluateJavascript }
            web.evaluateJavascript(js, null) }
    }
    // ── Hooking up and checking ──
    private var syncAt = 0L
    /** Installs the listener in the Command Center page (once per page load) and checks the copy (at most every 10 min unless [force]). */
    fun sync(act: Activity, web: WebView, force: Boolean = false, done: (String) -> Unit = {}) {
        val now = System.currentTimeMillis(); if (!force && now - syncAt < 10 * 60_000L) return; syncAt = now
        val app = act.applicationContext; webRef = java.lang.ref.WeakReference(web)
        val js = try { act.assets.open("life/life-mirror.js").bufferedReader().readText() } catch (e: Exception) { return }
        web.evaluateJavascript(js) { r ->
            if (r?.contains("ok") != true && r?.contains("already") != true) { done("not ready"); return@evaluateJavascript }
            web.evaluateJavascript("window.__bsmManifest?__bsmManifest():''") { mr ->
                val m = try { JSONObject(LifeUi.str(mr)) } catch (e: Exception) { null } ?: run { done("no answer"); return@evaluateJavascript }
                ex.execute {
                    val have = idx(app)
                    val need = JSONArray(); m.keys().forEach { k -> if (have[k] != m.getString(k)) need.put(k) }
                    val gone = have.keys.filter { !it.startsWith(IDB) && !m.has(it) }
                    gone.forEach { write(app, it, null) }; if (gone.isNotEmpty()) saveIdx(app)
                    val info = "${m.length()} items" + (if (need.length() + gone.size == 0) " · all match" else " · re-copied ${need.length()}, removed ${gone.size}")
                    p(app).edit().putLong("ok", System.currentTimeMillis()).putString("info", info)
                        .putBoolean("inStep", need.length() + gone.size == 0).putInt("pageItems", m.length()).apply()
                    if (need.length() > 0) CcEngine.ui.post { web.evaluateJavascript("window.__bsmSend?__bsmSend(${JSONObject.quote(need.toString())}):''", null) }
                    CcEngine.ui.post { done(info) }
                    // Then the picture/file and journal stores (heavier: at most every 30 minutes).
                    if (force || now - p(app).getLong("idbAsk", 0L) > 30 * 60_000L) { p(app).edit().putLong("idbAsk", now).apply()
                        CcEngine.ui.post { web.evaluateJavascript("window.__bsmIdb?__bsmIdb():''", null) } }
                }
            }
        }
    }
}
