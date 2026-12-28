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
 * 👑 Since Dec 25 2026 this copy is the master (see "BeyondStride's copy is the master" below); the Command Center page
 * (assets/cc, hidden behind the Life tab) only draws the screens it still draws and is kept filled from here. assets/life/life-mirror.js listens to every save it makes and sends it here;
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
        if (v == null) { f.delete(); idx(ctx).remove(k); if (local(ctx).remove(k) != null) saveLocal(ctx); return }
        val tmp = File(dir(ctx), name(k) + ".tmp")
        // An IndexedDB record is compared by the page's cheap stand-in hash (Blobs by type + size, audit fix #14), so keep
        // the hash the page listed for it; anything else keeps the hash of its value.
        tmp.writeText(v); tmp.renameTo(f); idx(ctx)[k] = (if (k.startsWith(IDB)) idbSig.remove(k) else null) ?: hc(v)
        // 👑 Which items BeyondStride changed that the page hasn't saved back yet: those win over the page at [sync].
        if (!k.startsWith(IDB)) { val lm = local(ctx); val changed = if (fromPage) lm.remove(k) != null else { lm[k] = System.currentTimeMillis(); true }
            if (changed) saveLocal(ctx) }
    }
    // ── 👑 BeyondStride's copy is the master (Dec 25 2026, owner: "move everything over to BeyondStride without backing stuff up
    // to the old Command Center"). The page's own saves still arrive through life-mirror.js and are taken as they come; at
    // [sync] an item BeyondStride changed itself (and the page hasn't saved since) or one the page lost is put back INTO the
    // page, and nothing is ever deleted from the copy just because the page doesn't have it (an emptied page used to empty
    // the copy too). Only a removal the page makes while running (removeItem through the mirror) removes an item. ──
    private var localMap: HashMap<String, Long>? = null
    private fun localFile(ctx: Context) = File(dir(ctx), "local.json")
    private fun local(ctx: Context): HashMap<String, Long> = localMap ?: HashMap<String, Long>().also { m ->
        try { JSONObject(localFile(ctx).readText()).let { o -> o.keys().forEach { m[it] = o.getLong(it) } } } catch (e: Exception) { }
        localMap = m }
    private fun saveLocal(ctx: Context) { try { val t = File(dir(ctx), "local.json.tmp"); t.writeText(JSONObject(local(ctx) as Map<*, *>).toString()); t.renameTo(localFile(ctx)) } catch (e: Exception) { } }
    /** Puts a backup's saved items into the copy (as BeyondStride's own, so they win over the page). On the copy's thread. */
    fun restoreLocal(ctx: Context, ls: JSONObject) = ex.execute {
        try { ls.keys().forEach { k -> val v = ls.optString(k, null) ?: return@forEach; if (!k.startsWith(IDB) && safeName(k) && safeValue(v)) write(ctx, k, v, fromPage = false) }; saveIdx(ctx) } catch (e: Exception) { } }
    /** When the page was last reloaded after a big put-back (at most once an hour, so a full page can't reload-loop). */
    @Volatile private var reloadAt = 0L
    /** Sends [keys]' values from the copy into the page's storage (big ones in parts), then lets the page re-read.
     *  [done] (main thread) gets the keys the page really holds afterwards (a full page's setItem fails quietly). */
    private fun pushToPage(ctx: Context, web: WebView, keys: List<String>, done: ((Set<String>) -> Unit)? = null) {
        if (keys.isEmpty()) return
        val calls = ArrayList<String>(); calls += "window.__bsOk=[]"
        keys.forEach { k -> val v = get(ctx, k) ?: return@forEach
            val kq = JSONObject.quote(k)
            val ok = "var __g=localStorage.getItem($kq);if(__g!==null&&__g.length===${v.length})window.__bsOk.push($kq)"
            if (v.length <= 300_000) calls += "try{localStorage.setItem($kq,${JSONObject.quote(v)});$ok}catch(e){}"
            else { calls += "window.__bsPB=''"
                var i = 0; while (i < v.length) { var e = minOf(v.length, i + 300_000); if (e < v.length && Character.isHighSurrogate(v[e - 1])) e--
                    calls += "window.__bsPB+=${JSONObject.quote(v.substring(i, e))}"; i = e }
                calls += "try{localStorage.setItem($kq,window.__bsPB);$ok}catch(e){}window.__bsPB=null" } }
        val many = keys.size > 30
        CcEngine.ui.post {
            calls.forEach { c -> try { web.evaluateJavascript(c, null) } catch (e: Exception) { } }
            try { web.evaluateJavascript("JSON.stringify(window.__bsOk||[])") { r ->
                val ok = HashSet<String>()
                try { val a = JSONArray(LifeUi.str(r)); for (i in 0 until a.length()) ok += a.getString(i) } catch (e: Exception) { }
                // Many items (an emptied page): reload it so everything it holds in memory starts from the restored data —
                // only when something really went in, and at most once an hour.
                val now = System.currentTimeMillis()
                val reload = many && ok.isNotEmpty() && now - reloadAt > 60 * 60_000L
                if (reload) reloadAt = now
                try { web.evaluateJavascript(if (reload) "setTimeout(function(){location.reload()},500)" else "try{if(typeof load==='function')load()}catch(e){}", null) } catch (e: Exception) { }
                try { done?.invoke(ok) } catch (e: Exception) { }
            } } catch (e: Exception) { }
        }
    }
    /** After saves already handed to the copy's thread, sends [k]'s value into the open page (if any) so its screens see it now. */
    fun pushSoon(ctx: Context, web: WebView?, k: String, after: String? = null, done: (() -> Unit)? = null) = ex.execute {
        try { if (web != null) pushToPage(ctx, web, listOf(k)) } catch (e: Exception) { }
        CcEngine.ui.post { if (web != null && after != null) try { web.evaluateJavascript("try{$after}catch(e){}") { done?.invoke() } } catch (e: Exception) { done?.invoke() } else done?.invoke() } }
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

    // ── Real deletions in the picture/file/journal stores (life-mirror.js → BSNative.lsIdbGone): record name → when, or
    // "<db>|<store>|*" for a clear / key range. Kept 3 days, so [idbManifest] lets those records go instead of putting them back. ──
    private fun goneMap(ctx: Context): JSONObject = try { JSONObject(p(ctx).getString("idbGone", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
    fun idbGone(ctx: Context, db: String, store: String, keyJson: String) = ex.execute {
        try { if (db.isEmpty() || store.isEmpty() || db.contains('|') || store.contains('|')) return@execute
            val o = goneMap(ctx); val now = System.currentTimeMillis()
            o.put("$IDB$db|$store|" + (if (keyJson.isEmpty()) "*" else keyJson), now)
            val old = ArrayList<String>(); o.keys().forEach { k -> if (now - o.optLong(k) > 3 * 86_400_000L) old += k }
            old.forEach { o.remove(it) }
            p(ctx).edit().putString("idbGone", o.toString()).apply() } catch (e: Exception) { } }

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
        // 👑 A store the page read completely but found EMPTY (or no longer has) while the copy has records = the page lost
        // them: they're put back into the page instead of being dropped from the copy. Records missing from a store that
        // still has others were deleted in the page on purpose, so they go.
        val pageN = HashMap<String, Int>(); m.keys().forEach { k -> val pp = k.removePrefix(IDB).split('|', limit = 3); if (pp.size == 3) { val ds = pp[0] + "|" + pp[1]; pageN[ds] = (pageN[ds] ?: 0) + 1 } }
        val missing = have.keys.filter { it.startsWith(IDB) && !m.has(it) && droppable(it) }
        // A record the page deleted on purpose (recorded by the mirror) goes even when it was the store's last one.
        val goneRec = goneMap(ctx)
        fun deleted(k: String): Boolean { if (goneRec.has(k)) return true
            val pp = k.removePrefix(IDB).split('|', limit = 3); return pp.size == 3 && goneRec.has("$IDB${pp[0]}|${pp[1]}|*") }
        val (back, gone) = missing.partition { k -> val pp = k.removePrefix(IDB).split('|', limit = 3); dbs != null && (pageN[pp[0] + "|" + pp[1]] ?: 0) == 0 && !deleted(k) }
        gone.forEach { write(ctx, it, null) }; if (gone.isNotEmpty()) saveIdx(ctx)
        if (back.isNotEmpty()) idbBack(ctx, back)
        p(ctx).edit().putLong("idbOk", System.currentTimeMillis()).putBoolean("idbInStep", need.length() + gone.size == 0).putString("idbinfo", "${m.length()} journal/picture/file records" +
            (if (need.length() + gone.size == 0) " · all match" else " · re-copied ${need.length()}, removed ${gone.size}")).apply()
        val w = webRef?.get() ?: return@execute
        if (need.length() == 0) return@execute
        CcEngine.ui.post { w.evaluateJavascript("window.__bsmIdbSend?__bsmIdbSend(${JSONObject.quote(need.toString())}):''", null) }
    }

    /** Puts picture/file/journal records the page lost back into it (through its restore, which reloads the page). */
    private fun idbBack(ctx: Context, keys: List<String>) {
        val w = webRef?.get() ?: return
        val groups = LinkedHashMap<String, LinkedHashMap<String, StringBuilder>>()
        keys.forEach { k -> val pp = k.removePrefix(IDB).split('|', limit = 3); if (pp.size < 3) return@forEach
            val v = get(ctx, k)?.trim()?.takeIf { it.startsWith("[") && it.endsWith("]") && !it.contains("sk-ant-") } ?: return@forEach
            val sb = groups.getOrPut(pp[0]) { LinkedHashMap() }.getOrPut(pp[1]) { StringBuilder() }; if (sb.isNotEmpty()) sb.append(','); sb.append(v) }
        if (groups.isEmpty()) return
        val txt = "{\"format\":\"beyondstride-life-backup\",\"version\":2,\"localStorage\":{},\"indexedDB\":{" +
            groups.entries.joinToString(",") { (db, st) -> JSONObject.quote(db) + ":{" + st.entries.joinToString(",") { (n, sb) -> JSONObject.quote(n) + ":[" + sb + "]" } + "}" } + "}}"
        p(ctx).edit().putString("idbBack", "${keys.size} records put back " + java.text.SimpleDateFormat("MMM d h:mm a", java.util.Locale.US).format(java.util.Date())).apply()
        CcEngine.ui.post {
            w.evaluateJavascript("window.ccNative&&ccNative.lifeRestoreStart()", null)
            var i = 0; while (i < txt.length) { var e = minOf(txt.length, i + 400_000); if (e < txt.length && Character.isHighSurrogate(txt[e - 1])) e--
                w.evaluateJavascript("ccNative.lifeRestorePart(${JSONObject.quote(txt.substring(i, e))})", null); i = e }
            w.evaluateJavascript("ccNative.lifeRestoreEnd()", null)
        }
    }

    /** Runs [block] on the copy's own thread, after every save already handed over (so it sees them). */
    fun after(block: () -> Unit) = ex.execute { try { block() } catch (e: Exception) { } }
    /** Installs the save listener in the Command Center page if this page load doesn't have it yet (cheap; every CcEngine.ready). */
    fun hook(act: Activity, web: WebView) {
        web.evaluateJavascript("window.__bsm?1:0") { r -> if (r?.contains("1") == true) return@evaluateJavascript
            val js = try { act.assets.open("life/life-mirror.js").bufferedReader().readText() } catch (e: Exception) { return@evaluateJavascript }
            web.evaluateJavascript(CcEngine.tokJs() + js, null) }
    }
    // ── Hooking up and checking ──
    private var syncAt = 0L
    /** Installs the listener in the Command Center page (once per page load) and checks the copy (at most every 10 min unless [force]). */
    fun sync(act: Activity, web: WebView, force: Boolean = false, done: (String) -> Unit = {}) {
        val now = System.currentTimeMillis(); if (!force && now - syncAt < 10 * 60_000L) return; syncAt = now
        val app = act.applicationContext; webRef = java.lang.ref.WeakReference(web)
        val js = try { act.assets.open("life/life-mirror.js").bufferedReader().readText() } catch (e: Exception) { return }
        // 🔐 The page load's BSNative token goes in first (the mirror reads it at each call).
        web.evaluateJavascript(CcEngine.tokJs() + js) { r ->
            if (r?.contains("ok") != true && r?.contains("already") != true) { done("not ready"); return@evaluateJavascript }
            web.evaluateJavascript("window.__bsmManifest?__bsmManifest():''") { mr ->
                val m = try { JSONObject(LifeUi.str(mr)) } catch (e: Exception) { null } ?: run { done("no answer"); return@evaluateJavascript }
                ex.execute {
                    val have = idx(app); val lm = local(app)
                    // From the page: items only it has, and items it changed itself (BeyondStride didn't change them since).
                    val need = JSONArray(); val push = ArrayList<String>()
                    m.keys().forEach { k -> val mine = have[k]
                        if (mine == null) need.put(k) else if (mine != m.getString(k)) { if (lm.containsKey(k)) push += k else need.put(k) } }
                    // Items the page doesn't have: put back into the page. Only once the page CONFIRMED it stored one
                    // (gonePushed) and then drops it again on its own (one of its tidy-ups before the listener was on) does
                    // the copy let it go. Never an item BeyondStride changed itself that the page hasn't saved back, and
                    // never while the page's storage is nearly full (its saves fail there).
                    val pr = p(app); val again = (pr.getStringSet("gonePushed", emptySet()) ?: emptySet()).toMutableSet()
                    val full = CcEngine.storagePct(app) >= 95
                    val drop = ArrayList<String>(); val missing = ArrayList<String>()
                    have.keys.filter { !it.startsWith(IDB) && !m.has(it) }.forEach { k ->
                        if (k in again && !lm.containsKey(k) && !full) drop += k else { push += k; missing += k } }
                    again.removeAll { m.has(it) || it in drop }
                    drop.forEach { write(app, it, null) }; if (drop.isNotEmpty()) saveIdx(app)
                    val info = "${have.keys.count { !it.startsWith(IDB) }} items" + (if (need.length() + push.size + drop.size == 0) " · page in step" else " · from the page ${need.length()}, put back into the page ${push.size}" + (if (drop.isNotEmpty()) ", let go ${drop.size}" else ""))
                    pr.edit().putLong("ok", System.currentTimeMillis()).putString("info", info).putStringSet("gonePushed", again)
                        .putBoolean("inStep", true).putInt("pageItems", m.length()).apply()
                    pushToPage(app, web, push) { ok -> val conf = missing.filter { it in ok }
                        // Only put-backs the page confirmed count; the rest are simply put back again next time.
                        if (conf.isNotEmpty()) ex.execute { try { val s = (p(app).getStringSet("gonePushed", emptySet()) ?: emptySet()).toMutableSet()
                            s.addAll(conf); p(app).edit().putStringSet("gonePushed", s).apply() } catch (e: Exception) { } } }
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
