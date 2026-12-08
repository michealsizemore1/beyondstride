package io.github.michealsizemore1.beyondstride.run

import android.content.Context
import org.json.JSONObject

/**
 * 📖 Chronicle (com.sizemore.chronicle, the Bible-in-a-year app, Dec 6 2026) → Life tab.
 * Chronicle shares only which plan days were completed on which dates (its ProgressProvider, which checks it's
 * really BeyondStride by signing certificate). For each date in the last 7 days with a completed day, the Life
 * page's 🎧 Bible Audio check (spBibleAudio) is set green once; a date already applied is never touched again, so
 * clearing the check by hand sticks. Runs from CcEngine.ready (when the hidden Life page is up). Writes go through
 * the CC (ccNative.setCheck), like every other Life check.
 * Dec 6 2026 (owner: Chronicle = the "listen" part of the morning, the study = the "think and pray" part): it also tells
 * the morning Bible study (bibleStudy.nChron, BeyondStride's copy of daily-planner-biblestudy.js) Chronicle's day for
 * today and whether it's been heard — a heard day completes the study's Read step, and a moved Chronicle plan moves the
 * study to the same reading (as an MM-DD of the One Year Chronological list in assets/life/bible.json).
 */
object ChronicleLink {
    private val URI = android.net.Uri.parse("content://com.sizemore.chronicle.progress")
    private fun prefs(c: Context) = c.getSharedPreferences("chronicle_link", 0)

    fun read(c: Context): JSONObject? = if (!SizemoreSig.trusted(c, "com.sizemore.chronicle", "com.sizemore.chronicle.progress")) null else try {
        c.contentResolver.query(URI, null, null, null, null)?.use { cur -> if (cur.moveToFirst()) JSONObject(cur.getString(0)) else null }
    } catch (e: Exception) { null }

    fun sync(c: Context) {
        Thread {
            val j = read(c) ?: return@Thread
            SysHealth.mark(c, "chronicle")
            val done = j.optJSONObject("done") ?: return@Thread
            study(c, j, done)
            val p = prefs(c); val applied = p.getStringSet("applied", emptySet())!!.toMutableSet()
            val today = java.time.LocalDate.now()
            val todo = done.keys().asSequence().filter { d ->
                d !in applied && try { val ld = java.time.LocalDate.parse(d); !ld.isAfter(today) && !ld.isBefore(today.minusDays(7)) } catch (e: Exception) { false }
            }.sorted().toList()
            if (todo.isEmpty()) return@Thread
            CcEngine.ui.post { apply(c, todo, 0, applied) }
        }.start()
    }

    private var keys: List<String>? = null
    private fun mmdd(c: Context, day: Int): String = try {
        val k = keys ?: JSONObject(c.assets.open("life/bible.json").bufferedReader().use { it.readText() }).getString("oyb").split('|').map { it.substringBefore(':') }.also { keys = it }
        k.getOrNull(day - 1).orEmpty()
    } catch (e: Exception) { "" }
    private fun study(c: Context, j: JSONObject, done: JSONObject) {
        val today = java.time.LocalDate.now()
        val raw = try { java.time.temporal.ChronoUnit.DAYS.between(java.time.LocalDate.parse(j.optString("start")), today).toInt() + 1 } catch (e: Exception) { return }
        // The plan has 365 days. In a leap year (first in 2028) a Jan 1 start reaches day 366 on Dec 31: treat it as day 365,
        // the year's last reading (12-31 in bible.json), instead of skipping the day (audit fix N11). Other years are unchanged.
        val day = if (raw == 366 && today.isLeapYear && today.monthValue == 12 && today.dayOfMonth == 31) 365 else raw
        if (day !in 1..365) return
        val t = today.toString(); val heard = done.has(t); val md = mmdd(c, day)
        CcEngine.ui.post {
            CcEngine.web?.evaluateJavascript("(window.bibleStudy&&bibleStudy.nChron)?bibleStudy.nChron(${JSONObject.quote(t)},${JSONObject.quote(md)},$day,$heard):null", null)
        }
    }

    private fun apply(c: Context, dates: List<String>, i: Int, applied: MutableSet<String>) {
        if (i >= dates.size) {
            // keep the record small: only the last 30 days matter
            val cut = java.time.LocalDate.now().minusDays(30).toString()
            prefs(c).edit().putStringSet("applied", applied.filter { it >= cut }.toSet()).apply()
            // setCheck for a past date moved the hidden Life page to that day: bring it back to today (audit fix N5),
            // so typing in 📓 Full view doesn't save to yesterday.
            val today = java.time.LocalDate.now().toString()
            if (dates.any { it != today }) CcEngine.web?.evaluateJavascript("(window.ccNative&&ccNative.realDay)?ccNative.realDay():null", null)
            return
        }
        val w = CcEngine.web ?: return
        val d = dates[i]
        val arg = if (d == java.time.LocalDate.now().toString()) "" else "," + JSONObject.quote(d)
        w.evaluateJavascript("(window.ccNative&&ccNative.setCheck)?ccNative.setCheck('spBibleAudio','green'$arg):null") { r ->
            if (r == "true") applied.add(d)
            CcEngine.ui.post { apply(c, dates, i + 1, applied) }
        }
    }
}
