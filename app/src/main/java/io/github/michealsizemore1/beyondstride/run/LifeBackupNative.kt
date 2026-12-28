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
 * Since Dec 25 2026 the copy is the master, so it always makes the backup once it has anything ([ready]).
 * Never secrets: the same name/value rule as the copy and the old backup.
 */
object LifeBackupNative {
    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences("lifebackupnative", 0)

    /** Since Dec 25 2026 the copy is the master: it makes the backup whenever it has anything (a brand-new phone before the
     *  first copy still falls back to the page). */
    fun ready(ctx: Context): Boolean = LifeStore.count(ctx) > 0
    fun why(ctx: Context): String = "BeyondStride's copy is still empty (open Life once)"

    /**
     * Writes [out] from the copy, on the copy's thread (so it includes every save handed over before it). Returns
     * "N items · M pictures/files" or null when it couldn't. Call off the main thread.
     */
    fun write(ctx: Context, out: File): String? {
        // Set when the caller stopped waiting (timeout): the queued write then never replaces the file later on.
        val cancelled = java.util.concurrent.atomic.AtomicBoolean(false)
        val r = writeOnCopy(ctx, out, cancelled)
        if (r == null) cancelled.set(true)
        return r
    }
    private fun writeOnCopy(ctx: Context, out: File, cancelled: java.util.concurrent.atomic.AtomicBoolean): String? = LifeStore.onCopy(120_000L) {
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
            // The caller timed out, or a restore put its file in place meanwhile (CcEngine "pending"): keep that file.
            if (cancelled.get()) throw IllegalStateException("took too long")
            if (app.getSharedPreferences("lifebackup", 0).getBoolean("pending", false)) throw IllegalStateException("a restore is waiting")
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
