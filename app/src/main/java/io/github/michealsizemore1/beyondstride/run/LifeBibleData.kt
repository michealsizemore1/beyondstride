package io.github.michealsizemore1.beyondstride.run

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/**
 * 🌱 Stage 4 of the Life tab's independence (Dec 5 2026): Bible & Bible Study read from BeyondStride's own copy of the
 * Life data ([LifeStore]) — the Daily Bible Study card (status, passages, memory verse, plan), the saved studies
 * (bstudy_<date>) and the Bible checks/Daily Bread — with the One Year Chronological readings and book names copied
 * from the Command Center into assets/life/bible.json. Same rules as daily-planner-biblestudy.js (readingFor, parseSeg,
 * segLabel, memoryLine, plan).
 *
 * The Command Center is still in charge (nothing removed; studies and AI still run there). [check] compares this
 * reading with the Command Center's after each Bible page load and records the result (System health).
 */
object LifeBibleData {
    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences("lifebible", 0)
    @Volatile private var books: List<String>? = null
    @Volatile private var oyb: Map<String, String>? = null
    private fun load(ctx: Context) {
        if (books != null) return
        try { val o = JSONObject(ctx.assets.open("life/bible.json").bufferedReader().readText())
            books = o.getJSONArray("books").let { a -> (0 until a.length()).map { a.getString(it) } }
            oyb = o.getString("oyb").split("|").associate { x -> val i = x.indexOf(':'); x.substring(0, i) to x.substring(i + 1) }
        } catch (e: Exception) { books = emptyList(); oyb = emptyMap() }
    }
    private fun ls(ctx: Context, k: String): Any? = LifeStore.get(ctx, k)?.let { try { org.json.JSONTokener(it).nextValue() } catch (e: Exception) { null } }
    private fun lsObj(ctx: Context, k: String) = ls(ctx, k) as? JSONObject

    // ── Passages ──
    class Seg(val b: String, val c1: Int, val v1: Int, val c2: Int, val v2: Int)
    private fun titleCase(b: String) = Regex("(^|\\s)([a-z])").replace(b.lowercase()) { it.groupValues[1] + it.groupValues[2].uppercase() }.replaceFirst(Regex("\\bOf\\b"), "of")
    fun bookName(ctx: Context, raw: String): String {
        load(ctx); val b = raw.replace(Regex("\\s+"), " ").trim(); var l = b.lowercase()
        if (l == "psalm") l = "psalms"; if (l == "song" || l == "song of songs") l = "song of solomon"
        return books!!.firstOrNull { it.lowercase() == l } ?: books!!.firstOrNull { l.length >= 3 && it.lowercase().startsWith(l) } ?: titleCase(b)
    }
    private val SEG = Regex("^((?:[1-3]\\s*)?[A-Za-z][A-Za-z .]*?)\\s+(\\d+)(?::(\\d+))?(?:\\s*[-–]\\s*(\\d+)(?::(\\d+))?)?\\s*$")
    fun parseSeg(ctx: Context, t: String): Seg? {
        val m = SEG.find(t.trim()) ?: return null; val g = m.groupValues
        val b = bookName(ctx, g[1]); val c1 = g[2].toInt(); val v1 = g[3].toIntOrNull() ?: 0; var c2 = c1; var v2 = 0
        if (g[4].isNotEmpty()) { if (g[5].isNotEmpty()) { c2 = g[4].toInt(); v2 = g[5].toInt() } else if (v1 != 0) v2 = g[4].toInt() else c2 = g[4].toInt() } else if (v1 != 0) v2 = v1
        return Seg(b, c1, v1, c2, v2)
    }
    fun parseSegs(ctx: Context, text: String) = text.split(Regex("\\s*;\\s*")).mapNotNull { parseSeg(ctx, it) }
    fun segLabel(s: Seg) = s.b + " " + s.c1 + (if (s.v1 != 0) ":" + s.v1 else "") +
        (if (s.c2 != s.c1) "–" + s.c2 + (if (s.v2 != 0) ":" + s.v2 else "") else if (s.v2 != 0 && s.v2 != s.v1) "–" + s.v2 else "")
    private fun segOf(o: JSONObject) = Seg(o.optString("b"), o.optInt("c1"), o.optInt("v1"), o.optInt("c2"), o.optInt("v2"))

    // ── Plan & today's reading ──
    fun plan(ctx: Context): JSONObject { val p = lsObj(ctx, "bstudy_plan") ?: return JSONObject().put("type", "oneyear"); if (!p.has("type")) p.put("type", if (p.has("book")) "book" else "oneyear"); return p }
    private fun oybReading(ctx: Context, md: String): String { load(ctx); return lsObj(ctx, "bstudy_oyb_fix")?.optString(md)?.takeIf { it.isNotEmpty() } ?: oyb!![md] ?: "" }
    private fun mdLong(md: String) = try { LocalDate.parse("2026-$md").format(java.time.format.DateTimeFormatter.ofPattern("MMMM d", java.util.Locale.US)) } catch (e: Exception) { md }
    private fun mdShort(md: String) = try { LocalDate.parse("2026-$md").format(java.time.format.DateTimeFormatter.ofPattern("MMM d", java.util.Locale.US)) } catch (e: Exception) { md }
    /** label + text of the reading for [date] (same as readingFor). */
    fun readingFor(ctx: Context, date: String, dayOverride: String): Pair<String, String> {
        val p = plan(ctx)
        if (p.optString("type") == "oneyear") { val md = dayOverride.ifEmpty { date.substring(5, 10) }; return "One Year Chronological · " + mdLong(md) to oybReading(ctx, md) }
        if (p.optString("type") == "book" && p.optString("book").isNotEmpty()) { val t = p.optString("book") + " " + p.opt("chapter"); return "Reading plan · $t" to t }
        val verse = LifeDaily.day(ctx, date)?.optString("spDailyBreadText")?.takeIf { it.isNotEmpty() } ?: LifeStore.get(ctx, "medit_scripture") ?: ""
        val ref = Regex("((?:[1-3]\\s*)?[A-Za-z][A-Za-z ]+\\s+\\d+:\\d+)").find(verse)?.groupValues?.get(1)
        val sg = ref?.let { parseSeg(ctx, it) }
        return if (sg != null) "Daily Bread · " + segLabel(sg) to (sg.b + " " + sg.c1) else "Psalm 46" to "Psalms 46"
    }
    private fun dayPick(ctx: Context, today: String) = lsObj(ctx, "bstudy_day")?.takeIf { it.optString("date") == today }?.optString("day").orEmpty()
    fun memoryLine(ctx: Context): String { val wk = LocalDate.now().let { it.minusDays((it.dayOfWeek.value - 1).toLong()) }.toString()
        val m = lsObj(ctx, "bstudy_mem_$wk") ?: return ""; return "“" + m.optString("text") + "” — " + m.optString("ref") }

