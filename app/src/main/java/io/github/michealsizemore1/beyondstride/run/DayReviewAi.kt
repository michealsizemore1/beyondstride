package io.github.michealsizemore1.beyondstride.run

import android.content.Context

/**
 * 🌙 The old 11:50 PM job. It last only wrote Saturday night's Weekly Run Notes, which were removed Dec 25 2026 (owner:
 * "I have not been reading the Weekly Run Notes"). [schedule] now cancels the booked job once; the class keeps its name
 * so a job Android already booked still finds its worker (which does nothing).
 */
object DayReviewAi {
    private fun p(ctx: Context) = ctx.getSharedPreferences("dayreviewai", 0)

    /** Cancels the nightly job booked by earlier versions (once). Safe to call often. */
    fun schedule(ctx: Context) {
        if (p(ctx).getBoolean("retired", false)) return
        try { androidx.work.WorkManager.getInstance(ctx).cancelUniqueWork("dayReviewAi") } catch (e: Exception) { return }
        p(ctx).edit().putBoolean("retired", true).apply()
    }
    class Work(c: Context, w: androidx.work.WorkerParameters) : androidx.work.Worker(c, w) {
        override fun doWork(): Result = Result.success()
    }
}
