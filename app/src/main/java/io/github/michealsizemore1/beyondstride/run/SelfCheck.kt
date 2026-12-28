package io.github.michealsizemore1.beyondstride.run

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import io.github.michealsizemore1.beyondstride.Nutrition
import io.github.michealsizemore1.beyondstride.R
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/**
 * 🔍 Weekly self-check (Nov 28 2026): looks through your data for things that don't add up, so you hear about them before
 * you notice them — backups, missed day reviews, impossible nutrition or run numbers, and M&C Money registers (future
 * bills counted as pending, old uncleared items, possible duplicates). It only reads; nothing is changed.
 * Runs about once a week from the hourly job (Sunday, daytime) and from Settings → System health → Run the self-check now.
 */
object SelfCheck {
    /** keys = what ✕ Ignore remembers (default: the text). Apps and duplicate items get one key each, so ignoring stays per item. */
    data class Finding(val icon: String, val text: String, val fix: String, val keys: List<String> = listOf(text))
    private fun p(ctx: Context) = ctx.getSharedPreferences("selfcheck", 0)
    fun lastAt(ctx: Context) = p(ctx).getLong("at", 0L)
    /** Last AUTOMATIC weekly run (audit Dec 28 2026: a manual mid-week run no longer makes Sunday's automatic one skip). */
    fun autoAt(ctx: Context) = p(ctx).getLong("autoAt", lastAt(ctx))
    fun notifyOn(ctx: Context) = p(ctx).getBoolean("notify", true)
    fun setNotify(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("notify", on).apply()
    fun last(ctx: Context): List<Finding> = try {
        val a = JSONArray(p(ctx).getString("found", "[]")); (0 until a.length()).map { a.getJSONObject(it) }.map { o ->
            val k = o.optJSONArray("k"); Finding(o.optString("i"), o.optString("t"), o.optString("f"),
                if (k == null) listOf(o.optString("t")) else (0 until k.length()).map { k.getString(it) }) }
            .filter { f -> f.keys.none { it in ignored(ctx) } }
    } catch (e: Exception) { emptyList() }

    // ✕ Ignore (Dec 24 2026, owner: "Disregard the things to look at"): ignored items never show or notify again; a changed
    // problem (another duplicate, a different amount) is a new key and does show. "Show ignored" brings them all back.
    fun ignored(ctx: Context): Set<String> = p(ctx).getStringSet("ignored", emptySet()) ?: emptySet()
    fun ignore(ctx: Context, f: Finding) = p(ctx).edit().putStringSet("ignored", ignored(ctx) + f.keys).apply()
    fun needsIgnoreSetup(ctx: Context) = !p(ctx).getBoolean("ign1", false)
    // Only one check at a time (Dec 24 2026: System health redraws often, and each redraw started its own full check —
    // several copies reading the nightly backup zip at once crashed the app).
    @Volatile private var busy = false
    fun runInBackground(ctx: Context, done: () -> Unit) {
        if (busy) return
        busy = true
        Thread { try { run(ctx.applicationContext) } catch (e: Throwable) { } finally { busy = false }; done() }.start()
    }
    fun unignoreAll(ctx: Context) = p(ctx).edit().remove("ignored").apply()

    private val money = java.text.NumberFormat.getCurrencyInstance(java.util.Locale.US)
    private fun day(s: String) = try { LocalDate.parse(s.take(10)).let { it.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.US) + " " + it.month.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.US) + " " + it.dayOfMonth } } catch (e: Exception) { s }

    /** Runs every check now and saves the result. Call off the main thread. */
    fun run(ctx: Context): List<Finding> {
        val out = mutableListOf<Finding>()
        fun safe(f: () -> Unit) { try { f() } catch (e: Throwable) { } }
        safe { backups(ctx, out) }
        safe { reviews(ctx, out) }
        safe { nutrition(ctx, out) }
        safe { runs(ctx, out) }
        safe { mcMoney(ctx, out) }
        // One time: the owner asked to disregard what the Dec 20 check listed (Family Hub, Mike's future-dated item, 3 duplicates).
        if (!p(ctx).getBoolean("ign1", false)) {
            val k = out.flatMap { it.keys }.filter { it.startsWith("open:") || it.startsWith("future:") || it.startsWith("dup:") }
            p(ctx).edit().putStringSet("ignored", ignored(ctx) + k).putBoolean("ign1", true).apply()
        }
        val ig = ignored(ctx)
        val shown = out.filter { f -> f.keys.none { it in ig } }
        p(ctx).edit().putLong("at", System.currentTimeMillis())
            .putString("found", JSONArray(shown.map { JSONObject().put("i", it.icon).put("t", it.text).put("f", it.fix).put("k", JSONArray(it.keys)) }).toString()).apply()
        return shown
    }

    /** From the hourly job: once a week (Sunday daytime, or after 8 days whatever the day), with a notification if anything turned up. */
    fun weekly(ctx: Context) {
        val now = java.time.LocalDateTime.now(); val since = System.currentTimeMillis() - autoAt(ctx)
        val due = (since > 6 * 86_400_000L && now.dayOfWeek == java.time.DayOfWeek.SUNDAY) || since > 8 * 86_400_000L
        if (!due || now.hour !in 9 until 19) return   // 9 AM – 7 PM, as the screen says (was until 7:59 PM)
        val found = run(ctx)
        p(ctx).edit().putLong("autoAt", System.currentTimeMillis()).apply()
        if (found.isEmpty() || !notifyOn(ctx)) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel("syshealth", "System health", NotificationManager.IMPORTANCE_LOW))
        val pi = PendingIntent.getActivity(ctx, 971, Intent(ctx, SystemHealthActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val text = found.take(3).joinToString("\n") { "${it.icon} ${it.text}" } + (if (found.size > 3) "\n…and ${found.size - 3} more" else "")
        try {
            nm.notify(971, android.app.Notification.Builder(ctx, "syshealth").setSmallIcon(R.drawable.ic_stat_run)
                .setContentTitle("🔍 Weekly self-check: ${found.size} thing${if (found.size == 1) "" else "s"} to look at")
                .setContentText(found.first().text).setStyle(android.app.Notification.BigTextStyle().bigText(text)).setContentIntent(pi).setAutoCancel(true)
                .setLocalOnly(true).build())
        } catch (e: SecurityException) { }
    }

    // ── Backups ──────────────────────────────────────────────────────────
    private fun backups(ctx: Context, out: MutableList<Finding>) {
        // 🔍 Opens the newest nightly backup and reads every part (Dec 13 2026, owner): a backup that can't be read is worse than none.
        if (Backup.dailyOn(ctx)) try { val (ok, lines) = Backup.checkLatest(ctx)
            if (!ok) out += Finding("📦", "The newest backup has a problem: " + lines.filter { it.startsWith("❌") || it.startsWith("⚠️") }.joinToString("; ") { it.drop(2).trim() },
                "Settings → Backup → Check the newest backup for details.") } catch (e: Exception) { }
        if (Backup.dailyOn(ctx)) {
            val at = Backup.dailyLastAt(ctx)
            if (at == 0L || System.currentTimeMillis() - at > 2 * 86_400_000L)
                out += Finding("🗄", "The nightly backup hasn't run " + (if (at == 0L) "yet" else "since ${day(java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString())}"),
                    "Settings → Backup. If it keeps missing, set BeyondStride's battery use to Unrestricted.")
        }
        val st = AppsBackup.states(ctx)
        st.filter { !it.supported }.takeIf { it.isNotEmpty() }?.let { l ->
            out += Finding("🗄", "Not in your backups yet: ${l.joinToString(", ") { it.app.name }}", "Update ${if (l.size == 1) "it" else "each one"} (App menu → App updates), then open it once.") }
        st.filter { it.supported && it.at == 0L && "open:${it.app.name}" !in ignored(ctx) }.takeIf { it.isNotEmpty() }?.let { l ->
            out += Finding("🗄", "Open once so ${if (l.size == 1) "it's" else "they're"} included in backups: ${l.joinToString(", ") { it.app.name }}", "Each app saves its backup copy when you leave it.",
                l.map { "open:${it.app.name}" }) }
        st.filter { it.restored.startsWith("failed") || it.restored.startsWith("not a") }.forEach {
            out += Finding("🗄", "${it.app.name} couldn't put a restored backup back", "Open ${it.app.name}; if it still fails, restore inside that app from its own backup file.") }
    }

    // ── Day reviews (Life tab) ───────────────────────────────────────────
    private fun reviews(ctx: Context, out: MutableList<Finding>) {
        if (!AiFood.hasKey(ctx)) return
        val f = CcEngine.lifeFile(ctx); if (!f.exists()) return
        val savedOn = java.time.Instant.ofEpochMilli(CcEngine.lifeAt(ctx).takeIf { it > 0 } ?: f.lastModified()).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        // Days with a review, from the Life data's "dayreviewAt_YYYY-MM-DD" stamps (scanned, not loaded, so big files are fine).
        val have = HashSet<String>(); val re = Regex("dayreviewAt_(\\d{4}-\\d{2}-\\d{2})")
        f.bufferedReader().use { r ->
            val buf = CharArray(1 shl 20); var tail = ""
            while (true) { val n = r.read(buf); if (n <= 0) break; val s = tail + String(buf, 0, n); re.findAll(s).forEach { have += it.groupValues[1] }; tail = s.takeLast(40) }
        }
        if (have.isEmpty()) return
        val first = have.sorted().first()
        // Yesterday back a week — only days the saved Life data can know about.
        val missing = (1..7).map { LocalDate.now().minusDays(it.toLong()) }.filter { it.toString() >= first && it.isBefore(savedOn) && it.toString() !in have }
        if (missing.isNotEmpty()) out += Finding("🌙", "No day review for ${missing.sorted().joinToString(", ") { day(it.toString()) }}",
            "Life → 📝 Review → pick the day → AI Review. The phone needs internet at 11:50 PM for it to run on its own.")
    }

    // ── Nutrition ────────────────────────────────────────────────────────
    private fun nutrition(ctx: Context, out: MutableList<Finding>) {
        val days = Nutrition.parse(NutriDay.allJson(ctx).toString())
        val from = LocalDate.now().minusDays(14).toString(); val today = LocalDate.now().toString()
        val odd = mutableListOf<String>()
        days.filter { it.date >= from && it.date <= today }.sortedBy { it.date }.forEach { d ->
            val cal = d.foods.sumOf { it.total(it.cal) }
            if (cal > 7000) odd += "${day(d.date)}: ${Math.round(cal)} calories in all"
            d.foods.forEach { i ->
                val c = i.total(i.cal); val carbs = i.carbs; val sugar = i.micros["sugar"]
                when {
                    c > 3000 -> odd += "${day(d.date)}: ${i.name.take(40)} — ${Math.round(c)} calories"
                    (i.cal ?: 0.0) < 0 || (i.prot ?: 0.0) < 0 || (i.carbs ?: 0.0) < 0 || (i.fat ?: 0.0) < 0 -> odd += "${day(d.date)}: ${i.name.take(40)} has a negative number"
                    carbs != null && sugar != null && sugar > carbs + 1 -> odd += "${day(d.date)}: ${i.name.take(40)} — more sugar (${Math.round(sugar)}g) than carbs (${Math.round(carbs)}g)"
                    i.servings > 20 -> odd += "${day(d.date)}: ${i.name.take(40)} — ${i.servings} servings"
                }
            }
        }
        if (odd.isNotEmpty()) out += Finding("🍽", "Nutrition numbers that look wrong: " + odd.take(4).joinToString("; ") + (if (odd.size > 4) " (+${odd.size - 4} more)" else ""),
            "Nutrition → open the day and fix the serving size or the food's numbers.")
    }

    // ── Runs / activities ────────────────────────────────────────────────
    private fun runs(ctx: Context, out: MutableList<Finding>) {
        val S = ActivityStore; val from = LocalDate.now().minusDays(60).toString()
        val odd = mutableListOf<String>()
        S.list(ctx).filter { S.str(it, "date").take(10) >= from && S.isRun(S.str(it, "type").ifEmpty { "run" }) }.forEach { a ->
            val mi = S.num(a, "distance"); val sec = S.durSec(S.str(a, "duration")); val hr = S.num(a, "heartRate"); val d = day(S.str(a, "date"))
            val pace = if (mi > 0.2 && sec > 0) sec / mi else 0.0
            when {
                mi > 60 -> odd += "$d: ${"%.1f".format(mi)} mi"
                pace in 1.0..209.0 -> odd += "$d: ${"%.1f".format(mi)} mi at ${(pace / 60).toInt()}:${"%02d".format((pace % 60).toInt())}/mi"
                hr > 215 -> odd += "$d: average heart rate ${hr.toInt()}"
                mi > 0.5 && sec in 1..59 -> odd += "$d: ${"%.1f".format(mi)} mi in $sec seconds"
            }
        }
        if (odd.isNotEmpty()) out += Finding("🏃", "Runs that look wrong: " + odd.take(4).joinToString("; ") + (if (odd.size > 4) " (+${odd.size - 4} more)" else ""),
            "Activities → open the run → edit the distance or time (or delete a duplicate).")
    }

    // ── M&C Money (from its backup snapshot) ─────────────────────────────
    private fun mcMoney(ctx: Context, out: MutableList<Finding>) {
        val raw = AppsBackup.open(ctx, "com.sizemore.mcmoney")?.use { readKey(it, "meridian_money_data_v5") } ?: return
        val data = JSONObject(raw)
        val accts = data.optJSONArray("accounts") ?: JSONArray(); val names = HashMap<String, String>()
        for (i in 0 until accts.length()) accts.optJSONObject(i)?.let { names[it.optString("id")] = it.optString("name").ifEmpty { "Account" } }
        val tx = data.optJSONArray("transactions") ?: return
        val today = LocalDate.now().toString(); val old = LocalDate.now().minusDays(10).toString(); val dupFrom = LocalDate.now().minusDays(90).toString()
        val future = HashMap<String, Pair<Int, Double>>(); val stale = HashMap<String, Pair<Int, Double>>(); val seen = HashMap<String, Int>()
        for (i in 0 until tx.length()) {
            val t = tx.optJSONObject(i) ?: continue
            val acct = t.optString("accountId"); val date = t.optString("date").take(10); val amt = t.optDouble("amount", 0.0)
            if (t.has("cleared") && !t.optBoolean("cleared", true)) {
                if (date > today) future[acct] = (future[acct]?.first ?: 0) + 1 to (future[acct]?.second ?: 0.0) + Math.abs(amt)
                else if (date < old) stale[acct] = (stale[acct]?.first ?: 0) + 1 to (stale[acct]?.second ?: 0.0) + Math.abs(amt)
            }
            if (date >= dupFrom && date <= today && amt != 0.0 && !t.optBoolean("isDraftSplit", false)) {
                val k = "$acct|$date|${"%.2f".format(amt)}|${t.optString("merchant").trim().lowercase()}"
                seen[k] = (seen[k] ?: 0) + 1
            }
        }
        future.forEach { (a, v) -> out += Finding("💳", "${names[a] ?: "An account"}: ${v.first} future-dated item${if (v.first == 1) "" else "s"} (${money.format(v.second)}) not ticked cleared — they count as pending now",
            "M&C Money → Accounts & Cards → ${names[a] ?: "the account"} → ⚠ Uncleared First. Tick them when they go through.",
            listOf("future:$a|${v.first}|${"%.2f".format(v.second)}")) }
        stale.forEach { (a, v) -> out += Finding("💳", "${names[a] ?: "An account"}: ${v.first} item${if (v.first == 1) "" else "s"} (${money.format(v.second)}) still pending after 10+ days",
            "Compare with your bank: tick the ones that cleared (or Clear All), delete any that never happened.") }
        val ig = ignored(ctx)
        val dups = seen.filter { it.value > 1 && "dup:${it.key}" !in ig }
        if (dups.isNotEmpty()) out += Finding("💳", "Possible duplicates in M&C Money: " + dups.keys.take(3).joinToString("; ") { k ->
            val p = k.split("|"); "${names[p[0]] ?: "account"} · ${day(p[1])} · ${money.format(Math.abs(p[2].toDouble()))} ${p.getOrElse(3) { "" }}".trim() } + (if (dups.size > 3) " (+${dups.size - 3} more)" else ""),
            "If it was entered twice, delete one in M&C Money (Undo is there if you pick the wrong one).", dups.keys.map { "dup:$it" })
    }

    /** Reads one localStorage value out of an app snapshot without loading the rest (photos etc.). */
    private fun readKey(ins: java.io.InputStream, key: String): String? {
        android.util.JsonReader(java.io.InputStreamReader(ins, Charsets.UTF_8)).use { r ->
            r.beginObject()
            while (r.hasNext()) {
                if (r.nextName() != "localStorage") { r.skipValue(); continue }
                r.beginObject()
                while (r.hasNext()) { if (r.nextName() == key) return r.nextString() else r.skipValue() }
                return null
            }
        }
        return null
    }
}
