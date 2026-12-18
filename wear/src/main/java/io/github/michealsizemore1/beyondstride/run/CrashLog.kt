package io.github.michealsizemore1.beyondstride.run

import android.content.Context

/**
 * 🩺 Watch crash recorder (Dec 18 2026, owner: "about a minute into the run the BeyondStride app would close out" on two
 * runs in a row). Android gives no reason on the watch, so when anything in the watch app crashes this writes the reason
 * (what failed, where, whether a run was going and how far in) before the app closes, then hands it to the phone at the
 * next start ("/watchcrash"), where Settings → System health shows it. Only the error text and run timing; nothing personal.
 */
object CrashLog {
    @Volatile private var installed = false
    private fun p(ctx: Context) = ctx.getSharedPreferences("crashlog", 0)

    fun install(ctx: Context) {
        if (installed) return; installed = true
        val app = ctx.applicationContext
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val sw = java.io.StringWriter(); e.printStackTrace(java.io.PrintWriter(sw))
                val trace = sw.toString().lines().filter { it.isNotBlank() }.take(30).joinToString("\n").take(3500)
                p(app).edit().putLong("at", System.currentTimeMillis()).putString("thread", t.name)
                    .putBoolean("run", Run.isActive).putInt("sec", Run.movingSeconds)
                    .putString("what", (e.javaClass.simpleName + ": " + (e.message ?: "")).take(300)).putString("trace", trace)
                    .putBoolean("sent", false).commit()   // commit: the process is about to end
            } catch (x: Throwable) { }
            prev?.uncaughtException(t, e)
        }
    }

    /** Sends a recorded crash to the phone once (call when the app starts again). */
    fun sendPending(ctx: Context) {
        val pr = p(ctx); if (pr.getLong("at", 0L) == 0L || pr.getBoolean("sent", true)) return
        val app = ctx.applicationContext
        Thread { try {
            val req = com.google.android.gms.wearable.PutDataMapRequest.create("/watchcrash").apply {
                dataMap.putLong("at", pr.getLong("at", 0L)); dataMap.putString("thread", pr.getString("thread", "") ?: "")
                dataMap.putBoolean("run", pr.getBoolean("run", false)); dataMap.putInt("sec", pr.getInt("sec", 0))
                dataMap.putString("what", pr.getString("what", "") ?: ""); dataMap.putString("trace", pr.getString("trace", "") ?: "")
            }.asPutDataRequest().setUrgent()
            com.google.android.gms.tasks.Tasks.await(com.google.android.gms.wearable.Wearable.getDataClient(app).putDataItem(req))
            pr.edit().putBoolean("sent", true).apply()
        } catch (e: Exception) { } }.start()
    }
}
