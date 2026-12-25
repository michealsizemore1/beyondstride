package io.github.michealsizemore1.beyondstride.run

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import io.github.michealsizemore1.beyondstride.R
import org.json.JSONArray
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * 🔔 Command Center calendar reminders as phone notifications — even with the app closed.
 * Your events come from the Life tab itself: it hands the phone a copy whenever the calendar changes
 * (since Nov 21 2026 the Life tab no longer syncs with the Command Center website). Checked hourly (with the
 * other reminders) and whenever the Life tab opens; each reminder is scheduled once for its exact time.
 *
 * Audit N3 (Dec 7 2026): reminders are AlarmManager alarms that fire in Doze (exact when Android allows it, otherwise
 * setAndAllowWhileIdle), so "1 hour before" isn't pushed back by tens of minutes. WorkManager is only the fallback if
 * the alarm can't be set. Alarms vanish on reboot, so every refresh re-sets them (same PendingIntent = replaced, not
 * doubled), and [Receiver] refreshes after a reboot or app update.
 */
object CalendarReminders {
    private fun p(ctx: Context) = ctx.getSharedPreferences("ccreminders", 0)
    fun on(ctx: Context) = p(ctx).getBoolean("on", true)
    /** Save the Life tab's calendar events. Returns true if they changed. */
    fun saveEvents(ctx: Context, json: String): Boolean {
        if (p(ctx).getString("events", null) == json) return false
        p(ctx).edit().putString("events", json).apply(); return true
    }
    fun setOn(ctx: Context, v: Boolean) { p(ctx).edit().putBoolean("on", v).apply(); Thread { refresh(ctx) }.start() }

    /** Fetch the events and (re)schedule the next 14 days' reminders. Call off the main thread. */
    fun refresh(ctx: Context) {
        val wm = try { WorkManager.getInstance(ctx) } catch (e: Exception) { return }
        val old = p(ctx).getStringSet("names", emptySet()) ?: emptySet()
        val keep = HashSet<String>()
        if (on(ctx)) {
            val str = p(ctx).getString("events", null) ?: return     // not handed over yet: leave what's scheduled alone
            val list = try { JSONArray(str) } catch (e: Exception) { JSONArray() }
            val now = LocalDateTime.now(); val until = now.plusDays(14)
            for (i in 0 until list.length()) {
                val e = list.optJSONObject(i) ?: continue
                val time = e.optString("time"); if (time.isEmpty() || e.optBoolean("noReminder")) continue
                val rem = e.optInt("reminderMinutes", 60); if (rem < 0) continue
                val at = try { LocalDate.parse(e.optString("date")).atTime(LocalTime.parse(time)).minusMinutes(rem.toLong()) } catch (x: Exception) { continue }
                if (!at.isAfter(now) || at.isAfter(until)) continue
                val name = "ccrem_" + e.optString("id") + "_" + e.optString("date") + "_" + time + "_" + rem
                keep.add(name)
                val whenText = try { LocalTime.parse(time).format(DateTimeFormatter.ofPattern("h:mm a", Locale.US)) } catch (x: Exception) { time }
                val day = LocalDate.parse(e.optString("date"))
                val dayText = when (day) { LocalDate.now() -> "today"; LocalDate.now().plusDays(1) -> "tomorrow"; else -> day.format(DateTimeFormatter.ofPattern("EEE MMM d", Locale.US)) }
                val title = e.optString("title", "Event")
                val text = "$dayText at $whenText" + (e.optString("note").takeIf { it.isNotBlank() }?.let { " · $it" } ?: "")
                val atMs = try { at.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() } catch (x: Exception) { continue }
                // Alarm first; a WorkManager copy booked by an older version is dropped so it can't fire twice.
                if (alarm(ctx, name, atMs, title, text)) { if (name in old) wm.cancelUniqueWork(name); continue }
                if (name in old) continue
                val data = Data.Builder().putString("title", title).putString("text", text).putInt("id", name.hashCode()).build()
                wm.enqueueUniqueWork(name, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<Fire>()
                    .setInitialDelay(Duration.between(now, at).toMillis(), TimeUnit.MILLISECONDS).setInputData(data).build())
            }
        }
        (old - keep).forEach { wm.cancelUniqueWork(it); cancelAlarm(ctx, it) }      // deleted / moved / changed events
        p(ctx).edit().putStringSet("names", keep).apply()
    }

    private const val ACTION = "io.github.michealsizemore1.beyondstride.CC_REMINDER"
    private fun alarmIntent(ctx: Context, name: String, title: String? = null, text: String? = null): PendingIntent {
        val i = Intent(ctx, Receiver::class.java).setAction(ACTION).setData(Uri.parse("ccrem://reminder/" + Uri.encode(name)))
        if (title != null) i.putExtra("title", title).putExtra("text", text).putExtra("id", name.hashCode())
        return PendingIntent.getBroadcast(ctx, name.hashCode(), i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
    /** Sets (or re-sets) the alarm for one reminder. False if AlarmManager couldn't take it (then WorkManager is used). */
    private fun alarm(ctx: Context, name: String, atMs: Long, title: String, text: String): Boolean = try {
        val am = ctx.getSystemService(AlarmManager::class.java)
        if (am == null) false else {
            val pi = alarmIntent(ctx, name, title, text)
            val exact = android.os.Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
            if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi) else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi)
            true
        }
    } catch (e: Exception) { false }
    private fun cancelAlarm(ctx: Context, name: String) {
        try { val pi = alarmIntent(ctx, name); ctx.getSystemService(AlarmManager::class.java)?.cancel(pi); pi.cancel() } catch (e: Exception) { }
    }

    /** Posts the reminder (same channel, ids and tap-to-open-Life for the alarm and the WorkManager fallback). */
    private fun post(ctx: Context, id: Int, title: String?, text: String?) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel("ccevents", "Calendar reminders", NotificationManager.IMPORTANCE_HIGH))
        val pi = PendingIntent.getActivity(ctx, id, Intent(ctx, LifeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        try {
            nm.notify(id, android.app.Notification.Builder(ctx, "ccevents").setSmallIcon(R.drawable.ic_stat_run)
                .setContentTitle("🔔 " + title).setContentText(text)
                .setContentIntent(pi).setAutoCancel(true).setLocalOnly(true).build()) // Life stays off the watch
        } catch (e: SecurityException) { }
    }

    /** The alarm going off, and re-setting the alarms after a reboot / app update (alarms don't survive a reboot). */
    class Receiver : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                ACTION -> post(ctx, intent.getIntExtra("id", 0), intent.getStringExtra("title"), intent.getStringExtra("text"))
                Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                    val app = ctx.applicationContext; val done = goAsync()
                    Thread { try { refresh(app) } catch (e: Exception) { } finally { done.finish() } }.start()
                }
            }
        }
    }

    class Fire(c: Context, w: WorkerParameters) : Worker(c, w) {
        override fun doWork(): Result {
            post(applicationContext, inputData.getInt("id", 0), inputData.getString("title"), inputData.getString("text"))
            return Result.success()
        }
    }
}