    /** Same as bibleStudy.info(): status, label, passages, memory, step, planType, day, planLabel. */
    fun info(ctx: Context): JSONObject {
        val today = LocalDate.now().toString(); val sv = lsObj(ctx, "bstudy_$today"); val dp = dayPick(ctx, today)
        val segs = sv?.optJSONArray("segs")
        val (label, passages) = if (segs != null) sv.optString("label") to (0 until segs.length()).joinToString("; ") { segLabel(segOf(segs.getJSONObject(it))) }
            else readingFor(ctx, today, dp).let { (l, t) -> l to (parseSegs(ctx, t).joinToString("; ") { segLabel(it) }.ifEmpty { t }) }
        val steps = listOf("Open", "Read", "Study", "Worship", "Close"); val p = plan(ctx)
        return JSONObject().put("status", if (sv?.optBoolean("finished") == true) "done" else if (sv?.has("study") == true && !sv.isNull("study")) "progress" else "new")
            .put("label", label).put("passages", passages).put("memory", memoryLine(ctx))
            .put("step", sv?.opt("step").let { if (it is Number) steps.getOrElse(it.toInt()) { "" } else "" })
            .put("planType", p.optString("type")).put("day", mdShort(dp.ifEmpty { today.substring(5, 10) }))
            .put("planLabel", when (p.optString("type")) { "oneyear" -> "Plan"; "book" -> p.optString("book") + (if (p.optBoolean("done")) " — finished" else " · ch. " + p.opt("chapter")); else -> "Daily Bread verse" })
    }
    /** Days with a saved study, oldest first (bibleStudy.nDates). */
    fun dates(ctx: Context): List<String> = LifeStore.keys(ctx).filter { Regex("^bstudy_\\d{4}-\\d{2}-\\d{2}$").matches(it) }
        .filter { k -> lsObj(ctx, k)?.let { it.has("study") && !it.isNull("study") } == true }.map { it.removePrefix("bstudy_") }.sorted()
    /** The Bible page's checks and Daily Bread text for today. */
    fun page(ctx: Context): JSONObject { val d = LifeDaily.day(ctx, LocalDate.now().toString()) ?: JSONObject()
        return JSONObject().put("text", d.optString("spDailyBreadText")).put("checks", JSONObject().apply { listOf("spDailyBread", "spBibleAudio", "spWorship", "spAIPrayer").forEach { put(it, d.optString(it)) } }) }

    // ── Self-check against the Command Center ──
    fun lastOk(ctx: Context) = p(ctx).getLong("ok", 0L)
    fun failing(ctx: Context) = p(ctx).getLong("bad", 0L) > lastOk(ctx)
    fun info2(ctx: Context) = p(ctx).getString("info", "") ?: ""
    /** [cc] = {info, page} as the Bible page gets them; [ccDates] = bibleStudy.nDates(). */
    fun check(ctx: Context, cc: JSONObject, ccDates: List<String>?) {
        val app = ctx.applicationContext
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ Thread {
            try {
                val diffs = ArrayList<String>()
                cc.optJSONObject("info")?.let { t -> val m = info(app)
                    listOf("status", "label", "passages", "memory", "step", "planType", "day", "planLabel").forEach { k -> if (m.optString(k) != t.optString(k)) diffs += "$k “${m.optString(k).take(18)}”≠“${t.optString(k).take(18)}”" } }
                cc.optJSONObject("page")?.let { t -> val m = page(app)
                    if (m.optString("text") != t.optString("text")) diffs += "Daily Bread text"
                    val tc = t.optJSONObject("checks") ?: JSONObject(); val mc = m.getJSONObject("checks")
                    tc.keys().forEach { k -> if (mc.optString(k) != tc.optString(k)) diffs += "$k ${mc.optString(k).ifEmpty { "–" }}≠${tc.optString(k).ifEmpty { "–" }}" } }
                if (ccDates != null) { val md = dates(app); if (md != ccDates) diffs += "saved studies ${md.size}≠${ccDates.size}" }
                val now = System.currentTimeMillis(); val e = p(app).edit()
                if (diffs.isEmpty()) { val runs = p(app).getInt("runs", 0) + 1
                    e.putLong("ok", now).putInt("runs", runs).putString("info", "Bible Study card, checks and ${ccDates?.size ?: 0} saved studies match ($runs checks in a row)") }
                else e.putLong("bad", now).putInt("runs", 0).putString("info", "Differs: " + diffs.take(3).joinToString(", ") + (if (diffs.size > 3) " +${diffs.size - 3}" else ""))
                e.apply()
            } catch (e: Exception) { }
        }.start() }, 2500L)
    }
}
