package io.github.michealsizemore1.beyondstride.run

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.location.LocationManager
import android.view.Gravity
import android.widget.LinearLayout
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/** Weather widget for the Today screen (Open-Meteo, free, no key; refreshed every 20 minutes). */
object TodayWeather {
    private fun p(ctx: Context) = ctx.getSharedPreferences("todayweather", 0)

    @SuppressLint("MissingPermission")
    private fun where(ctx: Context): DoubleArray {
        if (ctx.checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) try {
            val lm = ctx.getSystemService(LocationManager::class.java)
            lm.getProviders(true).mapNotNull { try { lm.getLastKnownLocation(it) } catch (e: Exception) { null } }.maxByOrNull { it.time }
                ?.let { return doubleArrayOf(it.latitude, it.longitude) }
        } catch (e: Exception) { }
        return doubleArrayOf(43.6121, -116.3915)   // Meridian, ID
    }

    @Suppress("DEPRECATION")
    private fun place(ctx: Context, la: Double, lo: Double): String = try {
        android.location.Geocoder(ctx, Locale.US).getFromLocation(la, lo, 1)?.firstOrNull()?.let { it.locality ?: it.subAdminArea } ?: "Meridian"
    } catch (e: Exception) { p(ctx).getString("place", "Meridian") ?: "Meridian" }

    fun stale(ctx: Context) = System.currentTimeMillis() - p(ctx).getLong("at", 0L) > 20 * 60_000L

    /** Fetches the forecast (call off the main thread). Returns true when new data arrived. */
    /**
     * The best 2-hour window to run, 6 AM–8 PM, from now on (tomorrow's once today has under 2 hours left): feels-like
     * closest to ~50°F, least chance of rain and least wind, daylight preferred. Same scoring the Morning Report used.
     */
    fun bestWindow(o: JSONObject): String? {
        val h = o.optJSONObject("hourly") ?: return null
        val times = h.optJSONArray("time") ?: return null; val t = h.optJSONArray("temperature_2m") ?: return null
        val fl = h.optJSONArray("apparent_temperature") ?: t
        val wind = h.optJSONArray("wind_speed_10m"); val rain = h.optJSONArray("precipitation_probability"); val day = h.optJSONArray("is_day")
        val now = java.time.LocalDateTime.now()
        fun at(i: Int) = try { java.time.LocalDateTime.parse(times.optString(i)) } catch (e: Exception) { null }
        fun score(j: Int) = Math.abs(fl.optDouble(j) - 50) + (rain?.optInt(j) ?: 0) * 0.4 + (wind?.optDouble(j) ?: 0.0) * 0.8 + (if (day?.optInt(j, 1) == 0) 15 else 0)
        fun pick(date: java.time.LocalDate, fromHour: Int): Int? {
            var best: Int? = null; var bs = Double.MAX_VALUE
            for (i in 0 until times.length() - 1) {
                val a = at(i) ?: continue
                if (a.toLocalDate() != date || a.hour < Math.max(6, fromHour) || a.hour > 18) continue
                val sc = score(i) + score(i + 1)
                if (sc < bs) { bs = sc; best = i }
            }
            return best
        }
        var tomorrow = false
        val i = pick(now.toLocalDate(), now.hour) ?: run { tomorrow = true; pick(now.toLocalDate().plusDays(1), 0) } ?: return null
        val a = at(i) ?: return null
        val f = java.time.format.DateTimeFormatter.ofPattern("h a", Locale.US)
        val span = if (!tomorrow && a.hour <= now.hour) "now–" + a.plusHours(2).format(f) else a.format(f).replace(" AM", "").replace(" PM", "").let { st ->
            if (a.hour < 12 == (a.hour + 2) < 12) st + "–" + a.plusHours(2).format(f) else a.format(f) + "–" + a.plusHours(2).format(f) }
        val bits = listOfNotNull("${r(t.optDouble(i))}°" + (if (Math.abs(fl.optDouble(i) - t.optDouble(i)) >= 3) ", feels ${r(fl.optDouble(i))}°" else ""),
            wind?.optDouble(i)?.takeIf { it >= 5 }?.let { "wind ${r(it)} mph" }, rain?.optInt(i)?.takeIf { it >= 20 }?.let { "rain $it%" })
        return "🏃 Best time to run" + (if (tomorrow) " tomorrow" else "") + ": $span · " + bits.joinToString(" · ")
    }

