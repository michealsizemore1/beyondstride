package io.github.michealsizemore1.beyondstride.run

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * 💾 The Life backup made by BeyondStride from its own copy of the Life data (Dec 25 2026, owner: first step of no longer
 * needing the Command Center page). Until now life_backup.json was put together by the hidden Command Center page
 * (`ccNative.lifeBackup`), so it needed the page running and a Blob picture came out empty. Now it's written here from
 * [LifeStore] — every saved item and every picture/file/journal record — in the same format (version 2, `source`
 * "beyondstride"), streamed to the file so a big library never sits in memory. Pictures kept as Blobs are stored as data
 * links ({__blob,data}); the page's restore turns them back into Blobs.
 *
 * Used only when the copy is known to match the page ([ready]): the last check found nothing to re-copy, its item count
 * equals the page's, and both checks are recent. Otherwise [CcEngine.exportLife] falls back to the page as before.
 * Never secrets: the same name/value rule as the copy and the old backup.
 */
object LifeBackupNative {
    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences("lifebackupnative", 0)

    /** The copy can stand in for the page right now. */
    fun ready(ctx: Context): Boolean {
        val now = System.currentTimeMillis()
        return LifeStore.inStep(ctx) && LifeStore.count(ctx) > 0 && LifeStore.pageItems(ctx) == LifeStore.count(ctx) &&
            LifeStore.idbInStep(ctx) &&
            now - LifeStore.lastOk(ctx) < 36 * 3600_000L && now - LifeStore.idbOkAt(ctx) < 72 * 3600_000L
    }
    fun why(ctx: Context): String = when {
        LifeStore.count(ctx) == 0 -> "the copy is empty"
        !LifeStore.inStep(ctx) -> "the copy was still catching up at its last check"
        LifeStore.pageItems(ctx) != LifeStore.count(ctx) -> "the copy has ${LifeStore.count(ctx)} items, the page ${LifeStore.pageItems(ctx)}"
        !LifeStore.idbInStep(ctx) -> "the pictures/files were still catching up at their last check"
        System.currentTimeMillis() - LifeStore.lastOk(ctx) >= 36 * 3600_000L -> "the copy hasn't been checked for over a day (open Life)"
        else -> "the picture/file stores haven't been checked for 3 days (open Life)"
    }

    /**
     * Writes [out] from the copy, on the copy's thread (so it includes every save handed over before it). Returns
     * "N items · M pictures/files" or null when it couldn't. Call off the main thread.
     */
    fun write(ctx: Context, out: File): String? = LifeStore.onCopy(120_000L) {
        val app = ctx.applicationContext
        val tmp = File(out.parentFile, out.name + ".native.tmp")
        var items = 0; var files = 0
        try {
            tmp.bufferedWriter().use { w ->
                w.write("{\"format\":\"beyondstride-life-backup\",\"version\":2,\"source\":\"beyondstride\",\"createdAt\":")
                w.write(JSONObject.quote(java.time.Instant.now().toString()))
                w.write(",\"localStorage\":{")
                LifeStore.keys(app).sorted().forEach { k ->
                    if (!LifeStore.safeName(k)) return@forEach
                    val v = LifeStore.get(app, k) ?: return@forEach
                    if (v.contains("sk-ant-")) return@forEach
                    if (items > 0) w.write(","); w.write(JSONObject.quote(k)); w.write(":"); w.write(JSONObject.quote(v)); items++
                }
                w.write("},\"indexedDB\":{")
                // \u0001idb|<db>|<store>|<key JSON> → { db: { store: [[key, value], …] } }
                val groups = LinkedHashMap<String, LinkedHashMap<String, MutableList<String>>>()
                LifeStore.idbAll(app).sorted().forEach { k ->
                    val parts = k.removePrefix(LifeStore.IDB).split('|', limit = 3); if (parts.size < 3) return@forEach
                    groups.getOrPut(parts[0]) { LinkedHashMap() }.getOrPut(parts[1]) { ArrayList() }.add(k)
                }
                var firstDb = true
                groups.forEach { (db, stores) ->
                    if (!firstDb) w.write(","); firstDb = false
                    w.write(JSONObject.quote(db)); w.write(":{")
                    var firstSt = true
                    stores.forEach { (st, keys) ->
                        if (!firstSt) w.write(","); firstSt = false
                        w.write(JSONObject.quote(st)); w.write(":[")
                        var firstRec = true
                        keys.forEach { k ->
                            val v = LifeStore.get(app, k)?.trim() ?: return@forEach
                            // Each record is the page's JSON [key, value] (JSON.stringify), put in as it is.
                            if (!v.startsWith("[") || !v.endsWith("]") || v.contains("sk-ant-")) return@forEach
                            if (!firstRec) w.write(","); firstRec = false
                            w.write(v); files++
                        }
                        w.write("]")
                    }
                    w.write("}")
                }
                w.write("},\"items\":$items,\"files\":$files}")
            }
            // The whole file must be valid JSON before it replaces the last good one.
            if (items == 0 || !tmp.bufferedReader().use { r -> r.read() == '{'.code }) throw IllegalStateException("empty")
            if (!tmp.renameTo(out)) { out.delete(); if (!tmp.renameTo(out)) throw IllegalStateException("couldn't save the file") }
            val info = "$items items · $files pictures/files"
            p(app).edit().putLong("at", System.currentTimeMillis()).putString("info", info).putString("err", "").apply()
            info
        } catch (e: Throwable) {
            tmp.delete(); p(app).edit().putString("err", (e.message ?: e.javaClass.simpleName).take(120)).putLong("errAt", System.currentTimeMillis()).apply(); null
        }
    }
    fun lastAt(ctx: Context) = p(ctx).getLong("at", 0L)
    fun lastErr(ctx: Context) = p(ctx).getString("err", "") ?: ""
}
