package io.github.michealsizemore1.beyondstride.run

import android.app.Activity
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * 🤖 AI check (Dec 3 2026), shown in Settings → System health.
 * Every AI call in the app notes whether it worked (phone only, nothing sent anywhere; never the key itself), and
 * "Test AI now" asks each model a tiny question so a problem shows up here instead of as a blank Coach answer.
 * Two areas: "app" = BeyondStride's own AI (Coach, Day Review, food, scans, plans) with the app's Anthropic key, and
 * "life" = the Life tab (Daily AI Review, weekly review, Bible, journal), which uses the Life tab's own key.
 */
object AiCheck {
    private fun p(ctx: Context) = ctx.getSharedPreferences("aicheck", 0)

    /** Records one AI call's result. Safe from any thread. */
    fun note(ctx: Context, area: String, ok: Boolean, msg: String = "") { try {
        val e = p(ctx).edit()
        if (ok) e.putLong("${area}_ok", System.currentTimeMillis())
        else e.putLong("${area}_errAt", System.currentTimeMillis()).putString("${area}_err", msg.take(200))
        e.apply()
    } catch (e: Exception) { } }
    fun lastOk(ctx: Context, area: String) = p(ctx).getLong("${area}_ok", 0L)
    fun lastErrAt(ctx: Context, area: String) = p(ctx).getLong("${area}_errAt", 0L)
    fun lastErr(ctx: Context, area: String) = p(ctx).getString("${area}_err", "") ?: ""
    /** The most recent call failed. */
    fun failing(ctx: Context, area: String) = lastErrAt(ctx, area) > lastOk(ctx, area)

    class Result(val name: String, val ok: Boolean, val detail: String, val ms: Long)
    fun lastTest(ctx: Context): Pair<Long, List<Result>> = try {
        val o = JSONObject(p(ctx).getString("test", "{}") ?: "{}"); val a = o.optJSONArray("r") ?: JSONArray()
        o.optLong("at") to (0 until a.length()).map { a.getJSONObject(it).let { r -> Result(r.optString("n"), r.optBoolean("ok"), r.optString("d"), r.optLong("ms")) } }
    } catch (e: Exception) { 0L to emptyList() }

    private fun timed(name: String, block: () -> String): Result {
        val t0 = System.currentTimeMillis()
        return try { Result(name, true, block(), System.currentTimeMillis() - t0) }
        catch (e: Exception) { Result(name, false, e.message ?: e.javaClass.simpleName, System.currentTimeMillis() - t0) }
    }

    /** Runs the test. [act] is used to reach the Life tab's page. Call off the main thread; [done] runs on it. */
    fun test(act: Activity, done: (List<Result>) -> Unit) {
        val app = act.applicationContext
        val res = mutableListOf<Result>()
        if (!AiFood.hasKey(app)) res += Result("App AI key", false, "No Anthropic key saved. Settings → AI key.", 0)
        else {
            res += timed("Haiku 5.5 · food, scans, Fuel, run notes") {
                val t = AiFood.askText(app, "Reply with exactly the word OK.", 50)
                if (!t.contains("OK", true)) throw Exception("Unexpected answer: ${t.take(60)}"); "Answered"
            }
            res += timed("Sonnet 5.5 · Coach, Day Review") {
                val t = AiFood.askChat(app, "You are a test.", JSONArray().put(JSONObject().put("role", "user")
                    .put("content", "Return ONLY this JSON object: {\"wins\":\"ok\",\"improve\":\"ok\"}")), 200)
                val o = AiFood.jsonLoose(t); if (o.optString("wins").isEmpty()) throw Exception("Answer couldn't be read: ${t.take(60)}"); "Answered and the review format reads correctly"
            }
        }
        // The Life tab: run a tiny request inside its page (its own key, its own code path).
        val lock = Object(); var life: Result? = null; val t0 = System.currentTimeMillis()
        act.runOnUiThread {
            try {
                val w = CcEngine.get(act)
                var tries = 0
                fun go() {
                    w.evaluateJavascript("(function(){if(typeof journalProtectedFunction!=='function')return 'wait';" +
                        "if(!journalAIKey())return 'nokey';" +
                        "journalProtectedFunction({model:'claude-haiku-5-5',max_tokens:50,messages:[{role:'user',content:'Reply with exactly the word OK.'}]})" +
                        ".then(function(d){var t=(d.content&&d.content[0]&&d.content[0].text)||'';window.__aiTest=t?'ok:'+t:'err:empty answer';})" +
                        ".catch(function(e){window.__aiTest='err:'+(e&&e.message||e);});window.__aiTest='';return 'started';})()") { r ->
                        when {
                            r.contains("wait") && tries++ < 30 -> CcEngine.ui.postDelayed({ go() }, 500)
                            r.contains("nokey") -> synchronized(lock) { life = Result("Life tab AI · Daily AI Review, Bible", false, "No AI key in the Life tab. Life → Settings → AI key.", 0); lock.notifyAll() }
                            r.contains("started") -> { var polls = 0
                                fun poll() { w.evaluateJavascript("window.__aiTest||''") { v -> val s = v.trim('"')
                                    if (s.isEmpty() && polls++ < 90) CcEngine.ui.postDelayed({ poll() }, 500)
                                    else synchronized(lock) {
                                        life = Result("Life tab AI · Daily AI Review, Bible", s.startsWith("ok:"), if (s.startsWith("ok:")) "Answered" else s.removePrefix("err:").ifEmpty { "No answer within 45 s" }, System.currentTimeMillis() - t0)
                                        lock.notifyAll() } } }
                                poll() }
                            else -> synchronized(lock) { life = Result("Life tab AI · Daily AI Review, Bible", false, "The Life page didn't load", 0); lock.notifyAll() }
                        }
                    }
                }
                go()
            } catch (e: Exception) { synchronized(lock) { life = Result("Life tab AI · Daily AI Review, Bible", false, e.message ?: "Couldn't open the Life page", 0); lock.notifyAll() } }
        }
        synchronized(lock) { val end = System.currentTimeMillis() + 70_000; while (life == null && System.currentTimeMillis() < end) lock.wait(1000) }
        res += life ?: Result("Life tab AI · Daily AI Review, Bible", false, "No answer in time", 70_000)
        act.runOnUiThread { try { CcEngine.release(act) } catch (e: Exception) { } }
        res.forEach { r -> if (r.name.startsWith("Life")) note(app, "life", r.ok, r.detail) else if (r.ms > 0) note(app, "app", r.ok, r.detail) }
        p(app).edit().putString("test", JSONObject().put("at", System.currentTimeMillis()).put("r", JSONArray().apply {
            res.forEach { put(JSONObject().put("n", it.name).put("ok", it.ok).put("d", it.detail).put("ms", it.ms)) } }).toString()).apply()
        act.runOnUiThread { done(res) }
    }
}
