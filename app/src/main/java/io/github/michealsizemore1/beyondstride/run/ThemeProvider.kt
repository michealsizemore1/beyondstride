package io.github.michealsizemore1.beyondstride.run

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import io.github.michealsizemore1.beyondstride.Theme
import org.json.JSONArray
import org.json.JSONObject

/**
 * 🎨 BeyondStride's current look (Dec 6 2026) for the Sizemore apps that match it (Track & Field, NCAA Track & Field,
 * Cross Country): background, card, accent, card edge, bar and line colours, light/dark, the seasonal theme and its
 * falling effect. Only colours — nothing personal. Readable by any app signed with the shared Sizemore key.
 */
class ThemeProvider : ContentProvider() {
    override fun onCreate() = true

    private fun callerOk(): Boolean {
        val caller = callingPackage ?: return false
        if (!caller.startsWith("com.sizemore.")) return false
        // Audit N13 (Dec 7 2026): signed with the fixed Sizemore certificate (was: same key as another installed Sizemore app).
        return SizemoreSig.signed(context ?: return false, caller)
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
}