    fun fetch(ctx: Context, force: Boolean = false): Boolean {
        if (!force && !stale(ctx)) return false
        return try {
            val (la, lo) = where(ctx).let { it[0] to it[1] }
            val c = (URL("https://api.open-meteo.com/v1/forecast?latitude=$la&longitude=$lo" +
                "&current=temperature_2m,apparent_temperature,relative_humidity_2m,dew_point_2m,wind_speed_10m,wind_gusts_10m,weather_code,is_day" +
                "&hourly=temperature_2m,precipitation_probability,weather_code,is_day,wind_gusts_10m,apparent_temperature,wind_speed_10m,relative_humidity_2m" +
                "&daily=temperature_2m_max,temperature_2m_min,precipitation_probability_max,sunrise,sunset,uv_index_max" +
                "&temperature_unit=fahrenheit&wind_speed_unit=mph&timezone=auto&forecast_days=2").openConnection() as HttpURLConnection)
                .apply { connectTimeout = 12_000; readTimeout = 15_000 }
            if (c.responseCode != 200) return false
            val body = c.inputStream.bufferedReader().readText()
            p(ctx).edit().putString("wx", body).putLong("at", System.currentTimeMillis()).putString("place", place(ctx, la, lo)).apply()
            true
        } catch (e: Exception) { false }
    }

    fun icon(code: Int, day: Boolean = true) = when (code) {
        0 -> if (day) "☀️" else "🌙"; 1 -> if (day) "🌤️" else "🌙"; 2 -> "⛅"; 3 -> "☁️"
        45, 48 -> "🌫️"; in 51..57 -> "🌦️"; in 61..67, in 80..82 -> "🌧️"
        in 71..77, 85, 86 -> "🌨️"; in 95..99 -> "⛈️"; else -> "🌡️"
    }
    private fun word(code: Int) = when (code) {
        0 -> "Clear"; 1 -> "Mostly clear"; 2 -> "Partly cloudy"; 3 -> "Cloudy"; 45, 48 -> "Fog"
        in 51..57 -> "Drizzle"; in 61..67 -> "Rain"; in 71..77 -> "Snow"; in 80..82 -> "Showers"; 85, 86 -> "Snow showers"
        in 95..99 -> "Thunderstorms"; else -> ""
    }
    private fun r(d: Double) = Math.round(d).toString()
    private fun clock(iso: String) = try { java.time.LocalDateTime.parse(iso).format(java.time.format.DateTimeFormatter.ofPattern("h:mm a", Locale.US)) } catch (e: Exception) { "" }

    /**
     * The rain chance for the rest of today (this hour to midnight), not the whole day — plus when it gets there:
     * (97, "after 11 PM"), (40, "now"), (0, null).
     */
    fun restOfDayRain(o: JSONObject?): Pair<Int, String?> {
        val h = o?.optJSONObject("hourly"); val times = h?.optJSONArray("time"); val hp = h?.optJSONArray("precipitation_probability")
        if (times == null || hp == null) return (o?.optJSONObject("daily")?.optJSONArray("precipitation_probability_max")?.optInt(0) ?: 0) to null
        val now = java.time.LocalDateTime.now(); val nowKey = now.toString().take(13); val today = now.toLocalDate().toString()
        val idx = (0 until times.length()).filter { val k = times.optString(it); k.take(13) >= nowKey && k.startsWith(today) }
        if (idx.isEmpty()) return 0 to null
        val peak = idx.maxOf { hp.optInt(it) }
        if (peak < 20) return peak to null
        // When it first gets close to the peak (within 10 points, or 60%+).
        val first = idx.first { hp.optInt(it) >= minOf(peak - 10, 60) }
        val at = try { java.time.LocalDateTime.parse(times.optString(first)) } catch (e: Exception) { return peak to null }
        val whenTxt = if (first == idx.first()) "now" else "after " + at.format(java.time.format.DateTimeFormatter.ofPattern("h a", Locale.US))
        return peak to whenTxt
    }

