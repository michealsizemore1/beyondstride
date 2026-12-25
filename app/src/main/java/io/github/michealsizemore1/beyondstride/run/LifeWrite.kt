package io.github.michealsizemore1.beyondstride.run

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import org.json.JSONObject

/**
 * ✍️ Step 2 of the Life tab's independence (Dec 10 2026, owner's go-ahead after the 🌱 checks matched for days):
 * BeyondStride SAVES Life changes itself, starting with Daily — the daily checks, the Planning & Review boxes and
 * Today's Focus (text + state).
 *
 * How a save works now:
 *  1. The change is written into BeyondStride's own copy ([LifeStore], planner_<date>) first, on the copy's thread, so it
 *     is in order with everything the page copies over. The Life screens (LifeRead) show it at once.
 *  2. The Command Center is then kept in step with the same call it always got (ccNative.setCheck/setBox/setState/
 *     setText, always with the explicit date), so its page, streaks and the website-era features still see it.
 *  3. Until the Command Center's own save of that day comes back (through life-mirror.js) holding the new value, the
 *     change is "waiting": any older copy of planner_<date> arriving from the page gets the change put back on top
 *     ([overlay]), and if the page wasn't ready the call is sent again when it is ([flush], from CcEngine.ready).
 *     A waiting change is dropped after 2 days, or 10 minutes after the page said it applied it.
 *
 * (The System health switch "Life saving by BeyondStride" was removed Dec 25 2026: always on, the copy is the master.)
 * Before that, the switch (prefs lifewrite "on") turned this off;
 * then every change goes straight to the Command Center as before. Nothing is removed from the Command Center.
 */
object LifeWrite {
    private const val DAY = 24 * 3600_000L
    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences("lifewrite", 0)
    fun on(ctx: Context) = true   // 👑 Dec 25 2026: always (BeyondStride's copy is the master; the old switch is gone)
    fun setOn(ctx: Context, v: Boolean) = p(ctx).edit().putBoolean("on", v).apply()

    /** A change waiting for the Command Center: field of planner_<date> → value (String state/text or Boolean), the call. */
    private class W(val date: String, val field: String, val value: Any, val call: String, val at: Long, var applied: Long = 0L, var tries: Int = 0, val loose: Boolean = false)
    private val waiting = java.util.concurrent.ConcurrentHashMap<String, W>()
    @Volatile private var loaded = false
    private fun keyOf(date: String, field: String) = "$date|$field"

    private fun load(ctx: Context) { if (loaded) return; synchronized(this) { if (loaded) return
        try { val a = org.json.JSONArray(p(ctx).getString("waiting", "[]")); for (i in 0 until a.length()) { val o = a.getJSONObject(i)
            val v: Any = if (o.has("b")) o.getBoolean("b") else o.optString("v")
            waiting[keyOf(o.getString("d"), o.getString("f"))] = W(o.getString("d"), o.getString("f"), v, o.getString("c"), o.getLong("at"), o.optLong("ap"), o.optInt("t"), o.optBoolean("l")) } } catch (e: Exception) { }
        loaded = true } }
    private fun persist(ctx: Context) {
        val a = org.json.JSONArray(); waiting.values.forEach { w -> a.put(JSONObject().put("d", w.date).put("f", w.field).put("c", w.call).put("at", w.at).put("ap", w.applied).put("t", w.tries).put("l", w.loose)
            .apply { if (w.value is Boolean) put("b", w.value) else put("v", w.value) }) }
        p(ctx).edit().putString("waiting", a.toString()).apply()
    }
    private fun prune(ctx: Context) { val now = System.currentTimeMillis()
        val gone = waiting.filterValues { now - it.at > 2 * DAY || (it.applied > 0 && now - it.applied > 10 * 60_000L) }.keys
        if (gone.isNotEmpty()) { gone.forEach { waiting.remove(it) }; persist(ctx) } }

    private fun today() = java.time.LocalDate.now().toString()
    private val ui = Handler(Looper.getMainLooper())
    private fun q(s: String) = JSONObject.quote(s)

    // ── The Daily saves (called by the Life → Daily screen and the Today card) ──
    /** A daily check (tri-state key such as 'wBP'): '' | green | black | purple | red. */
    fun check(ctx: Context, web: WebView?, date: String?, key: String, state: String) {
        val d = date ?: today(); save(ctx, web, d, key, state, "ccNative.setCheck(${q(key)},${q(state)},${q(d)})") }
    /** Planning & Review plain boxes (reviewCheck / prepJournalCheck). */
    fun box(ctx: Context, web: WebView?, date: String?, id: String, on: Boolean) {
        val d = date ?: today(); save(ctx, web, d, id, on, "ccNative.setBox(${q(id)},$on,${q(d)})") }
    /** Today's Focus: the check on a priority task / goal (pt0…dg2). */
    fun focusState(ctx: Context, web: WebView?, date: String?, id: String, state: String) {
        val d = date ?: today(); save(ctx, web, d, id + "c", state, "ccNative.setState(${q(id)},${q(state)},${q(d)})") }
    /** Today's Focus: the text of a priority task / goal. */
    fun focusText(ctx: Context, web: WebView?, date: String?, id: String, text: String) {
        val d = date ?: today(); save(ctx, web, d, id + "t", text, "ccNative.setText(${q(id)},${q(text)},${q(d)})") }

