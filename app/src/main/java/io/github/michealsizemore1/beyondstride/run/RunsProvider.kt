package io.github.michealsizemore1.beyondstride.run

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import java.security.MessageDigest

/**
 * 🎥 Recent activities for Run Studio (Nov 29 2026), so a filmed shoot can fill in its miles and time from that day's run.
 * Only Run Studio may read it: the caller must be com.sizemore.runstudio AND be signed with the same key as the other
 * Sizemore apps (compared with any other Sizemore app on the phone). Shares only date, title, type, miles, time, pace,
 * elevation gain and the source — nothing else (no health data, no keys).
 */
class RunsProvider : ContentProvider() {
    override fun onCreate() = true

    private fun certs(pm: PackageManager, pkg: String): Set<String> = try {
        @Suppress("DEPRECATION")
        val sigs = if (Build.VERSION.SDK_INT >= 28) pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.let {
            if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory } ?: emptyArray()
            else pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES).signatures ?: emptyArray()
        sigs.map { s -> MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) } }.toSet()
    } catch (e: Exception) { emptySet() }

    private fun callerOk(ctx: Context): Boolean {
        val caller = callingPackage ?: return false
        if (caller != CALLER) return false
        val pm = ctx.getPackageManager()
        val mine = certs(pm, caller).ifEmpty { return false }
        // Same signing key as another Sizemore app that's installed (they all share one key).
        return REFS.any { ref -> certs(pm, ref).any { it in mine } }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? {
        val ctx = context ?: return null
        if (!callerOk(ctx)) return null
        val from = java.time.LocalDate.now().minusDays(90).toString()
        val m = MatrixCursor(arrayOf("date", "title", "type", "miles", "duration", "pace", "elevGain", "source"))
        ActivityStore.list(ctx).asSequence()
            .filter { ActivityStore.str(it, "date").take(10) >= from && ActivityStore.str(it, "type") != "Rest Day" }
            .sortedByDescending { ActivityStore.str(it, "date") }.take(60)
            .forEach { a -> m.addRow(arrayOf(ActivityStore.str(a, "date"), ActivityStore.str(a, "title"), ActivityStore.str(a, "type"),
                ActivityStore.num(a, "distance"), ActivityStore.str(a, "duration"), ActivityStore.str(a, "pace"), ActivityStore.num(a, "elevGain"), ActivityStore.str(a, "source"))) }
        return m
    }
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0

    companion object {
        const val CALLER = "com.sizemore.runstudio"
        private val REFS = listOf("com.sizemore.mcmoney", "com.sizemore.retirement", "com.sizemore.yahtzee", "com.sizemore.trivia", "com.sizemore.arcade",
            "com.sizemore.words", "com.sizemore.whodunit", "com.sizemore.pets", "com.sizemore.dates", "com.sizemore.upkeep", "com.sizemore.health", "com.sizemore.msiz")
    }
}
