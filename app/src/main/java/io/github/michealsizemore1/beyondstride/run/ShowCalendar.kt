package io.github.michealsizemore1.beyondstride.run

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * 📺 Show calendar (Dec 27 2026, owner: "Add to my BeyondStride calendar when all new shows will be ready").
 * Once a day (from SysHealth.hourly) reads status/show-schedule.json in BeyondStride's own repo (one public GET) and keeps
 * the next N weeks of "ready" / "post on YouTube" items in the Life calendar (BeyondStride's copy, through LifeWrite.event).
 * Event ids are "show-<key>-<date>", so each one is written once and changed only when the schedule changes; future
 * show events no longer in the schedule are removed. Past events and your own events are never touched. Nothing is sent.
 */
object ShowCalendar {
    private const val URL_ = "https://raw.githubusercontent.com/michealsizemore1/beyondstride/main/status/show-schedule.json"
    private fun p(ctx: Context) = ctx.getSharedPreferences("showcal", 0)

    @Synchronized fun daily(ctx: Context, force: Boolean = false) {
        val today = LocalDate.now()
        if (!force && p(ctx).getString("day", "") == today.toString()) return
        val cur = LifeStore.get(ctx, "journal_calendar_events") ?: return      // the Life copy isn't ready yet: try next hour
        val sched = try {
            val c = URL(URL_ + "?t=" + System.currentTimeMillis() / 600_000).openConnection() as HttpURLConnection
            c.connectTimeout = 15_000; c.readTimeout = 20_000; c.setRequestProperty("User-Agent", "BeyondStride"); c.useCaches = false
            if (c.responseCode != 200) return
            JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        } catch (e: Exception) { return }
        val have = HashMap<String, JSONObject>()
        try { val a = JSONArray(cur); for (i in 0 until a.length()) a.optJSONObject(i)?.let { e -> val id = e.optString("id"); if (id.startsWith("show-")) have[id] = e } } catch (e: Exception) { return }
        val weeks = sched.optInt("weeks", 8).coerceIn(1, 16); val end = today.plusWeeks(weeks.toLong())
        val want = LinkedHashMap<String, JSONObject>()
        val items = sched.optJSONArray("items") ?: JSONArray()
        for (i in 0 until items.length()) {
            val it = items.optJSONObject(i) ?: continue
            val key = it.optString("key"); if (key.isEmpty()) continue; val dow = it.optInt("dow", 0); if (dow !in 1..7) continue
            val every = it.optInt("every", 1).coerceAtLeast(1)
            val anchor = it.optString("anchor").takeIf { s -> s.isNotEmpty() }?.let { s -> try { LocalDate.parse(s) } catch (e: Exception) { null } }
            val from = it.optString("from").takeIf { s -> s.isNotEmpty() }?.let { s -> try { LocalDate.parse(s) } catch (e: Exception) { null } }
            val until = it.optString("until").takeIf { s -> s.isNotEmpty() }?.let { s -> try { LocalDate.parse(s) } catch (e: Exception) { null } }
            var d = today
            while (!d.isAfter(end)) {
                val ok = d.dayOfWeek.value == dow && (from == null || !d.isBefore(from)) && (until == null || !d.isAfter(until)) &&
                    (every == 1 || anchor == null || (!d.isBefore(anchor) && ChronoUnit.DAYS.between(anchor, d) % (7L * every) == 0L))
                if (ok) want["show-$key-$d"] = JSONObject().put("date", d.toString()).put("title", it.optString("title")).put("time", it.optString("time"))
                    .put("note", it.optString("note")).put("rem", it.optInt("reminder", -1))
                d = d.plusDays(1)
            }
        }
        var changed = 0
        for ((id, w) in want) {
            val h = have[id]
            if (h != null && h.optString("title") == w.optString("title") && h.optString("time") == w.optString("time") && h.optString("note") == w.optString("note")) continue
            LifeWrite.event(ctx, CcEngine.web, id, w.optString("date"), w.optString("title"), w.optString("time"), w.optString("note"), w.optInt("rem", -1)); changed++
        }
        for ((id, h) in have) {   // future show events that left the schedule
            if (id in want) continue
            val d = try { LocalDate.parse(h.optString("date")) } catch (e: Exception) { continue }
            if (d.isBefore(today)) continue
            LifeWrite.eventDelete(ctx, CcEngine.web, id); changed++
        }
        if (changed > 0) try { CalendarReminders.refresh(ctx) } catch (e: Exception) { }
        p(ctx).edit().putString("day", today.toString()).putInt("changed", changed).apply()
        SysHealth.mark(ctx, "showcal")
    }
}
