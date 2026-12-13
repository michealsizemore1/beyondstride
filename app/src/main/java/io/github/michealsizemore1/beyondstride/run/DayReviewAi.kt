package io.github.michealsizemore1.beyondstride.run

import android.content.Context

/**
 * 🌙 The 11:50 PM job: writes Saturday night's Weekly Run Notes ([WeeklyRunWrap]) and marks "dayreview" for
 * Automatic updates. (Until Dec 13 2026 it also held a backup AI Day Review, switched off Dec 12 (audit item 8) and its
 * code removed Dec 13 (round 2, item 2): the full review is [LifeReviewUpgrade], next morning.)
 * The class keeps its name so jobs Android already booked still find their worker.
 */
object DayReviewAi {
    private fun p(ctx: Context) = ctx.getSharedPreferences("dayreviewai", 0)
    /** When the nightly job runs: 11:50 PM (catches almost the whole day). */
    const val REVIEW_AT = 23 * 60 + 50

    /** Books tonight's run (report time − 5 min). Safe to call often. */
    fun schedule(ctx: Context) {
        // The time changed (10:55 → 11:50 PM): drop the job booked for the old time.
        if (p(ctx).getInt("bookedFor", -1) != REVIEW_AT) { try { androidx.work.WorkManager.getInstance(ctx).cancelUniqueWork("dayReviewAi") } catch (e: Exception) { }
            p(ctx).edit().putInt("bookedFor", REVIEW_AT).apply() }
        // Zoned (audit N7): on a daylight-saving night the delay still lands at 11:50 PM local time.
        val now = java.time.ZonedDateTime.now(java.time.ZoneId.systemDefault()); val m = REVIEW_AT
        var at = now.toLocalDate().atTime(m / 60, m % 60).atZone(now.zone)
        if (!at.isAfter(now)) at = at.plusDays(1)
        try { androidx.work.WorkManager.getInstance(ctx).enqueueUniqueWork("dayReviewAi", androidx.work.ExistingWorkPolicy.KEEP,
            androidx.work.OneTimeWorkRequestBuilder<Work>().setInputData(androidx.work.workDataOf("date" to at.toLocalDate().toString())).setInitialDelay(java.time.Duration.between(now, at).toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS)
                .setConstraints(androidx.work.Constraints.Builder().setRequiredNetworkType(androidx.work.NetworkType.CONNECTED).build()).build()) } catch (e: Exception) { }
    }
    class Work(c: Context, w: androidx.work.WorkerParameters) : androidx.work.Worker(c, w) {
        override fun doWork(): Result {
            try { WeeklyRunWrap.maybeAuto(applicationContext, force = true) } catch (e: Exception) { }
            SysHealth.mark(applicationContext, "dayreview"); return Result.success() }
    }

}
