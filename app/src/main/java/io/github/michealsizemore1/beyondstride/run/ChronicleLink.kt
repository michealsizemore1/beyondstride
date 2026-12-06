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
 */
object ChronicleLink {
    private val URI = android.net.Uri.parse("content://com.sizemore.chronicle.progress")
    private fun prefs(c: Context) = c.getSharedPreferences("chronicle_link", 0)

    fun read(c: Context): JSONObject? = try {
        c.contentResolver.query(URI, null, null, null, null)?.use { cur -> if (cur.moveToFirst()) JSONObject(cur.getString(0)) else null }
    } catch (e: Exception) { null }

    fun sync(c: Context) {
        Thread {
            val j = read(c) ?: return@Thread
            val done = j.optJSONObject("done") ?: return@Thread
            val p = prefs(c); val applied = p.getStringSet("applied", emptySet())!!.toMutableSet()
            val today = java.time.LocalDate.now()
            val todo = done.keys().asSequence().filter { d ->
                d !in applied && try { val ld = java.time.LocalDate.parse(d); !ld.isAfter(today) && !ld.isBefore(today.minusDays(7)) } catch (e: Exception) { false }
            }.sorted().toList()
            if (todo.isEmpty()) return@Thread
            CcEngine.ui.post { apply(c, todo, 0, applied) }
        }.start()
    }

    private fun apply(c: Context, dates: List<String>, i: Int, applied: MutableSet<String>) {
        if (i >= dates.size) {
            // keep the record small: only the last 30 days matter
            val cut = java.time.LocalDate.now().minusDays(30).toString()
            prefs(c).edit().putStringSet("applied", applied.filter { it >= cut }.toSet()).apply()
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
