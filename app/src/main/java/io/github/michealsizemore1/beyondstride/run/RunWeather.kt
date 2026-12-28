package io.github.michealsizemore1.beyondstride.run

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Temperature, humidity and AQI for a run, at its place and time (Open-Meteo weather and air quality,
 * free, no key). Saved into the run as "weather": {tempF, humidity, aqi, lat, lon}.
 */
object RunWeather {
    private const val HOME_LAT = 43.6121    // Meridian, ID — used if the run has no location at all
    private const val HOME_LON = -116.3915

    fun has(run: JSONObject) = run.optJSONObject("weather")?.let { it.has("tempF") && it.has("windMph") } == true && (run.has("elevGain") || (run.optJSONArray("track")?.length() ?: 0) <= 10)

    /** Where the run was: the watch's start reading, else first GPS point, else the phone's last location, else home. */
    @SuppressLint("MissingPermission")
    private fun place(ctx: Context, run: JSONObject): DoubleArray {
        run.optJSONArray("startLoc")?.takeIf { it.length() == 2 }?.let { return doubleArrayOf(it.optDouble(0), it.optDouble(1)) }
        run.optJSONArray("track")?.optJSONArray(0)?.let { p -> return doubleArrayOf(p.optDouble(0), p.optDouble(1)) }
        if (ctx.checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            try {
                val lm = ctx.getSystemService(LocationManager::class.java)
                lm.getProviders(true).mapNotNull { try { lm.getLastKnownLocation(it) } catch (e: Exception) { null } }
                    .maxByOrNull { it.time }?.let { return doubleArrayOf(it.latitude, it.longitude) }
            } catch (e: Exception) { }
        }
        return doubleArrayOf(HOME_LAT, HOME_LON)
    }

    private fun get(url: String): JSONObject {
        val c = (URL(url).openConnection() as HttpURLConnection).apply { connectTimeout = 15_000; readTimeout = 20_000 }
        if (c.responseCode != 200) throw RuntimeException("HTTP ${c.responseCode}")
        return JSONObject(c.inputStream.bufferedReader().readText())
    }

