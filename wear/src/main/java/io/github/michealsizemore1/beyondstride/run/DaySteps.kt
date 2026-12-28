package io.github.michealsizemore1.beyondstride.run

import android.content.Context
import android.content.pm.PackageManager
import androidx.health.services.client.HealthServices
import androidx.health.services.client.PassiveListenerService
import androidx.health.services.client.data.DataPointContainer
import androidx.health.services.client.data.DataType
import androidx.health.services.client.data.PassiveListenerConfig
import java.time.LocalDate

/**
 * 👣 Today's steps on the watch (Health Services' daily step count — the watch's own counter, which starts again at
 * midnight). Feeds the "BeyondStride · Steps" watch-face spot, which shows 0 after midnight until you move.
 */
object DaySteps {
    private fun p(ctx: Context) = ctx.getSharedPreferences("daysteps", 0)
    fun granted(ctx: Context) = ctx.checkSelfPermission(android.Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED

    /**
     * Starts listening (safe to call often). Dec 14 2026 (owner: face showed 0 steps at 10 PM, watch had 887): this used to
     * re-register the passive listener on every face refresh (every 5–10 min), which can throw away the batch Samsung holds
     * back, so nothing ever arrived. Now it registers once per boot / app version / 12 h, asks Health Services to hand over
     * what it's holding (`flush`) when the count is 15+ min old, and reads the watch's own step counter as a backup (`poll`).
     */
    fun start(ctx: Context) {
        if (!granted(ctx)) return
        val pr = p(ctx); val now = System.currentTimeMillis()
        val boot = now - android.os.SystemClock.elapsedRealtime()
        val ver = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).longVersionCode } catch (e: Exception) { 0L }
        val client = try { HealthServices.getClient(ctx).passiveMonitoringClient } catch (e: Exception) { null } ?: return
        if (Math.abs(pr.getLong("regBoot", 0) - boot) > 60_000 || pr.getLong("regVer", -1) != ver || now - pr.getLong("regAt", 0) > 12 * 3600_000L) {
            try {
                client.setPassiveListenerServiceAsync(StepsPassiveService::class.java,
                    PassiveListenerConfig.builder().setDataTypes(setOf(DataType.STEPS_DAILY)).build())
                pr.edit().putLong("regBoot", boot).putLong("regVer", ver).putLong("regAt", now).apply()
            } catch (e: Exception) { }
        } else if (now - pr.getLong("passiveAt", 0) > 15 * 60_000L && now - pr.getLong("flushAt", 0) > 10 * 60_000L) {
            pr.edit().putLong("flushAt", now).apply()
            try { client.flushAsync() } catch (e: Exception) { }
        }
        poll(ctx)
    }

    /**
     * Backup: the watch's own step counter (steps since the watch last restarted). Today's count = the counter now minus
     * its value at the last reading before midnight (plus anything counted today before a restart). The face shows
     * whichever is higher: this or Health Services' daily count.
     */
    fun poll(ctx: Context) {
        val pr = p(ctx); val now = System.currentTimeMillis()
        if (now - pr.getLong("pollAt", 0) < 4 * 60_000L) return
        pr.edit().putLong("pollAt", now).apply()
        val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as? android.hardware.SensorManager ?: return
        val sensor = sm.getDefaultSensor(android.hardware.Sensor.TYPE_STEP_COUNTER) ?: return
        val app = ctx.applicationContext
        val th = android.os.HandlerThread("steps").apply { start() }
        val h = android.os.Handler(th.looper)
        val l = object : android.hardware.SensorEventListener {
            var done = false
            override fun onSensorChanged(e: android.hardware.SensorEvent) {
                if (done) return; done = true
                try { sm.unregisterListener(this) } catch (x: Exception) { }
                try { counter(app, e.values[0].toLong()) } catch (x: Exception) { }
                th.quitSafely()
            }
            override fun onAccuracyChanged(s: android.hardware.Sensor?, a: Int) {}
        }
        try { sm.registerListener(l, sensor, android.hardware.SensorManager.SENSOR_DELAY_NORMAL, h) } catch (e: Exception) { th.quitSafely(); return }
        h.postDelayed({ if (!l.done) { l.done = true; try { sm.unregisterListener(l) } catch (x: Exception) { }; th.quitSafely() } }, 5000)
    }

    private fun counter(ctx: Context, c: Long) {
        val pr = p(ctx); val today = LocalDate.now().toString()
        val last = pr.getLong("scLast", -1); var base = pr.getLong("scBase", 0); var carry = pr.getLong("scCarry", 0)
        if (pr.getString("scDate", "") != today) {
            // Audit Dec 28 2026: the last reading is a fair midnight base only if it was taken in the 30 min before midnight;
            // an older one (e.g. 8 PM) would put that evening's steps on the new day, so then today starts from this reading.
            val midnight = LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            val fresh = pr.getLong("scLastAt", 0L) >= midnight - 30 * 60_000L
            base = if (last < 0 || !fresh) c else if (last <= c) last else 0; carry = 0
        }
        else if (c < last) { carry += last - base; base = 0 }   // the watch restarted: its counter began again at 0
        pr.edit().putString("scDate", today).putLong("scBase", base).putLong("scCarry", carry).putLong("scLast", c).putLong("scLastAt", System.currentTimeMillis()).apply()
        val n = carry + c - base
        if (n > today(ctx)) save(ctx, n)
    }

    /**
     * [day] is the day the count belongs to (from the reading's own end time). Just after midnight the watch can still
     * deliver yesterday's final total; that goes to the phone as yesterday's, and today's count isn't touched.
     */
    fun save(ctx: Context, steps: Long, day: LocalDate = LocalDate.now()) {
        val today = LocalDate.now().toString(); val pr = p(ctx)
        if (day.toString() != today) { sendToPhone(ctx, day.toString(), steps, force = true); return }
        if (pr.getString("date", "") == today && pr.getLong("steps", -1) >= steps) return   // keep the higher of the two counts
        pr.edit().putString("date", today).putLong("steps", steps).apply()
        sendToPhone(ctx, today, steps)
        listOf(StepsComplication::class.java, RaceComplication::class.java).forEach { c -> try { androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester.create(ctx,
            android.content.ComponentName(ctx, c)).requestUpdateAll() } catch (e: Exception) { } }
    }

    /**
     * Tells the phone too (its count from Samsung Health via Health Connect can lag hours behind): every 250 steps or
     * 15 minutes, whichever comes first. The phone uses whichever count is higher.
     */
    private fun sendToPhone(ctx: Context, date: String, steps: Long, force: Boolean = false) {
        val pr = p(ctx); val now = System.currentTimeMillis()
        val sameDay = pr.getString("sentDate", "") == date
        if (!force && sameDay && steps - pr.getLong("sentSteps", 0) < 250 && now - pr.getLong("sentAt", 0) < 15 * 60_000L) return
        if (!force) pr.edit().putString("sentDate", date).putLong("sentSteps", steps).putLong("sentAt", now).apply()
        val app = ctx.applicationContext
        Thread { try {
            val req = com.google.android.gms.wearable.PutDataMapRequest.create("/steps").apply {
                dataMap.putString("date", date); dataMap.putLong("steps", steps); dataMap.putLong("at", now) }.asPutDataRequest()
            com.google.android.gms.tasks.Tasks.await(com.google.android.gms.wearable.Wearable.getDataClient(app).putDataItem(req))
        } catch (e: Exception) { } }.start()
    }

    /** Today's steps: 0 once the day has changed and nothing new has come in yet. */
    fun today(ctx: Context): Long = p(ctx).let { if (it.getString("date", "") == LocalDate.now().toString()) it.getLong("steps", 0) else 0 }
}