    // ── Step 2b (Dec 12 2026, owner's screenshot: Daily in step, every 🌱 check green): Wellness & Meditation ──
    // The Wellness and Meditation check boxes use [check] (same planner_<date> fields). Typed Wellness values (BP, pulse,
    // weight, sleep, dog walk, steps…) are always for today, like the Command Center's own Wellness boxes; its auto-checks
    // (typing a value ticks the box) still happen in the Command Center and come back through the copy, so they're not
    // copied here. The meditation session log (medit_sessions) still goes through the Command Center.
    /** A Wellness value field (wBPVal, wPulseVal, wRestHRVal, wMedsVal, wWghtVal, wSleepVal, wSleepScore, exDogWalkVal, exSteps). */
    fun field(ctx: Context, web: WebView?, id: String, value: String, date: String? = null) {
        val d = date ?: today()   // an earlier day from the Wellness ‹ › arrows (Dec 17 2026)
        save(ctx, web, d, id, value, if (d == today()) "ccNative.setField(${q(id)},${q(value)})" else "ccNative.setFieldOn(${q(id)},${q(value)},${q(d)})", loose = true) }

    // ── Step 2c (Dec 13 2026, owner: "do them all"): Habits ──
    // A habit tap is worked out here with the Command Center's own rules (h2SetLog / h2Adjust: tapping the same status
    // on a check habit clears it; done = the target; +/− keeps status in step with the target), written into
    // BeyondStride's copy of habits2_state first, then the Command Center gets the exact result (ccNative.habitSetOn,
    // which sets — never toggles — so sending it again is safe). Waiting/overlay as for Daily, field "h:<id>".
    /** [status] for a check habit (done / partial / skip), or [delta] (+1 / −1) for a count habit. [off] = days from today. */
    fun habit(ctx: Context, web: WebView?, off: Int, id: String, status: String?, delta: Int?) {
        val app = ctx.applicationContext
        val date = java.time.LocalDate.now().plusDays(off.toLong()).toString()
        val legacy = if (status != null) "ccNative.habitLogOn($off,${q(id)},${q(status)})" else "ccNative.habitAdjustOn($off,${q(id)},${delta ?: 0})"
        if (!on(app)) { web?.evaluateJavascript("window.ccNative&&$legacy", null); return }
        val st = try { JSONObject(LifeStore.get(app, "habits2_state") ?: "") } catch (e: Exception) { null }
        val h = st?.optJSONArray("habits")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.firstOrNull { it.opt("id")?.toString() == id } }
        if (st == null || h == null) { web?.evaluateJavascript("window.ccNative&&$legacy", null); return }   // copy not ready: as before
        val target = h.optDouble("target", 1.0).takeIf { !it.isNaN() && it > 0 } ?: 1.0
        val old = st.optJSONObject("logs")?.optJSONObject(date)?.optJSONObject(id)
        // A tap still waiting to reach the copy is the newest state (audit Dec 20 2026: two quick taps read the same old copy,
        // so + + saved 1 and a second tap on a check habit didn't clear it).
        load(app)
        val pend = waiting[keyOf(date, "h:$id")]?.value as? String
        val pj = pend?.takeIf { it.isNotEmpty() }?.let { try { JSONObject(it) } catch (e: Exception) { null } }
        val oldStatus = when { pj != null -> pj.optString("s"); pend != null && pend.isEmpty() -> ""; else -> old?.optString("status").orEmpty() }
        val oldValue = (when { pj != null -> pj.optDouble("v", 0.0); pend != null && pend.isEmpty() -> 0.0; else -> old?.optDouble("value", 0.0) })?.takeIf { !it.isNaN() } ?: 0.0
        var newStatus: String; var newValue: Double; var clear = false
        if (status != null) { newStatus = status
            if (status.isNotEmpty() && oldStatus == status && h.optString("type") == "check") clear = true
            newValue = if (status == "done") target else oldValue
        } else { newValue = Math.max(0.0, oldValue + (delta ?: 0)); newStatus = if (newValue >= target) "done" else if (newValue > 0) "partial" else "" }
        val num: Any = if (newValue == Math.floor(newValue)) newValue.toLong() else newValue
        val value = if (clear) "" else JSONObject().put("s", newStatus).put("v", newValue).toString()
        val call = "ccNative.habitSetOn(${q(date)},${q(id)},${if (clear) "null" else q(newStatus)},${if (clear) "null" else num})"
        load(app)
        val w = W(date, "h:$id", value, call, System.currentTimeMillis()); waiting[keyOf(date, "h:$id")] = w; persist(app)
        LifeStore.edit(app, "habits2_state") { cur -> val o = try { JSONObject(cur ?: "{}") } catch (e: Exception) { return@edit null }
            val logs = o.optJSONObject("logs") ?: JSONObject().also { o.put("logs", it) }
            val day = logs.optJSONObject(date) ?: JSONObject().also { logs.put(date, it) }
            if (clear) day.remove(id) else day.put(id, JSONObject().put("status", newStatus).put("value", num).put("at", java.time.Instant.now().toString()))
            if (day.length() == 0) logs.remove(date)
            o.toString() }
        bump(app, "saves")
        send(app, web, w)
    }
    // ── Step 2d (Dec 18 2026, owner's System health screenshot: every 🌱 line green, ✍️ in step): Calendar events ──
    // Adding, editing, moving or deleting one of your events is written into BeyondStride's copy of
    // journal_calendar_events first (same fields the Command Center writes), then the Command Center gets
    // ccNative.saveEvent/deleteEvent with the same id — a new event's id is picked here, and saveEvent adds an unknown id,
    // so sending it again is safe. The Command Center still runs its reminder checks on its side. Waiting field "e:<id>"
    // (value = the event's JSON, "" = deleted), kept on top of older page copies by [overlay].
    /** Add (id "") or change an event. [reminder] = minutes before, −1 = none. [done] runs after the Command Center has it. */
    fun event(ctx: Context, web: WebView?, id: String, date: String, title: String, time: String, note: String, reminder: Int, done: (() -> Unit)? = null) {
        val app = ctx.applicationContext; val t = title.trim(); if (t.isEmpty()) return
        val eid = id.ifEmpty { "ev-" + System.currentTimeMillis() }
        val rem = if (time.isEmpty()) -1 else reminder
        val ev = JSONObject().put("id", eid).put("date", date).put("time", time).put("title", t).put("note", note.trim())
            .put("reminderMinutes", rem).put("noReminder", time.isEmpty() || rem < 0)
        val call = "ccNative.saveEvent(${q(eid)},${q(date)},${q(t)},${q(time)},${q(note)},$rem)"
        eventSave(app, web, eid, ev.toString(), call, done)
    }
    fun eventDelete(ctx: Context, web: WebView?, id: String, done: (() -> Unit)? = null) {
        if (id.isEmpty()) return
        eventSave(ctx.applicationContext, web, id, "", "ccNative.deleteEvent(${q(id)})", done)
    }
    private fun eventSave(app: Context, web: WebView?, id: String, value: String, call: String, done: (() -> Unit)?) {
        if (!on(app) || LifeStore.get(app, "journal_calendar_events") == null) {   // switched off, or the copy isn't ready: as before
            if (web == null) { done?.invoke(); return }
            ui.post { web.evaluateJavascript("window.ccNative&&$call") { done?.invoke() } }; return }
        load(app)
        val w = W("cal", "e:$id", value, call, System.currentTimeMillis()); waiting[keyOf("cal", "e:$id")] = w; persist(app)
        LifeStore.edit(app, "journal_calendar_events") { cur -> val a = try { org.json.JSONArray(cur ?: "[]") } catch (e: Exception) { return@edit null }
            eventPut(a, w).toString() }
        bump(app, "saves")
        if (web == null) { done?.invoke(); return }
        ui.post { try { web.evaluateJavascript("(window.ccNative&&(" + call + "))?'ok':'no'") { r ->
            w.tries++; if (r != null && r.contains("ok")) w.applied = System.currentTimeMillis(); persist(app); done?.invoke() } } catch (e: Exception) { done?.invoke() } }
    }
    /** The array with the waiting change applied (fields merged into the event, so anything else the page keeps stays). */
    private fun eventPut(a: org.json.JSONArray, w: W): org.json.JSONArray {
        val id = w.field.removePrefix("e:"); val want = (w.value as? String).orEmpty()
        val out = org.json.JSONArray(); var found = false
        for (i in 0 until a.length()) { val e = a.optJSONObject(i) ?: continue
            if (e.optString("id") != id) { out.put(e); continue }
            found = true; if (want.isEmpty()) continue
            val n = JSONObject(want); n.keys().forEach { k -> e.put(k, n.get(k)) }; out.put(e) }
        if (!found && want.isNotEmpty()) out.put(JSONObject(want))
        return out
    }
    private fun eventSame(a: org.json.JSONArray, w: W): Boolean {
        val id = w.field.removePrefix("e:"); val want = (w.value as? String).orEmpty()
        val e = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.firstOrNull { it.optString("id") == id }
        if (want.isEmpty()) return e == null
        val n = try { JSONObject(want) } catch (ex: Exception) { return true }
        return e != null && listOf("date", "time", "title", "note").all { e.optString(it) == n.optString(it) } && e.optInt("reminderMinutes", -1) == n.optInt("reminderMinutes", -1)
    }

    // ── Step 2e (Dec 24 2026, owner's System health screenshot: Reviews 🌱 257 checks in a row): Reviews ──
    // Typing in the Daily AI Review (any day, ‹ ›) or the Weekly Review writes that field into BeyondStride's copy of
    // dayreview_<date> / review_<Sunday> first (the other fields kept, missing ones added empty like the Command Center
    // does), then the Command Center gets ccNative.setReviewDay / setWeeklyOn with the explicit date (both set, never
    // toggle, so a resend is safe). Waiting field "r:<id>" / "w:<id>" keyed by the storage key; [overlay] keeps it on top
    // of an older page copy. ✨ AI Fill and Save Review (after an AI Fill) still go through the Command Center.
    private val REV_IDS = listOf("dayRevWins", "dayRevImprove", "dayRevFocus", "dayRevLessons")
    private val WREV_IDS = listOf("revAnalysis", "revWins", "revImprove", "revFocus", "revLessons")
    private val REVKEY = Regex("^(dayreview|review)_\\d{4}-\\d{2}-\\d{2}$")
    fun isReviewKey(k: String) = REVKEY.matches(k)
    /** A Daily AI Review box for [date]. [legacy] = the old call (used when saving by BeyondStride is off). */
    fun review(ctx: Context, web: WebView?, date: String, id: String, value: String) =
        jsonField(ctx, web, "dayreview_$date", "r:$id", id, value, REV_IDS, "ccNative.setReviewDay(${q(date)},${q(id)},${q(value)})", "ccNative.setReviewDay(${q(date)},${q(id)},${q(value)})")
    /** A Weekly Review box for the week starting Sunday [ws]. */
    fun weekly(ctx: Context, web: WebView?, ws: String, id: String, value: String) =
        jsonField(ctx, web, "review_$ws", "w:$id", id, value, WREV_IDS, "ccNative.setWeeklyOn(${q(ws)},${q(id)},${q(value)})", "ccNative.setWeekly(${q(id)},${q(value)})")
    private fun jsonField(ctx: Context, web: WebView?, key: String, field: String, id: String, value: String, ids: List<String>, call: String, legacy: String) {
        val app = ctx.applicationContext
        if (!on(app) || LifeStore.keys(app).isEmpty()) { web?.let { w -> ui.post { w.evaluateJavascript("window.ccNative&&$legacy", null) } }; return }
        load(app)
        val w = W(key, field, value, call, System.currentTimeMillis()); waiting[keyOf(key, field)] = w; persist(app)
        LifeStore.edit(app, key) { cur -> val o = try { JSONObject(cur ?: "{}") } catch (e: Exception) { JSONObject() }
            ids.forEach { if (!o.has(it)) o.put(it, "") }; o.put(id, value); o.toString() }
        bump(app, "saves")
        send(app, web, w)
    }


    // ── Step 2f (Dec 25 2026, owner: "move Life's Library to BeyondStride's own saving"): Library ──
    // Today's listening (the check, what you're listening to, minutes) is planner_<today> like Daily: [check] and [listen].
    // Books (add / edit / delete, reading notes) are worked out here with the Command Center's own rules (bookSave /
    // bookNote / bookNoteDelete in daily-planner-native.js), written into BeyondStride's copy of library_books first, then
    // the Command Center gets the whole book with the new ccNative.bookPut (or bookDel) — both set, never toggle, so a
    // resend is safe. Waiting field "b:<id>" (value = the book's JSON, "" = deleted); [overlay] covers library_books.
    // Book covers (IndexedDB) and the finish-by plan still go through the Command Center.
    /** What you're listening to / time listened today (gaAudiobookText / gaAudiobookTime). */
    fun listen(ctx: Context, web: WebView?, id: String, value: String) =
        save(ctx, web, today(), id, value, "ccNative.setListen(${q(id)},${q(value)})", loose = true)
    private fun libBooks(app: Context): org.json.JSONArray? = LifeStore.get(app, "library_books")?.let { try { org.json.JSONArray(it) } catch (e: Exception) { null } }
    private fun libFind(a: org.json.JSONArray, id: String) = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.firstOrNull { it.opt("id")?.toString() == id }
    private fun libOk(app: Context) = on(app) && libBooks(app) != null
    /** Add (id "") or edit a book. [done] runs after the Command Center has it. */
    fun book(ctx: Context, web: WebView?, id: String, title: String, author: String, date: String, rating: Int, notes: String, done: (() -> Unit)? = null) {
        val app = ctx.applicationContext; val t = title.trim(); if (t.isEmpty()) return
        val legacy = "ccNative.bookSave(${q(id)},${q(title)},${q(author)},${q(date)},$rating,${q(notes)})"
        val a = libBooks(app)
        if (!on(app) || a == null) { legacyCall(web, legacy, done); return }
        val old = if (id.isNotEmpty()) libFind(a, id) else null
        val b = if (old != null) JSONObject(old.toString()) else JSONObject().put("id", System.currentTimeMillis())
        b.put("title", t).put("author", author.trim()).put("dateCompleted", date).put("rating", rating.coerceIn(0, 5)).put("notes", notes.trim())
        if (old == null && id.isNotEmpty()) { legacyCall(web, legacy, done); return }   // a book the copy doesn't know yet: as before
        bookSave(app, web, b.opt("id").toString(), b.toString(), done)
    }
    fun bookDelete(ctx: Context, web: WebView?, id: String, done: (() -> Unit)? = null) {
        val app = ctx.applicationContext
        if (!libOk(app)) { legacyCall(web, "ccNative.bookDelete(${q(id)})", done); return }
        bookSave(app, web, id, "", done)
    }
    private val NOTE_KEYS = listOf("chapter", "quote", "summary", "insights", "application", "questions")
    /** Add ([idx] −1) or change a reading note. [done] gets false when every field was empty. */
    fun bookNote(ctx: Context, web: WebView?, id: String, idx: Int, n: JSONObject, done: (Boolean) -> Unit) {
        val app = ctx.applicationContext
        val a = libBooks(app); val old = a?.let { libFind(it, id) }
        if (!on(app) || old == null) { val call = "ccNative.bookNote(${q(id)},$idx,${q(n.toString())})"
            if (web == null) { done(false); return }; ui.post { web.evaluateJavascript("window.ccNative&&$call") { r -> done(r == "true") } }; return }
        val iso = n.optString("isoDate").ifBlank { today() }
        val nice = try { java.time.LocalDate.parse(iso).format(java.time.format.DateTimeFormatter.ofPattern("MMM d, yyyy", java.util.Locale.US)) } catch (e: Exception) { iso }
        val note = JSONObject().put("date", nice).put("isoDate", iso); NOTE_KEYS.forEach { note.put(it, n.optString(it).trim()) }
        if (NOTE_KEYS.all { note.optString(it).isEmpty() }) { done(false); return }
        val b = JSONObject(old.toString()); val rn = b.optJSONArray("readingNotes") ?: org.json.JSONArray()
        val list = (0 until rn.length()).map { rn.get(it) }.toMutableList()
        if (idx >= 0 && idx < list.size) list[idx] = note else list.add(0, note)
        b.put("readingNotes", org.json.JSONArray(list))
        bookSave(app, web, id, b.toString()) { done(true) }
    }
    fun bookNoteDelete(ctx: Context, web: WebView?, id: String, idx: Int, done: (() -> Unit)? = null) {
        val app = ctx.applicationContext
        val old = libBooks(app)?.let { libFind(it, id) }
        if (!on(app) || old == null) { legacyCall(web, "ccNative.bookNoteDelete(${q(id)},$idx)", done); return }
        val b = JSONObject(old.toString()); val rn = b.optJSONArray("readingNotes") ?: run { done?.invoke(); return }
        if (idx < 0 || idx >= rn.length()) { done?.invoke(); return }
        b.put("readingNotes", org.json.JSONArray((0 until rn.length()).filter { it != idx }.map { rn.get(it) }))
        bookSave(app, web, id, b.toString(), done)
    }
    private fun legacyCall(web: WebView?, call: String, done: (() -> Unit)?) {
        if (web == null) { done?.invoke(); return }; ui.post { web.evaluateJavascript("window.ccNative&&$call") { done?.invoke() } } }
    private fun bookSave(app: Context, web: WebView?, id: String, value: String, done: (() -> Unit)?) {
        val call = if (value.isEmpty()) "ccNative.bookDel(${q(id)})" else "ccNative.bookPut(${q(value)})"
        load(app)
        val w = W("lib", "b:$id", value, call, System.currentTimeMillis()); waiting[keyOf("lib", "b:$id")] = w; persist(app)
        LifeStore.edit(app, "library_books") { cur -> val a = try { org.json.JSONArray(cur ?: "[]") } catch (e: Exception) { return@edit null }; bookPut(a, w).toString() }
        bump(app, "saves")
        if (web == null) { done?.invoke(); return }
        ui.post { try { web.evaluateJavascript("(window.ccNative&&ccNative.bookPut&&(" + call + "))?'ok':'no'") { r ->
            w.tries++; if (r != null && r.contains("ok")) w.applied = System.currentTimeMillis(); persist(app); done?.invoke() } } catch (e: Exception) { done?.invoke() } }
    }
    /** The array with the waiting book change applied (fields merged; a new book goes first, like the Command Center). */
    private fun bookPut(a: org.json.JSONArray, w: W): org.json.JSONArray {
        val id = w.field.removePrefix("b:"); val want = (w.value as? String).orEmpty()
        val out = org.json.JSONArray(); var found = false
        val n = if (want.isEmpty()) null else JSONObject(want)
        for (i in 0 until a.length()) { val e = a.optJSONObject(i) ?: continue
            if (e.opt("id")?.toString() != id) { out.put(e); continue }
            found = true; if (n == null) continue
            n.keys().forEach { k -> e.put(k, n.get(k)) }; out.put(e) }
        if (!found && n != null) { val r = org.json.JSONArray().put(n); for (i in 0 until out.length()) r.put(out.get(i)); return r }
        return out
    }
    private fun bookSame(a: org.json.JSONArray, w: W): Boolean {
        val id = w.field.removePrefix("b:"); val want = (w.value as? String).orEmpty()
        val e = libFind(a, id)
        if (want.isEmpty()) return e == null
        val n = try { JSONObject(want) } catch (ex: Exception) { return true }
        if (e == null || listOf("title", "author", "dateCompleted", "notes").any { e.optString(it) != n.optString(it) } || e.optDouble("rating", 0.0) != n.optDouble("rating", 0.0)) return false
        val x = e.optJSONArray("readingNotes") ?: org.json.JSONArray(); val y = n.optJSONArray("readingNotes") ?: org.json.JSONArray()
        if (x.length() != y.length()) return false
        for (i in 0 until x.length()) { val p = x.optJSONObject(i) ?: return false; val q = y.optJSONObject(i) ?: return false
            if ((NOTE_KEYS + "isoDate").any { p.optString(it) != q.optString(it) }) return false }
        return true
    }


    // ── Step 2g (Dec 25 2026, owner: "go ahead" with Bible, the last area): Bible ──
    // The Bible checks (Daily Bread, Bible Audio, Worship, AI Prayer) use [check]; the Daily Bread verse is planner_<today>'s
    // spDailyBreadText ([verse], ccNative.setVerse). In the Daily Bible Study, your typed answers are written into
    // BeyondStride's copy of bstudy_<date> first, then sent with the new bibleStudy.nAnswerOn(date,key,value) (sets, never
    // toggles); verse highlights into bstudy_highlights first, then bibleStudy.nHl (sets that verse's list). Waiting fields
    // "s:<key>" (keyed by bstudy_<date>) and "hl:<verse>" (keyed by bstudy_highlights); [overlay] covers both. Making the
    // study (AI), its steps, cross-references and "I listened" still go through the Command Center.
    fun verse(ctx: Context, web: WebView?, v: String) =
        save(ctx, web, today(), "spDailyBreadText", v, "ccNative.setVerse(${q(v)})", loose = true)
    fun isStudyKey(k: String) = k == "bstudy_highlights" || STUDYKEY.matches(k)
    private val STUDYKEY = Regex("^bstudy_\\d{4}-\\d{2}-\\d{2}$")
    /** A study answer: key 's' / 'p' or 'o<n>' / 'a<n>' (observation / application n) for the study of [date]. */
    fun studyAnswer(ctx: Context, web: WebView?, date: String, key: String, value: String) {
        val app = ctx.applicationContext; val sk = "bstudy_$date"
        val call = "window.bibleStudy&&bibleStudy.nAnswerOn&&bibleStudy.nAnswerOn(${q(date)},${q(key)},${q(value)})"
        val legacy = "window.bibleStudy&&bibleStudy.nAnswer&&bibleStudy.nAnswer(${q(key)},${q(value)})"
        if (!on(app) || LifeStore.get(app, sk) == null) { web?.let { w -> ui.post { w.evaluateJavascript(legacy, null) } }; return }   // off, or the copy hasn't got this study yet: as before
        load(app)
        val w = W(sk, "s:$key", value, call, System.currentTimeMillis()); waiting[keyOf(sk, "s:$key")] = w; persist(app)
        LifeStore.edit(app, sk) { cur -> val o = try { JSONObject(cur ?: "") } catch (e: Exception) { return@edit null }; answerPut(o, key, value); o.toString() }
        bump(app, "saves")
        sendJs(app, web, w)
    }
    /** A verse's highlights ([json] = the list of [from, to, colour]; "[]" clears it). */
    fun highlight(ctx: Context, web: WebView?, verse: String, json: String) {
        val app = ctx.applicationContext
        val call = "window.bibleStudy&&bibleStudy.nHl&&bibleStudy.nHl(${q(verse)},${q(json)})"
        if (!on(app) || LifeStore.keys(app).isEmpty()) { web?.let { w -> ui.post { w.evaluateJavascript(call, null) } }; return }
        val v = try { val a = org.json.JSONArray(json); if (a.length() == 0) "" else a.toString() } catch (e: Exception) { "" }
        load(app)
        val w = W("bstudy_highlights", "hl:$verse", v, call, System.currentTimeMillis()); waiting[keyOf(w.date, w.field)] = w; persist(app)
        LifeStore.edit(app, "bstudy_highlights") { cur -> val o = try { JSONObject(cur ?: "{}") } catch (e: Exception) { JSONObject() }
            if (v.isEmpty()) o.remove(verse) else o.put(verse, org.json.JSONArray(v)); o.toString() }
        bump(app, "saves")
        sendJs(app, web, w)
    }
    private fun answerGet(o: JSONObject, key: String): String { val a = o.optJSONObject("answers") ?: return ""
        return if (key == "s" || key == "p") a.optString(key) else a.optJSONArray(key.take(1))?.let { arr -> val i = key.drop(1).toIntOrNull() ?: return ""; if (i < arr.length() && !arr.isNull(i)) arr.optString(i) else "" } ?: "" }
    private fun answerPut(o: JSONObject, key: String, value: String) {
        val a = o.optJSONObject("answers") ?: JSONObject().also { o.put("answers", it) }
        if (key == "s" || key == "p") { a.put(key, value); return }
        val i = key.drop(1).toIntOrNull() ?: return
        val arr = a.optJSONArray(key.take(1)) ?: org.json.JSONArray().also { a.put(key.take(1), it) }
        while (arr.length() < i) arr.put(""); arr.put(i, value)
    }
    /** Like [send], for calls that aren't ccNative's (bibleStudy is on the same page). */
    private fun sendJs(app: Context, web: WebView?, w: W) {
        if (web == null) return
        ui.post { try { web.evaluateJavascript("(" + w.call + ")?'ok':'no'") { r ->
            w.tries++; if (r != null && r.contains("ok")) w.applied = System.currentTimeMillis(); persist(app) } } catch (e: Exception) { } }
    }

    /** Page copy of habits2_state vs a waiting habit change: true when the page already holds it. */
    private fun habitSame(o: JSONObject, w: W): Boolean {
        val id = w.field.removePrefix("h:"); val e = o.optJSONObject("logs")?.optJSONObject(w.date)?.optJSONObject(id)
        val want = (w.value as? String).orEmpty()
        if (want.isEmpty()) return e == null
        val j = try { JSONObject(want) } catch (ex: Exception) { return true }
        return e != null && e.optString("status") == j.optString("s") && Math.abs(e.optDouble("value", 0.0) - j.optDouble("v", 0.0)) < 1e-9
    }
    private fun habitPut(o: JSONObject, w: W) {
        val id = w.field.removePrefix("h:"); val logs = o.optJSONObject("logs") ?: JSONObject().also { o.put("logs", it) }
        val want = (w.value as? String).orEmpty()
        if (want.isEmpty()) { logs.optJSONObject(w.date)?.let { it.remove(id); if (it.length() == 0) logs.remove(w.date) }; return }
        val j = JSONObject(want); val v = j.optDouble("v", 0.0); val num: Any = if (v == Math.floor(v)) v.toLong() else v
        (logs.optJSONObject(w.date) ?: JSONObject().also { logs.put(w.date, it) }).put(id, JSONObject().put("status", j.optString("s")).put("value", num).put("at", java.time.Instant.now().toString()))
    }

    private fun save(ctx: Context, web: WebView?, date: String, field: String, value: Any, call: String, loose: Boolean = false) {
        val app = ctx.applicationContext
        if (!on(app)) { web?.evaluateJavascript("window.ccNative&&$call", null); return }
        load(app)
        val w = W(date, field, value, call, System.currentTimeMillis(), loose = loose); waiting[keyOf(date, field)] = w; persist(app)
        // 1. BeyondStride's own copy first (same thread as the page's saves, so the order is kept).
        LifeStore.edit(app, "planner_$date") { cur -> val o = try { JSONObject(cur ?: "{}") } catch (e: Exception) { JSONObject() }
            o.put(field, value); o.toString() }
        bump(app, "saves")
        // 2. Keep the Command Center in step.
        send(app, web, w)
    }
    private fun send(app: Context, web: WebView?, w: W) {
        if (web == null) return
        ui.post { try { web.evaluateJavascript("(window.ccNative&&(" + w.call + "))?'ok':'no'") { r ->
            w.tries++; if (r != null && r.contains("ok")) { w.applied = System.currentTimeMillis() }; persist(app) } } catch (e: Exception) { } }
    }

    /** Send again whatever the Command Center hasn't taken yet (CcEngine.ready, and each Daily load). */
    fun flush(ctx: Context, web: WebView?) {
        val app = ctx.applicationContext; load(app); prune(app)
        waiting.values.filter { it.applied == 0L && it.tries < 40 }.sortedBy { it.at }.forEach { if (it.call.startsWith("window.bibleStudy")) sendJs(app, web, it) else send(app, web, it) }
    }

    /**
     * Called by [LifeStore] whenever the page copies planner_<date> over. Changes the page's copy now holds are done;
     * the rest are put back on top, so an older save from the page can't undo a newer change made here.
     */
    fun overlay(ctx: Context, k: String, v: String): String {
        if (!loaded) load(ctx)
        if (waiting.isEmpty()) return v
        if (k == "habits2_state") {
            val mine = waiting.values.filter { it.field.startsWith("h:") }; if (mine.isEmpty()) return v
            val o = try { JSONObject(v) } catch (e: Exception) { return v }
            var changed = false; var done = false
            mine.forEach { w -> if (habitSame(o, w)) { waiting.remove(keyOf(w.date, w.field)); done = true; bump(ctx, "inStep") } else { habitPut(o, w); changed = true } }
            if (done) persist(ctx)
            return if (changed) o.toString() else v
        }
        if (k == "journal_calendar_events") {
            val mine = waiting.values.filter { it.field.startsWith("e:") }; if (mine.isEmpty()) return v
            var arr = try { org.json.JSONArray(v) } catch (e: Exception) { return v }
            var changed = false; var done = false
            mine.forEach { w -> if (eventSame(arr, w)) { waiting.remove(keyOf(w.date, w.field)); done = true; bump(ctx, "inStep") } else { arr = eventPut(arr, w); changed = true } }
            if (done) persist(ctx)
            return if (changed) arr.toString() else v
        }
        if (k == "library_books") {
            val mine = waiting.values.filter { it.field.startsWith("b:") }; if (mine.isEmpty()) return v
            var arr = try { org.json.JSONArray(v) } catch (e: Exception) { return v }
            var changed = false; var done = false
            mine.forEach { w -> if (bookSame(arr, w)) { waiting.remove(keyOf(w.date, w.field)); done = true; bump(ctx, "inStep") } else { arr = bookPut(arr, w); changed = true } }
            if (done) persist(ctx)
            return if (changed) arr.toString() else v
        }
        if (isStudyKey(k)) {
            val mine = waiting.values.filter { it.date == k }; if (mine.isEmpty()) return v
            val o = try { JSONObject(v) } catch (e: Exception) { return v }
            var changed = false; var done = false
            mine.forEach { w -> val want = (w.value as? String).orEmpty()
                val same = if (w.field.startsWith("s:")) answerGet(o, w.field.removePrefix("s:")) == want
                    else { val cur = o.optJSONArray(w.field.removePrefix("hl:")); if (want.isEmpty()) cur == null || cur.length() == 0 else cur != null && cur.toString() == org.json.JSONArray(want).toString() }
                if (same) { waiting.remove(keyOf(w.date, w.field)); done = true; bump(ctx, "inStep") }
                else { if (w.field.startsWith("s:")) answerPut(o, w.field.removePrefix("s:"), want) else { val id = w.field.removePrefix("hl:"); if (want.isEmpty()) o.remove(id) else o.put(id, org.json.JSONArray(want)) }; changed = true } }
            if (done) persist(ctx)
            return if (changed) o.toString() else v
        }
        if (isReviewKey(k)) {
            val mine = waiting.values.filter { it.date == k }; if (mine.isEmpty()) return v
            val o = try { JSONObject(v) } catch (e: Exception) { return v }
            var changed = false; var done = false
            mine.forEach { w -> val id = w.field.substringAfter(':')
                if (o.optString(id) == w.value) { waiting.remove(keyOf(w.date, w.field)); done = true; bump(ctx, "inStep") } else { o.put(id, w.value); changed = true } }
            if (done) persist(ctx)
            return if (changed) o.toString() else v
        }
        if (!k.startsWith("planner_")) return v
        val date = k.removePrefix("planner_"); val mine = waiting.values.filter { it.date == date && !it.field.startsWith("h:") && !it.field.startsWith("e:") && !it.field.startsWith("b:") }; if (mine.isEmpty()) return v
        val o = try { JSONObject(v) } catch (e: Exception) { return v }
        var changed = false; var done = false
        mine.forEach { w ->
            val same = if (w.value is Boolean) o.has(w.field) && o.optBoolean(w.field) == w.value else o.optString(w.field) == w.value
            if (same) { waiting.remove(keyOf(w.date, w.field)); done = true; bump(ctx, "inStep") }
            // A typed Wellness value the Command Center took but tidied (e.g. sleep 7.5 → 7:30): its version wins.
            else if (w.loose && w.applied > 0L && o.has(w.field)) { waiting.remove(keyOf(w.date, w.field)); done = true; bump(ctx, "inStep") }
            else { o.put(w.field, w.value); changed = true }
        }
        if (done) persist(ctx)
        return if (changed) o.toString() else v
    }

    // ── For System health ──
    @Synchronized private fun bump(ctx: Context, what: String) { val day = today(); val sp = p(ctx); val same = sp.getString("day", "") == day
        val e = sp.edit(); if (!same) e.putString("day", day).putInt("saves", 0).putInt("inStep", 0)
        e.putInt(what, (if (same) sp.getInt(what, 0) else 0) + 1).putLong("last_$what", System.currentTimeMillis()).apply() }
    fun waitingCount(ctx: Context): Int { load(ctx.applicationContext); prune(ctx.applicationContext); return waiting.size }
    fun oldestWaiting(ctx: Context): Long = waiting.values.minOfOrNull { it.at } ?: 0L
    fun lastSave(ctx: Context) = p(ctx).getLong("last_saves", 0L)
    fun info(ctx: Context): String { val sp = p(ctx); val isToday = sp.getString("day", "") == today()
        val n = if (isToday) sp.getInt("saves", 0) else 0; val w = waitingCount(ctx)
        return "Every Life area (Daily, Wellness, Meditation, Habits, Calendar, Reviews, Library, Bible) saved by BeyondStride · " + (if (n > 0) "$n today" else "none yet today") +
            if (w == 0) " · Command Center in step" else " · $w waiting for the Command Center" }
    /** Something has waited more than an hour without the Command Center taking it. */
    fun stuck(ctx: Context): Boolean { val o = oldestWaiting(ctx); return waitingCount(ctx) > 0 && o > 0 && System.currentTimeMillis() - o > 3600_000L }
}