    /** Value of an hourly series at the hour nearest [atMs]. */
    private fun at(o: JSONObject, key: String, atMs: Long): Double? {
        val h = o.optJSONObject("hourly") ?: return null
        val times = h.optJSONArray("time") ?: return null
        val vals = h.optJSONArray(key) ?: return null
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).apply { timeZone = TimeZone.getTimeZone("GMT") }
        var best = -1; var bestD = Long.MAX_VALUE
        for (i in 0 until times.length()) {
            if (vals.isNull(i)) continue
            val t = try { fmt.parse(times.getString(i))!!.time } catch (e: Exception) { continue }
            val d = Math.abs(t - atMs)
            if (d < bestD) { bestD = d; best = i }
        }
        return if (best >= 0 && bestD < 3 * 3600_000L) vals.optDouble(best) else null
    }

    /** Compass name for a wind direction (where it blows FROM). */
    fun compass(deg: Int) = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")[((deg % 360 + 360) % 360 + 22) / 45 % 8]

    /**
     * Estimated air power: the share of your running power spent pushing through air, from your speed,
     * the wind at the run (and which way you were heading, if there's a GPS route), air density and a
     * typical runner's frontal drag area. Stryd measures this with its wind sensor; this is an estimate
     * of the same thing. Usually 1–5%; higher into a strong headwind.
     */
    fun airEstimate(run: JSONObject, w: JSONObject): Double? {
        val samples = run.optJSONArray("samples") ?: return null
        val windMs = w.optDouble("windMph").takeIf { !it.isNaN() }?.let { it * 0.44704 * 0.7 } ?: return null   // 10 m wind → about body height
        val fromDeg = w.optDouble("windDir", Double.NaN)
        val tempK = (w.optDouble("tempF", 55.0) - 32) * 5 / 9 + 273.15
        val rho = (w.optDouble("pressure", 1013.0) * 100) / (287.05 * tempK)
        val cdA = 0.24
        // Heading over time from the GPS route (moving seconds → bearing).
        val tr = run.optJSONArray("track")
        val headings = ArrayList<Pair<Int, Double>>()
        if (tr != null && tr.length() > 10 && !fromDeg.isNaN()) {
            for (i in 1 until tr.length()) {
                val a = tr.optJSONArray(i - 1) ?: continue; val b = tr.optJSONArray(i) ?: continue
                val lat1 = Math.toRadians(a.optDouble(0)); val lat2 = Math.toRadians(b.optDouble(0))
                val dLon = Math.toRadians(b.optDouble(1) - a.optDouble(1))
                if (Math.abs(lat2 - lat1) + Math.abs(dLon) < 1e-7) continue
                val brg = Math.toDegrees(Math.atan2(Math.sin(dLon) * Math.cos(lat2), Math.cos(lat1) * Math.sin(lat2) - Math.sin(lat1) * Math.cos(lat2) * Math.cos(dLon)))
                headings += b.optInt(2) to brg
            }
        }
        var air = 0.0; var total = 0.0; var hi = 0
        for (i in 0 until samples.length()) {
            val s = samples.optJSONArray(i) ?: continue
            val v = s.optInt(3) / 100.0; val pw = s.optInt(5)
            if (v < 1.0 || pw <= 0) continue
            val head: Double = if (headings.isNotEmpty()) {
                val t = s.optInt(0)
                while (hi + 1 < headings.size && headings[hi + 1].first <= t) hi++
                windMs * Math.cos(Math.toRadians(fromDeg - headings[hi].second))   // + into the wind
            } else 0.0
            val rel = v + head
            // No route: average over all directions → v·(v² + w²/2).
            val pAir = if (headings.isNotEmpty()) 0.5 * rho * cdA * rel * Math.abs(rel) * v else 0.5 * rho * cdA * v * (v * v + windMs * windMs / 2)
            air += maxOf(0.0, pAir); total += pw
        }
        if (total <= 0) return null
        return Math.round(air / total * 1000) / 10.0
    }

    // ── 🌬️ Wind along the route (Dec 13 2026, owner's request: make Coach AI's run analysis more accurate) ──────────
    // For a GPS run: the wind each minute (hour-by-hour forecast/archive, blended between hours) against the way you were
    // running → headwind (+) / tailwind (−) for each mile, and how much of the run was into the wind, with it, or across it.
    // Saved as weather.windRun; Coach AI reads it (CoachAi.watchMetrics). Wind is the 10 m forecast value.

    /** Wind (mph, from-degrees) at any time, blended between the hourly values of an Open-Meteo answer. */
    private fun hourlyWind(o: JSONObject): ((Long) -> Pair<Double, Double>?)? {
        val h = o.optJSONObject("hourly") ?: return null
        val times = h.optJSONArray("time") ?: return null; val sp = h.optJSONArray("wind_speed_10m") ?: return null
        val dir = h.optJSONArray("wind_direction_10m") ?: return null
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).apply { timeZone = TimeZone.getTimeZone("GMT") }
        val pts = ArrayList<DoubleArray>()   // [ms, u, v] (u/v = east/north of the wind's FROM direction × speed)
        for (i in 0 until times.length()) {
            if (sp.isNull(i) || dir.isNull(i)) continue
            val t = try { fmt.parse(times.getString(i))!!.time.toDouble() } catch (e: Exception) { continue }
            val r = Math.toRadians(dir.getDouble(i)); pts += doubleArrayOf(t, sp.getDouble(i) * Math.sin(r), sp.getDouble(i) * Math.cos(r))
        }
        if (pts.isEmpty()) return null
        return { msL ->
            val ms = msL.toDouble(); val k = pts.indexOfFirst { it[0] > ms }
            val (u, v) = when {
                k <= 0 -> pts[if (k == 0) 0 else pts.size - 1].let { it[1] to it[2] }
                else -> { val a = pts[k - 1]; val b = pts[k]; val f = (ms - a[0]) / (b[0] - a[0]); (a[1] + (b[1] - a[1]) * f) to (a[2] + (b[2] - a[2]) * f) }
            }
            Math.hypot(u, v) to ((Math.toDegrees(Math.atan2(u, v)) + 360) % 360)
        }
    }

    /** Headwind/tailwind per mile and the share of the run into / with / across the wind. Null without a GPS route. */
    fun windRun(run: JSONObject, windAt: (Long) -> Pair<Double, Double>?, hourly: Boolean): JSONObject? {
        val samples = run.optJSONArray("samples") ?: return null
        val tr = run.optJSONArray("track") ?: return null
        if (tr.length() <= 10) return null
        val start = run.optLong("start")
        val headings = ArrayList<Pair<Int, Double>>()
        for (i in 1 until tr.length()) {
            val a = tr.optJSONArray(i - 1) ?: continue; val b = tr.optJSONArray(i) ?: continue
            val lat1 = Math.toRadians(a.optDouble(0)); val lat2 = Math.toRadians(b.optDouble(0))
            val dLon = Math.toRadians(b.optDouble(1) - a.optDouble(1))
            if (Math.abs(lat2 - lat1) + Math.abs(dLon) < 1e-7) continue
            headings += b.optInt(2) to Math.toDegrees(Math.atan2(Math.sin(dLon) * Math.cos(lat2), Math.cos(lat1) * Math.sin(lat2) - Math.sin(lat1) * Math.cos(lat2) * Math.cos(dLon)))
        }
        if (headings.size < 10) return null
        val perMile = java.util.TreeMap<Int, DoubleArray>()   // mile → [Σ head·s, Σ s, Σ wind·s]
        val cache = HashMap<Long, Pair<Double, Double>?>()
        var hd = 0.0; var tl = 0.0; var cr = 0.0; var calm = 0.0; var all = 0.0; var lo = Double.MAX_VALUE; var hiW = 0.0
        var hi = 0; var lastT = -1
        for (i in 0 until samples.length()) {
            val sm = samples.optJSONArray(i) ?: continue
            val t = sm.optInt(0); val v = sm.optInt(3) / 100.0
            val dt = if (lastT < 0) 1.0 else (t - lastT).coerceIn(1, 10).toDouble(); lastT = t
            if (v < 1.0) continue
            while (hi + 1 < headings.size && headings[hi + 1].first <= t) hi++
            val minute = (start + sm.optLong(6, t.toLong()) * 1000L) / 60_000L
            val (spd, from) = cache.getOrPut(minute) { windAt(minute * 60_000L) } ?: continue
            val head = spd * Math.cos(Math.toRadians(from - headings[hi].second))
            lo = minOf(lo, spd); hiW = maxOf(hiW, spd); all += dt
            when { spd < 3 -> calm += dt; head >= spd * 0.5 -> hd += dt; head <= -spd * 0.5 -> tl += dt; else -> cr += dt }
            val mi = (sm.optInt(1) / 10.0 / 1609.344).toInt()
            perMile.getOrPut(mi) { DoubleArray(3) }.let { it[0] += head * dt; it[1] += dt; it[2] += spd * dt }
        }
        if (all < 120) return null
        fun pct(x: Double) = Math.round(x / all * 100).toInt()
        val miles = org.json.JSONArray()
        perMile.values.forEach { a -> if (a[1] > 0) miles.put(Math.round(a[0] / a[1] * 10) / 10.0) }
        return JSONObject().put("v", 1).put("src", if (hourly) "hourly" else "mid").put("head", miles)
            .put("pctHead", pct(hd)).put("pctTail", pct(tl)).put("pctCross", pct(cr)).put("pctCalm", pct(calm))
            .put("min", Math.round(lo * 10) / 10.0).put("max", Math.round(hiW * 10) / 10.0)
    }

    /** One line for Coach AI, e.g. "wind along the route: into it 38%, with it 35%, across 27%; per mile (+ head / − tail mph) +6.2, −4.1, …". */
    fun windLine(w: JSONObject): String? {
        val r = w.optJSONObject("windRun") ?: return null
        val m = r.optJSONArray("head")
        val per = if (m != null && m.length() > 0) "; headwind per mile (+ = into it, − = behind you, mph) " + (0 until m.length()).joinToString(", ") { i ->
            val x = m.optDouble(i); "${i + 1}: ${if (x > 0) "+" else ""}${x}" } else ""
        return "wind along the GPS route (${if (r.optString("src") == "hourly") "hour by hour" else "mid-run value"}, ${r.optDouble("min")}–${r.optDouble("max")} mph, from the ${compass(w.optInt("windDir"))}): " +
            "into it ${r.optInt("pctHead")}% of the time, with it ${r.optInt("pctTail")}%, across ${r.optInt("pctCross")}%" + (if (r.optInt("pctCalm") > 0) ", calm ${r.optInt("pctCalm")}%" else "") + per
    }

    private fun needsWind(run: JSONObject, w: JSONObject) = !w.has("windRun") && (run.optJSONArray("track")?.length() ?: 0) > 10
    /** True if a run with weather is still missing wind along the route (GPS runs) or rain/snow (any run). */
    fun needsExtras(run: JSONObject) = run.optJSONObject("weather")?.let { needsWind(run, it) || !it.has("sky") } == true

    /** Adds windRun (GPS runs) and sky (rain/snow during and before the run) to a run that has weather but not these yet (older runs). Call off the main thread. */
    fun addWind(ctx: Context, start: Long): Boolean {
        val run = PhoneRuns.read(ctx, start) ?: return false
        val w = run.optJSONObject("weather") ?: return false
        val wantWind = needsWind(run, w); val wantSky = !w.has("sky")
        if (!wantWind && !wantSky) return false
        val mid = start + run.optLong("elapsedSeconds", run.optLong("movingSeconds")) * 500
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("GMT") }
        val lat = w.optDouble("lat", Double.NaN).takeIf { !it.isNaN() } ?: place(ctx, run)[0]
        val lon = w.optDouble("lon", Double.NaN).takeIf { !it.isNaN() } ?: place(ctx, run)[1]
        val ll = String.format(Locale.US, "latitude=%.4f&longitude=%.4f", lat, lon)
        val base = if ((System.currentTimeMillis() - mid) / 86_400_000L > 80) "https://archive-api.open-meteo.com/v1/archive" else "https://api.open-meteo.com/v1/forecast"
        val o = try { get("$base?$ll&hourly=wind_speed_10m,wind_direction_10m,$SKY&wind_speed_unit=mph&timezone=GMT&start_date=${day.format(Date(mid - 86_400_000L))}&end_date=${day.format(Date(mid + 86_400_000L))}") } catch (e: Exception) { null }
        if (o == null && wantSky) throw RuntimeException("rain/snow lookup failed")   // try again later
        val fn = o?.let { hourlyWind(it) }
        // Saved onto a fresh read of the run under its lock (audit Dec 20 2026: saving the copy read before the lookup
        // undid a trim or 📏 Fix distance made while it waited). Only windRun and sky are added.
        PhoneRuns.update(ctx, start) { cur ->
            val cw = cur.optJSONObject("weather") ?: return@update false
            var changed = false
            if (wantWind && needsWind(cur, cw)) {
                val wr = (if (fn != null) windRun(cur, fn, true) else null)
                    ?: cw.optDouble("windMph", Double.NaN).takeIf { !it.isNaN() && cw.has("windDir") }?.let { sp -> windRun(cur, { sp to cw.optDouble("windDir") }, false) }
                    ?: JSONObject().put("v", 1).put("none", true)   // no route usable: don't try again
                cw.put("windRun", wr); changed = true
            }
            if (wantSky && !cw.has("sky")) { cw.put("sky", o?.let { skyRun(it, start, runEnd(cur, start)) } ?: JSONObject().put("v", 1).put("none", true)); changed = true }
            changed
        }
        return true
    }

    // 🌨️ Rain / snow (owner's request, Dec 13 2026). Open-Meteo hourly values are the total for the hour ENDING at the time shown.
    private const val SKY = "precipitation,rain,snowfall,weather_code,snow_depth"
    private fun runEnd(run: JSONObject, start: Long) = start + maxOf(run.optLong("elapsedSeconds"), run.optLong("movingSeconds"), 60L) * 1000L

    /** What fell during the run and in the 12 hours before, the worst conditions and snow on the ground. Metric from the API, saved in inches. */
    fun skyRun(o: JSONObject, start: Long, end: Long): JSONObject? {
        val h = o.optJSONObject("hourly") ?: return null
        val times = h.optJSONArray("time") ?: return null
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).apply { timeZone = TimeZone.getTimeZone("GMT") }
        fun v(k: String, i: Int) = h.optJSONArray(k)?.takeIf { !it.isNull(i) }?.optDouble(i)?.takeIf { !it.isNaN() }
        var snow = 0.0; var pr = 0.0; var prB = 0.0; var snowB = 0.0; var hours = 0
        var worst = -1; var depth: Double? = null; var depthD = Long.MAX_VALUE
        for (i in 0 until times.length()) {
            val t = try { fmt.parse(times.getString(i))!!.time } catch (e: Exception) { continue }
            val hs = t - 3600_000L   // this value covers (t-1h, t]
            if (t > start && hs < end) {   // overlaps the run
                hours++
                pr += v("precipitation", i) ?: 0.0; snow += v("snowfall", i) ?: 0.0
                v("weather_code", i)?.toInt()?.let { if (rank(it) > rank(worst)) worst = it }
            } else if (t <= start && t > start - 12 * 3600_000L) { prB += v("precipitation", i) ?: 0.0; snowB += v("snowfall", i) ?: 0.0 }
            v("snow_depth", i)?.let { val d = Math.abs(t - start); if (d < depthD) { depthD = d; depth = it } }
        }
        if (hours == 0) return null
        fun inch(mm: Double) = Math.round(mm / 25.4 * 100) / 100.0
        return JSONObject().put("v", 1).put("code", worst).put("label", label(worst))
            // precipitation (mm) = rain + showers + snow's water; Open-Meteo makes snowfall (cm) at 0.7 cm per mm of water.
            .put("rainIn", inch((pr - snow / 0.7).coerceAtLeast(0.0))).put("snowIn", inch(snow * 10))
            .put("rainBeforeIn", inch((prB - snowB / 0.7).coerceAtLeast(0.0))).put("snowBeforeIn", inch(snowB * 10))
            .apply { depth?.let { put("snowDepthIn", Math.round(it * 39.37 * 10) / 10.0) } }   // metres
    }

    /** How bad a WMO weather code is for running (higher = worse). */
    private fun rank(c: Int) = when (c) { in 95..99 -> 9; 75, 86 -> 8; 65, 67, 82 -> 7; 73, 85 -> 6; 63, 81, 66, 57 -> 5; 71, 77 -> 4; 61, 80, 56 -> 3; in 51..55 -> 2; 45, 48 -> 1; in 0..3 -> 0; else -> -1 }
    fun label(c: Int) = when (c) { 0 -> "clear"; 1 -> "mostly clear"; 2 -> "partly cloudy"; 3 -> "overcast"; 45, 48 -> "fog" + (if (c == 48) " with rime ice" else "")
        51 -> "light drizzle"; 53 -> "drizzle"; 55 -> "heavy drizzle"; 56, 57 -> "freezing drizzle"; 61 -> "light rain"; 63 -> "rain"; 65 -> "heavy rain"; 66, 67 -> "freezing rain"
        71 -> "light snow"; 73 -> "snow"; 75 -> "heavy snow"; 77 -> "snow grains"; 80 -> "light rain showers"; 81 -> "rain showers"; 82 -> "heavy rain showers"
        85 -> "light snow showers"; 86 -> "heavy snow showers"; 95 -> "thunderstorm"; 96, 99 -> "thunderstorm with hail"; else -> "unknown" }

    /** 🌨️🌬️ Short lines for the run's Weather card (Dec 13 2026, owner): what fell, and which miles were into / with the wind. */
    fun cardLines(w: JSONObject): List<String> {
        val out = ArrayList<String>()
        w.optJSONObject("sky")?.takeIf { !it.has("none") }?.let { s ->
            val c = s.optInt("code"); val icon = when (c) { in 71..77, 85, 86 -> "🌨️"; in 51..67, in 80..82 -> "🌧️"; in 95..99 -> "⛈️"; 45, 48 -> "🌫️"; 0, 1 -> "☀️"; else -> "☁️" }
            val parts = ArrayList<String>()
            val fell = listOfNotNull(s.optDouble("snowIn").takeIf { it >= 0.05 }?.let { "$it in snow" }, s.optDouble("rainIn").takeIf { it >= 0.01 }?.let { "$it in rain" })
            // Audit Dec 28 2026: no hourly weather code known (code < 0) → leave the sky label out instead of "Unknown".
            if (c >= 0) parts += s.optString("label").replaceFirstChar { it.uppercase() } + (if (fell.isNotEmpty()) " during the run (" + fell.joinToString(", ") + ")" else "")
            else if (fell.isNotEmpty()) parts += "During the run: " + fell.joinToString(", ")
            if (s.optDouble("rainBeforeIn") >= 0.02 || s.optDouble("snowBeforeIn") >= 0.1) parts += "wet/slick from earlier"
            s.optDouble("snowDepthIn", 0.0).takeIf { it >= 0.5 }?.let { parts += "${it} in on the ground" }
            if (parts.isNotEmpty()) out += "$icon " + parts.joinToString(" · ")
        }
        w.optJSONObject("windRun")?.takeIf { !it.has("none") }?.let { r ->
            out += "🌬️ Into the wind ${r.optInt("pctHead")}% · with it ${r.optInt("pctTail")}% · across ${r.optInt("pctCross")}%" + (if (r.optInt("pctCalm") > 0) " · calm ${r.optInt("pctCalm")}%" else "")
            val m = r.optJSONArray("head")
            if (m != null) {
                fun miles(f: (Double) -> Boolean) = (0 until m.length()).filter { f(m.optDouble(it)) }.joinToString(", ") { i -> val x = m.optDouble(i); "${i + 1} (${if (x > 0) "+" else ""}${Math.round(x)})" }
                miles { it >= 3 }.takeIf { it.isNotEmpty() }?.let { out += "   Headwind miles: $it mph" }
                miles { it <= -3 }.takeIf { it.isNotEmpty() }?.let { out += "   Tailwind miles: $it mph" }
            }
        }
        return out
    }

    /** One line for Coach AI about rain/snow during the run, what fell before it (wet/snowy ground) and snow on the ground. */
    fun skyLine(w: JSONObject): String? {
        val s = w.optJSONObject("sky")?.takeIf { !it.has("none") } ?: return null
        val parts = ArrayList<String>()
        val falling = listOfNotNull(s.optDouble("rainIn").takeIf { it >= 0.01 }?.let { "$it in rain" }, s.optDouble("snowIn").takeIf { it >= 0.05 }?.let { "$it in snow" })
        if (s.optInt("code", -1) >= 0) parts += "conditions during the run: ${s.optString("label")}" + (if (falling.isNotEmpty()) " (" + falling.joinToString(", ") + " fell during the run)" else if (s.optInt("code") >= 51) " (very light)" else ", nothing falling")
        else if (falling.isNotEmpty()) parts += falling.joinToString(", ") + " fell during the run"
        val before = listOfNotNull(s.optDouble("rainBeforeIn").takeIf { it >= 0.02 }?.let { "$it in rain" }, s.optDouble("snowBeforeIn").takeIf { it >= 0.1 }?.let { "$it in snow" })
        if (before.isNotEmpty()) parts += "in the 12 hours before: " + before.joinToString(", ") + " (ground likely wet/slick)"
        s.optDouble("snowDepthIn", 0.0).takeIf { it >= 0.5 }?.let { parts += "about $it in of snow on the ground" }
        if (parts.isEmpty()) return null
        return parts.joinToString("; ") + " [weather-model estimate for the run's place and time, not a measurement]"
    }

    /** Fills in wind along the route for older runs, a few at a time (hourly job; newest first; stops after 25 a day). */
    fun backfillWind(ctx: Context) {
        val pr = ctx.getSharedPreferences("runweather", 0); val today = java.time.LocalDate.now().toString()
        if (pr.getString("extrasDone", "") == "all") return
        var n = if (pr.getString("windDay", "") == today) pr.getInt("windN", 0) else 0
        var left = false
        // Runs already checked are remembered, so each run file is read in full once, not every hour (audit Dec 20 2026).
        val done = HashSet(pr.getStringSet("extrasChecked", emptySet()) ?: emptySet())
        for (f in PhoneRuns.list(ctx).sortedByDescending { it.name }) {
            if (f.name in done) continue
            val run = PhoneRuns.read(f) ?: continue
            if (run.optJSONObject("weather") == null || !needsExtras(run)) { done += f.name; continue }
            if (n >= 25) { left = true; break }
            try { addWind(ctx, run.optLong("start")) } catch (e: Exception) { left = true; break }
            done += f.name; n++
        }
        pr.edit().putStringSet("extrasChecked", done).putString("windDay", today).putInt("windN", n).putString("extrasDone", if (left) "" else "all").apply()
    }

    /** Looks up and saves the weather into the run file. Call off the main thread. True if it worked. */
    fun fill(ctx: Context, start: Long): Boolean {
        val run = PhoneRuns.read(ctx, start) ?: return false
        if (has(run)) return true
        val hadWeather = run.optJSONObject("weather")?.let { it.has("tempF") && it.has("windMph") } == true
        val hadElev = run.has("elevGain")
        val (lat, lon) = place(ctx, run).let { it[0] to it[1] }
        val mid = start + run.optLong("elapsedSeconds", run.optLong("movingSeconds")) * 500   // middle of the run
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("GMT") }
        val d0 = day.format(Date(mid - 86_400_000L)); val d1 = day.format(Date(mid + 86_400_000L))
        val ll = String.format(Locale.US, "latitude=%.4f&longitude=%.4f", lat, lon)
        val w = JSONObject()
        if (!hadWeather) try {
            val ageDays = (System.currentTimeMillis() - mid) / 86_400_000L
            val base = if (ageDays > 80) "https://archive-api.open-meteo.com/v1/archive" else "https://api.open-meteo.com/v1/forecast"
            val o = get("$base?$ll&hourly=temperature_2m,relative_humidity_2m,wind_speed_10m,wind_direction_10m,wind_gusts_10m,surface_pressure&temperature_unit=fahrenheit&wind_speed_unit=mph&timezone=GMT&start_date=$d0&end_date=$d1")
            at(o, "temperature_2m", mid)?.let { w.put("tempF", Math.round(it)) }
            at(o, "relative_humidity_2m", mid)?.let { w.put("humidity", Math.round(it)) }
            at(o, "wind_speed_10m", mid)?.let { w.put("windMph", Math.round(it * 10) / 10.0) }
            at(o, "wind_direction_10m", mid)?.let { w.put("windDir", Math.round(it)) }
            at(o, "wind_gusts_10m", mid)?.let { w.put("gustMph", Math.round(it)) }
            at(o, "surface_pressure", mid)?.let { w.put("pressure", Math.round(it)) }
            airEstimate(run, w)?.let { w.put("airPct", it) }
            (hourlyWind(o)?.let { windRun(run, it, true) } ?: w.optDouble("windMph", Double.NaN).takeIf { !it.isNaN() && w.has("windDir") }
                ?.let { sp -> windRun(run, { sp to w.optDouble("windDir") }, false) })?.let { w.put("windRun", it) }
        } catch (e: Exception) { android.util.Log.w("RunWeather", "weather failed", e) }
        if (!hadWeather) try {
            val o = get("https://air-quality-api.open-meteo.com/v1/air-quality?$ll&hourly=us_aqi&timezone=GMT&start_date=$d0&end_date=$d1")
            at(o, "us_aqi", mid)?.let { w.put("aqi", Math.round(it)) }
        } catch (e: Exception) { android.util.Log.w("RunWeather", "aqi failed", e) }
        // No barometer reading on the watch: work out the climb from the GPS route's elevations.
        if (!run.has("elevGain")) try {
            val tr = run.optJSONArray("track")
            if (tr != null && tr.length() > 10) {
                val n = minOf(100, tr.length()); val step = (tr.length() - 1).toDouble() / (n - 1)
                val idx = (0 until n).map { (it * step).toInt() }
                val la = idx.joinToString(",") { String.format(Locale.US, "%.5f", tr.getJSONArray(it).optDouble(0)) }
                val lo = idx.joinToString(",") { String.format(Locale.US, "%.5f", tr.getJSONArray(it).optDouble(1)) }
                val e = get("https://api.open-meteo.com/v1/elevation?latitude=$la&longitude=$lo").getJSONArray("elevation")
                var up = 0.0; var down = 0.0
                for (i in 1 until e.length()) { val d = e.getDouble(i) - e.getDouble(i - 1); if (d > 1) up += d else if (d < -1) down -= d }
                run.put("elevGain", Math.round(up * 10) / 10.0).put("elevLoss", Math.round(down * 10) / 10.0).put("elevFrom", "map")
            }
        } catch (e: Exception) { }
        // Saved onto a fresh read under the run's lock, adding only what was looked up (audit Dec 20 2026).
        val gotElev = !hadElev && run.has("elevGain")
        val newW = if (!hadWeather && (w.has("tempF") || w.has("aqi"))) w.put("lat", lat).put("lon", lon) else null
        if (gotElev || newW != null) PhoneRuns.update(ctx, start) { cur ->
            if (gotElev && !cur.has("elevGain")) listOf("elevGain", "elevLoss", "elevFrom").forEach { k -> if (run.has(k)) cur.put(k, run.get(k)) }
            if (newW != null) { cur.optJSONObject("weather")?.let { old -> old.keys().forEach { k -> if (!newW.has(k)) newW.put(k, old.get(k)) } }; cur.put("weather", newW) }
            true
        }
        if (hadWeather) return true
        if (newW == null) return false
        try { addWind(ctx, start) } catch (e: Exception) { }   // 🌨️ rain/snow (separate request)
        return true
    }
}