    /** A small copy for the watch: now, today's high / low / rain and the next 6 hours. */
    fun watchJson(ctx: Context): JSONObject? {
        val o = try { JSONObject(p(ctx).getString("wx", "") ?: "") } catch (e: Exception) { return null }
        val cur = o.optJSONObject("current") ?: return null; val d = o.optJSONObject("daily")
        val code = cur.optInt("weather_code"); val t = cur.optDouble("temperature_2m"); val fl = cur.optDouble("apparent_temperature")
        val out = JSONObject().put("at", p(ctx).getLong("at", 0L)).put("place", p(ctx).getString("place", "Meridian")).put("icon", icon(code, cur.optInt("is_day", 1) == 1))
            .put("cond", word(code)).put("temp", r(t)).put("feels", r(fl)).put("dew", r(cur.optDouble("dew_point_2m"))).put("wind", r(cur.optDouble("wind_speed_10m")))
            .put("hi", d?.optJSONArray("temperature_2m_max")?.optDouble(0)?.let(::r) ?: "").put("lo", d?.optJSONArray("temperature_2m_min")?.optDouble(0)?.let(::r) ?: "")
            .apply { val (rn, wh) = restOfDayRain(o); put("rain", rn); put("rainWhen", wh ?: "") }
        val h = o.optJSONObject("hourly"); val times = h?.optJSONArray("time")
        // 🌄 Dec 11 2026, for the watch face's sky: how today looks overall (7 AM–7 PM): 0 clear, 1 partly cloudy, 2 overcast,
        // 3 fog, 4 rain, 5 snow, 6 thunderstorms.
        try { if (h != null && times != null) {
            fun cat(c: Int) = when (c) { 0 -> 0; 1, 2 -> 1; 3 -> 2; 45, 48 -> 3; in 71..77, 85, 86 -> 5; in 95..99 -> 6; in 51..67, in 80..82 -> 4; else -> 1 }
            val today = java.time.LocalDate.now().toString()
            val cats = (0 until times.length()).filter { times.optString(it).startsWith(today) && (times.optString(it).substring(11, 13).toIntOrNull() ?: 0) in 7..19 }
                .map { cat(h.optJSONArray("weather_code")?.optInt(it) ?: 0) }
            if (cats.isNotEmpty()) out.put("dayCat", when {
                cats.count { it == 6 } >= 1 -> 6; cats.count { it == 5 } >= 2 -> 5; cats.count { it == 4 } >= 2 -> 4; cats.count { it == 3 } >= 3 -> 3
                else -> Math.round(cats.filter { it <= 2 }.average().takeIf { !it.isNaN() } ?: 1.0).toInt() })
            out.put("nowCat", cat(code))
            // ⚠️ Dec 11 2026 (owner: room on the temperature tile): the one thing to know about the rest of today, ≤ 7 letters:
            // storms › snow (time) › rain 40%+ (time) › gusts 25+ mph › high/low.
            val now = java.time.LocalDateTime.now().toString().take(13)
            val rest = (0 until times.length()).filter { val k = times.optString(it); k.startsWith(today) && k.take(13) >= now }
            fun hr(i: Int) = try { java.time.LocalDateTime.parse(times.optString(i)).let { t -> val hh = t.hour % 12; (if (hh == 0) 12 else hh).toString() + if (t.hour < 12) "a" else "p" } } catch (e: Exception) { "" }
            val codes = h.optJSONArray("weather_code"); val pp = h.optJSONArray("precipitation_probability"); val gu = h.optJSONArray("wind_gusts_10m")
            fun first(f: (Int) -> Boolean) = rest.firstOrNull(f)
            val storm = first { (codes?.optInt(it) ?: 0) in 95..99 }
            val snowI = first { (codes?.optInt(it) ?: 0).let { c -> c in 71..77 || c == 85 || c == 86 } && (pp?.optInt(it) ?: 0) >= 30 }
            val rainI = first { (pp?.optInt(it) ?: 0) >= 40 }
            val gustMax = rest.maxOfOrNull { gu?.optDouble(it) ?: 0.0 } ?: 0.0
            val gustNow = cur.optDouble("wind_gusts_10m", 0.0)
            fun at(i: Int) = if (rest.isNotEmpty() && i == rest.first()) "" else " " + hr(i)
            out.put("alert", when {
                storm != null -> "storms"
                snowI != null -> "snow" + at(snowI)
                rainI != null -> "rain" + at(rainI)
                maxOf(gustMax, gustNow) >= 25 -> "gust " + Math.round(maxOf(gustMax, gustNow))
                else -> listOf(out.optString("hi"), out.optString("lo")).filter { it.isNotEmpty() }.joinToString("/")
            })
            out.put("alertOn", storm != null || snowI != null || rainI != null || maxOf(gustMax, gustNow) >= 25)
        } } catch (e: Exception) { }
        if (h != null && times != null) {
            val nowKey = java.time.LocalDateTime.now().toString().take(13)
            val start = (0 until times.length()).indexOfFirst { times.optString(it).take(13) >= nowKey }.coerceAtLeast(0)
            out.put("next", org.json.JSONArray().apply { for (i in start + 1 until Math.min(times.length(), start + 7)) put(JSONObject()
                .put("h", try { java.time.LocalDateTime.parse(times.optString(i)).format(java.time.format.DateTimeFormatter.ofPattern("ha", Locale.US)).lowercase().dropLast(1) } catch (e: Exception) { "" })
                .put("icon", icon(h.optJSONArray("weather_code")?.optInt(i) ?: 0, (h.optJSONArray("is_day")?.optInt(i) ?: 1) == 1))
                .put("t", r(h.optJSONArray("temperature_2m")?.optDouble(i) ?: 0.0)).put("p", h.optJSONArray("precipitation_probability")?.optInt(i) ?: 0)) })
        }
        return out
    }

