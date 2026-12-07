package io.github.michealsizemore1.beyondstride.run

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import io.github.michealsizemore1.beyondstride.Theme
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * 🎨 BeyondStride's current look (Dec 6 2026) for the Sizemore apps that match it (Track & Field, NCAA Track & Field,
 * Cross Country): background, card, accent, card edge, bar and line colours, light/dark, the seasonal theme and its
 * falling effect. Only colours — nothing personal. Readable by any app signed with the shared Sizemore key.
 */
class ThemeProvider : ContentProvider() {
    override fun onCreate() = true

    private fun certs(pm: PackageManager, pkg: String): Set<String> = try {
        @Suppress("DEPRECATION")
        val sigs = if (Build.VERSION.SDK_INT >= 28) pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.let {
            if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory } ?: emptyArray()
            else pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES).signatures ?: emptyArray()
        sigs.map { s -> MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) } }.toSet()
    } catch (e: Exception) { emptySet() }

    private fun callerOk(): Boolean {
        val caller = callingPackage ?: return false
        if (!caller.startsWith("com.sizemore.")) return false
        val pm = context?.packageManager ?: return false
        val mine = certs(pm, caller).ifEmpty { return false }
        return REFS.any { ref -> ref != caller && certs(pm, ref).any { it in mine } }
    }

    private fun css(c: Int) = "rgba(${(c shr 16) and 255},${(c shr 8) and 255},${c and 255},${"%.3f".format(java.util.Locale.US, ((c ushr 24) and 255) / 255.0)})"

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? {
        val ctx = context ?: return null
        if (!callerOk()) return null
        Theme.load(ctx, "runsettings")
        val s = Theme.season
        val j = JSONObject().put("light", Theme.light).put("season", s?.id ?: "").put("bg", css(Theme.bg)).put("card", css(Theme.card)).put("accent", css(Theme.accent))
            .put("edge", s?.let { css(it.edge) } ?: "").put("bar", css(s?.bar ?: 0xFF0E1412.toInt())).put("line", css(s?.line ?: 0x22FFFFFF))
            .put("effects", Theme.effects && s != null)
        if (s != null) j.put("fx", JSONObject().put("dots", JSONArray(s.fx.dots.map { css(it) })).put("emoji", JSONArray(s.fx.emoji)).put("count", s.fx.count).put("speed", s.fx.speed.toDouble()).put("up", s.fx.up))
        return MatrixCursor(arrayOf("json")).apply { addRow(arrayOf(j.toString())) }
    }
    override fun getType(uri: Uri) = "application/json"
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0

    companion object {
        // Installed Sizemore apps to compare the caller's signing key with (they all share one key).
        private val REFS = listOf("com.sizemore.mcmoney", "com.sizemore.retirement", "com.sizemore.yahtzee", "com.sizemore.trivia", "com.sizemore.trackfield",
            "com.sizemore.ncaatf", "com.sizemore.xc", "com.sizemore.runstudio", "com.sizemore.strength", "com.sizemore.chronicle", "com.sizemore.health")
    }
}