class StepsPassiveService : PassiveListenerService() {
    override fun onNewDataPointsReceived(dataPoints: DataPointContainer) {
        CrashLog.install(this)
        val boot = java.time.Instant.ofEpochMilli(System.currentTimeMillis() - android.os.SystemClock.elapsedRealtime())
        applicationContext.getSharedPreferences("daysteps", 0).edit().putLong("passiveAt", System.currentTimeMillis()).apply()
        dataPoints.getData(DataType.STEPS_DAILY).forEach { dp ->
            // The day this count belongs to: from the reading's end time (a moment before it, so a count ending at midnight is yesterday's).
            val day = try { dp.getEndInstant(boot).minusMillis(1).atZone(java.time.ZoneId.systemDefault()).toLocalDate() } catch (e: Exception) { LocalDate.now() }
            DaySteps.save(applicationContext, dp.value, day)
        }
    }
}

class StepsComplication : FaceComplication() {
    override fun value(ctx: Context): FaceData.V {
        CrashLog.install(ctx); DaySteps.start(ctx)
        val s = maxOf(DaySteps.today(ctx), FaceData.phoneSteps(ctx))
        return FaceData.V(String.format(java.util.Locale.US, "%,d", s), "steps", s.toFloat(), 10000f, desc = "$s steps today")
    }
    override val sample = FaceData.V("6,240", "steps", 6240f, 10000f)
}