    /** "Tomorrow 7–10 AM: 34–41°, ☀️ Clear, 10% rain" from the cached forecast. */
    fun tomorrowMorning(ctx: Context): String? = try {
        val o = JSONObject(p(ctx).getString("wx", "") ?: ""); val h = o.getJSONObject("hourly")
        val t = h.getJSONArray("time"); val tomorrow = java.time.LocalDate.now().plusDays(1).toString()
        val idx = (0 until t.length()).filter { t.optString(it).startsWith(tomorrow) && t.optString(it).substring(11, 13).toInt() in 7..10 }
        if (idx.isEmpty()) null else {
            val temps = idx.map { h.getJSONArray("temperature_2m").optDouble(it) }
            val rain = idx.maxOf { h.optJSONArray("precipitation_probability")?.optInt(it) ?: 0 }
            val code = h.getJSONArray("weather_code").optInt(idx[idx.size / 2])
            "Tomorrow 7–10 AM: ${r(temps.min())}–${r(temps.max())}°, ${icon(code)} ${word(code)}" + if (rain >= 20) ", $rain% rain" else ""
        }
    } catch (e: Exception) { null }

    /** Fills [card] with the cached weather. */
    fun fill(ctx: Context, card: LinearLayout) {
        card.removeAllViews()
        val dp = { v: Int -> RunUi.dp(ctx, v) }
        val o = try { JSONObject(p(ctx).getString("wx", "") ?: "") } catch (e: Exception) { null }
        val cur = o?.optJSONObject("current")
        if (cur == null) {
            card.addView(RunUi.text(ctx, "🌡️ Weather — loading… (tap to refresh)", RunUi.MUTED, 14f, true)); return
        }
        val code = cur.optInt("weather_code"); val day = cur.optInt("is_day", 1) == 1
        val t = cur.optDouble("temperature_2m"); val fl = cur.optDouble("apparent_temperature")
        val dew = cur.optDouble("dew_point_2m"); val rh = cur.optDouble("relative_humidity_2m")
        val wind = cur.optDouble("wind_speed_10m"); val gust = cur.optDouble("wind_gusts_10m")
        val d = o.optJSONObject("daily")
        val hi = d?.optJSONArray("temperature_2m_max")?.optDouble(0); val lo = d?.optJSONArray("temperature_2m_min")?.optDouble(0)
        val (rain, rainWhen) = restOfDayRain(o)
        val place = p(ctx).getString("place", "Meridian")

        // Big line: icon · temp · place.
        card.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(RunUi.text(ctx, icon(code, day), Color.WHITE, 34f).apply { setPadding(0, 0, dp(10), 0) })
            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(RunUi.text(ctx, "${r(t)}°  $place", Color.WHITE, 22f, true))
                addView(RunUi.text(ctx, listOfNotNull(word(code).ifBlank { null },
                    if (Math.abs(fl - t) >= 3) "feels ${r(fl)}°" else null,
                    if (hi != null && lo != null) "H ${r(hi)}° · L ${r(lo)}°" else null).joinToString(" · "), RunUi.MUTED, 13f))
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END
                addView(RunUi.text(ctx, "☔ $rain%", if (rain >= 40) 0xFF7FB8FF.toInt() else RunUi.MUTED, 14f, true).apply { gravity = Gravity.END })
                addView(RunUi.text(ctx, rainWhen ?: "rest of today", RunUi.MUTED, 10f).apply { gravity = Gravity.END }) })
        })
        // Details.
        card.addView(RunUi.text(ctx, "Wind ${r(wind)} mph" + (if (gust - wind >= 8) " (gusts ${r(gust)})" else "") +
            " · Dew pt ${r(dew)}° · Humidity ${r(rh)}%", RunUi.MUTED, 12f).apply { setPadding(0, dp(6), 0, 0) })
        val sun = d?.optJSONArray("sunrise")?.optString(0)?.let(::clock).orEmpty(); val set = d?.optJSONArray("sunset")?.optString(0)?.let(::clock).orEmpty()
        val uv = d?.optJSONArray("uv_index_max")?.optDouble(0) ?: 0.0
        if (sun.isNotBlank()) card.addView(RunUi.text(ctx, "🌅 $sun  ·  🌇 $set" + (if (uv >= 3) "  ·  UV ${r(uv)}" else ""), RunUi.MUTED, 12f))

        // Next hours.
        val h = o.optJSONObject("hourly")
        val times = h?.optJSONArray("time"); val ht = h?.optJSONArray("temperature_2m"); val hc = h?.optJSONArray("weather_code")
        val hp = h?.optJSONArray("precipitation_probability"); val hd = h?.optJSONArray("is_day")
        if (times != null && ht != null) {
            val nowKey = java.time.LocalDateTime.now().withMinute(0).withSecond(0).withNano(0).toString().take(13)
            var start = (0 until times.length()).indexOfFirst { times.optString(it).take(13) >= nowKey }
            if (start < 0) start = 0
            card.addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0)
                for (i in start + 1 until Math.min(times.length(), start + 7)) {
                    val lbl = try { java.time.LocalDateTime.parse(times.optString(i)).format(java.time.format.DateTimeFormatter.ofPattern("ha", Locale.US)).lowercase().dropLast(1) } catch (e: Exception) { "" }
                    addView(LinearLayout(ctx).apply {
                        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                        addView(RunUi.text(ctx, lbl, RunUi.MUTED, 11f))
                        addView(RunUi.text(ctx, icon(hc?.optInt(i) ?: 0, (hd?.optInt(i) ?: 1) == 1), Color.WHITE, 17f))
                        addView(RunUi.text(ctx, "${r(ht.optDouble(i))}°", Color.WHITE, 13f, true))
                        val pp = hp?.optInt(i) ?: 0
                        addView(RunUi.text(ctx, if (pp >= 20) "$pp%" else " ", 0xFF7FB8FF.toInt(), 10f))
                    }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                }
            })
        }
        // 🏃 Best time to run (owner, Dec 15 2026: it used to be in the Morning Report).
        bestWindow(o)?.let { card.addView(RunUi.text(ctx, it, Color.WHITE, 13f, true).apply { setPadding(0, dp(10), 0, 0) }) }
        // Running note.
        val heat = io.github.michealsizemore1.beyondstride.Heat
        val note = when {
            t >= 60 -> try { heat.pct(t, rh).takeIf { it >= 1 }?.let { "🏃 Heat now: ~${String.format(Locale.US, "%.1f", it)}% slower at the same effort" } } catch (e: Exception) { null }
            fl <= 25 -> "🏃 Cold — layer up, cover hands and ears"
            rain >= 60 && rainWhen == "now" -> "🏃 Rain likely now — plan for wet roads"
            rain >= 60 -> "🏃 Rain likely ${rainWhen ?: "later today"} — run before then or plan for wet roads"
            else -> null
        }
        note?.let { card.addView(RunUi.text(ctx, it, RunUi.ACCENT, 12f, true).apply { setPadding(0, dp(8), 0, 0) }) }
        val mins = (System.currentTimeMillis() - p(ctx).getLong("at", 0L)) / 60_000
        card.addView(RunUi.text(ctx, "Updated ${if (mins < 1) "just now" else "$mins min ago"} · tap to refresh", 0xFF6F7A76.toInt(), 10f).apply { setPadding(0, dp(6), 0, 0) })
    }
}
