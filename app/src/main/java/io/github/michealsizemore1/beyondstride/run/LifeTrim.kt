package io.github.michealsizemore1.beyondstride.run

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate

/**
 * 💾 Making room in the Life page (Dec 27 2026, owner's screenshot: "Life storage is 80% full", largest items were
 * old days' foodLog — the meal log the Command Center kept before BeyondStride's own Nutrition took over).
 *
 * The page has about 10 MB of browser storage. For each planner_<date> older than [DAYS] days whose foodLog is big,
 * the full foodLog is first copied into files/life_archive/foodlog-<YYYY-MM>.json (backed up and restored with the
 * rest of BeyondStride, see Backup.DIRS), then the day keeps only a slim foodLog (each item's name and its numbers,
 * no pictures or long text) — enough for Search and the day's food names. The edit goes through [LifeStore.edit], so
 * BeyondStride's copy changes first and the page gets the slimmer day at the next sync. Nothing is thrown away.
 */
object LifeTrim {
    private const val DAYS = 30L
    private const val BIG = 4_000          // only foodLogs bigger than this (characters) are slimmed
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("lifetrim", Context.MODE_PRIVATE)
    fun archiveDir(ctx: Context) = File(ctx.filesDir, "life_archive").apply { mkdirs() }

    /** At most once a day, only while the page is 70%+ full. */
    fun maybe(ctx: Context, pct: Int) {
        if (pct < 70) return
        val today = LocalDate.now().toString()
        if (prefs(ctx).getString("day", "") == today) return
        prefs(ctx).edit().putString("day", today).apply()
        LifeStore.after { run(ctx) }
    }

    private fun slim(item: Any?): Any? {
        if (item !is JSONObject) return if (item is String && item.length > 200) item.take(200) else item
        val o = JSONObject()
        item.keys().forEach { k -> val v = item.opt(k)
            when (v) {
                is Number, is Boolean -> o.put(k, v)
                is String -> if (v.length <= 120 && !v.startsWith("data:")) o.put(k, v)
                else -> { }   // nested lists/objects (photos, ingredients) stay only in the archive
            } }
        return o
    }

    fun run(ctx: Context): Int {
        val cut = LocalDate.now().minusDays(DAYS)
        var n = 0; var saved = 0L
        val keys = LifeStore.keys(ctx).filter { it.startsWith("planner_") }.sorted()
        for (k in keys) {
            val d = try { LocalDate.parse(k.removePrefix("planner_")) } catch (e: Exception) { continue }
            if (!d.isBefore(cut)) continue
            val raw = LifeStore.get(ctx, k) ?: continue
            val o = try { JSONObject(raw) } catch (e: Exception) { continue }
            val fl = o.optJSONArray("foodLog") ?: continue
            val flS = fl.toString(); if (flS.length < BIG) continue
            // 1) archive the full foodLog (merged into that month's file; an existing entry for the day is kept)
            val f = File(archiveDir(ctx), "foodlog-${d.toString().take(7)}.json")
            val arch = try { if (f.exists()) JSONObject(f.readText()) else JSONObject() } catch (e: Exception) { JSONObject() }
            if (!arch.has(d.toString())) { arch.put(d.toString(), fl)
                val tmp = File(f.path + ".tmp"); tmp.writeText(arch.toString()); if (!tmp.renameTo(f)) continue }
            if (!(try { JSONObject(f.readText()).has(d.toString()) } catch (e: Exception) { false })) continue   // never slim without a safe copy
            // 2) slim the day in BeyondStride's copy (the page takes it at the next sync)
            val slimArr = JSONArray(); for (i in 0 until fl.length()) slimArr.put(slim(fl.opt(i)))
            LifeStore.edit(ctx, k) { cur -> try { JSONObject(cur ?: return@edit null).apply { put("foodLog", slimArr); put("foodLogArchived", true) }.toString() } catch (e: Exception) { null } }
            n++; saved += flS.length - slimArr.toString().length
        }
        prefs(ctx).edit().putInt("lastDays", n).putLong("lastSaved", saved).putLong("at", System.currentTimeMillis()).apply()
        return n
    }
    /** For the Life settings card: "Moved N old days' meal logs to the archive (X MB freed)". */
    fun note(ctx: Context): String = prefs(ctx).let { p -> val n = p.getInt("lastDays", 0); if (n == 0) "" else
        "🗄 Made room: $n older days' meal logs moved to BeyondStride's archive (about ${"%.1f".format(p.getLong("lastSaved", 0) / 1_048_576.0)} MB). They're in your backup." }
}
