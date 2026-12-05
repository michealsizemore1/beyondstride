package io.github.michealsizemore1.beyondstride.run

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/**
 * 🌱 Stage 7 of the Life tab's independence (Dec 5 2026): the Library — your books (library_books: title, author,
 * finished date, rating, notes, reading notes), the count and books finished this year, and today's listening
 * (planner_<today> gaAudiobook / gaAudiobookText / gaAudiobookTime) — read from BeyondStride's own copy of the Life data
 * ([LifeStore]). Same as ccNative.libraryPage. (Book covers are in the copy too: LifeStore.idbKeys(…, "BookCoversDB", …).)
 *
 * The Command Center is still in charge (nothing removed; adding/editing books and the finish-by plan still go through
 * it). [check] compares this reading with the Command Center's after each Library load and records it (System health).
 */
object LifeLibraryData {
    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences("lifelib", 0)
    private fun num(v: Any?) = when (v) { is Number -> v.toDouble(); null, JSONObject.NULL -> 0.0; else -> v.toString().trim().toDoubleOrNull() ?: 0.0 }
    private fun s(o: JSONObject, k: String) = o.opt(k)?.takeIf { it != JSONObject.NULL && it != "" && it != false && it != 0 }?.toString() ?: ""
    fun books(ctx: Context): List<JSONObject> = try { JSONArray(LifeStore.get(ctx, "library_books") ?: "[]").let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } } catch (e: Exception) { emptyList() }

    /** Same shape as ccNative.libraryPage(sort), without the week chart and finish-by plan. */
    fun page(ctx: Context, sort: String): JSONObject {
        val all = books(ctx); val coll = java.text.Collator.getInstance(java.util.Locale.US)
        val sorted = when (sort) {
            "oldest" -> all.sortedWith { a, c -> s(a, "dateCompleted").compareTo(s(c, "dateCompleted")) }
            "title" -> all.sortedWith { a, c -> coll.compare(s(a, "title"), s(c, "title")) }
            "author" -> all.sortedWith { a, c -> coll.compare(s(a, "author"), s(c, "author")) }
            "rating" -> all.sortedWith { a, c -> num(c.opt("rating")).compareTo(num(a.opt("rating"))) }
            else -> all.sortedWith { a, c -> s(c, "dateCompleted").compareTo(s(a, "dateCompleted")) }
        }
        val yr = LocalDate.now().year.toString()
        val d = LifeDaily.day(ctx, LocalDate.now().toString()) ?: JSONObject()
        return JSONObject().put("state", d.optString("gaAudiobook")).put("text", d.optString("gaAudiobookText")).put("time", d.optString("gaAudiobookTime"))
            .put("count", all.size).put("year", all.count { s(it, "dateCompleted").isNotEmpty() && s(it, "dateCompleted").take(4) == yr })
            .put("books", JSONArray(sorted.map { b -> JSONObject().put("id", b.opt("id")?.toString() ?: "").put("title", s(b, "title")).put("author", s(b, "author"))
                .put("date", s(b, "dateCompleted")).put("rating", num(b.opt("rating")).let { if (it.isNaN()) 0.0 else it }).put("notes", s(b, "notes"))
                .put("readingNotes", b.optJSONArray("readingNotes") ?: JSONArray()) }))
    }

    // ── Self-check against the Command Center ──
    fun lastOk(ctx: Context) = p(ctx).getLong("ok", 0L)
    fun failing(ctx: Context) = p(ctx).getLong("bad", 0L) > lastOk(ctx)
    fun info(ctx: Context) = p(ctx).getString("info", "") ?: ""
    fun check(ctx: Context, sort: String, cc: JSONObject) {
        val app = ctx.applicationContext
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ Thread {
            try {
                val m = page(app, sort); val diffs = ArrayList<String>()
                listOf("count", "year").forEach { k -> if (m.optInt(k) != cc.optInt(k)) diffs += "$k ${m.optInt(k)}≠${cc.optInt(k)}" }
                listOf("state", "text", "time").forEach { k -> if (m.optString(k) != cc.optString(k)) diffs += "today's $k" }
                val mb = m.getJSONArray("books"); val tb = cc.optJSONArray("books") ?: JSONArray()
                val ordered = sort != "title" && sort != "author"   // name sorting can differ slightly between the two (letters vs. locale rules)
                val mm = (0 until mb.length()).map { mb.getJSONObject(it) }; val tm = (0 until tb.length()).map { tb.getJSONObject(it) }
                if (ordered && mm.map { it.optString("id") } != tm.map { it.optString("id") }) diffs += "book order"
                val byId = mm.associateBy { it.optString("id") }
                tm.forEach { t -> val b = byId[t.optString("id")] ?: run { diffs += "“${t.optString("title").take(18)}” missing"; null } ?: return@forEach
                    val bad = listOf("title", "author", "date", "notes").filter { b.optString(it) != t.optString(it) } + (if (b.optDouble("rating") != t.optDouble("rating")) listOf("rating") else emptyList()) +
                        (if (b.optJSONArray("readingNotes").toString() != t.optJSONArray("readingNotes").toString()) listOf("reading notes") else emptyList())
                    if (bad.isNotEmpty()) diffs += "“${t.optString("title").take(18)}” (${bad.joinToString("/")})" }
                val e = p(app).edit()
                if (diffs.isEmpty()) { val runs = p(app).getInt("runs", 0) + 1
                    e.putLong("ok", System.currentTimeMillis()).putInt("runs", runs).putString("info", "${tm.size} books and today's listening match ($runs checks in a row)") }
                else e.putLong("bad", System.currentTimeMillis()).putInt("runs", 0).putString("info", "Differs: " + diffs.take(3).joinToString(", ") + (if (diffs.size > 3) " +${diffs.size - 3}" else ""))
                e.apply()
            } catch (e: Exception) { }
        }.start() }, 2500L)
    }
}
