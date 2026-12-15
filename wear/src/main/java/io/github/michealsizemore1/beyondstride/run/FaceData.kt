package io.github.michealsizemore1.beyondstride.run

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.NoDataComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceService
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import io.github.michealsizemore1.beyondstride.NutritionStore
import org.json.JSONObject
import java.util.Locale

/**
 * BeyondStride's watch-face data ("complications"): Body Battery, weather, calories left, protein, fluids, readiness,
 * today's workout and weekly miles. Any watch face can show them — including the BeyondStride face.
 * They read what the phone sends the watch, and refresh when new data arrives (and every 10 minutes).
 */
object FaceData {
    private fun pt(s: String) = PlainComplicationText.Builder(s).build()
    private fun tap(ctx: Context) = PendingIntent.getActivity(ctx, 0, Intent(ctx, RunActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
    fun acts(ctx: Context): JSONObject? = NutritionStore.acts(ctx)
    fun today(ctx: Context) = NutritionStore.days(ctx).lastOrNull { it.date == java.time.LocalDate.now().toString() }
    private fun todayKey() = java.time.LocalDate.now().toString()

    // The face can't color emoji, so a status dot rides in the ring's minimum (a tiny, invisible offset) and the face draws it.
    const val GREEN = -0.01f; const val ORANGE = -0.02f; const val RED = -0.03f

    /** One value: short text, optional title, and a range for the ring. */
    data class V(val text: String, val title: String = "", val value: Float? = null, val max: Float = 100f, val long: String? = null, val desc: String = "", val min: Float = 0f)

    fun build(ctx: Context, type: ComplicationType, v: V?): ComplicationData {
        if (v == null) return NoDataComplicationData()
        val desc = pt(v.desc.ifEmpty { v.title + " " + v.text })
        return when (type) {
            ComplicationType.RANGED_VALUE -> RangedValueComplicationData.Builder((v.value ?: 0f).coerceIn(v.min, v.max), v.min, v.max, desc)
                .setText(pt(v.text)).apply { if (v.title.isNotEmpty()) setTitle(pt(v.title)) }.setTapAction(tap(ctx)).build()
            ComplicationType.LONG_TEXT -> LongTextComplicationData.Builder(pt(v.long ?: listOf(v.title, v.text).filter { it.isNotEmpty() }.joinToString(" ")), desc)
                .apply { if (v.title.isNotEmpty() && v.long != null) setTitle(pt(v.title)) }.setTapAction(tap(ctx)).build()
            else -> ShortTextComplicationData.Builder(pt(v.text), desc).apply { if (v.title.isNotEmpty()) setTitle(pt(v.title)) }.setTapAction(tap(ctx)).build()
        }
    }

    fun battery(ctx: Context): V? = acts(ctx)?.optJSONObject("battery")?.takeIf { it.optString("date") == todayKey() }?.let {
        V("${it.optInt("now")}", "body", it.optInt("now").toFloat(), desc = "Body Battery ${it.optInt("now")} ${it.optString("label")}") }
    fun weather(ctx: Context): V? = acts(ctx)?.optJSONObject("weather")?.takeIf { System.currentTimeMillis() - it.optLong("at") < 6 * 3600_000L }?.let {
        V("${it.optString("temp")}°", it.optString("alert").ifEmpty { it.optString("icon") }, long = "${it.optString("icon")} ${it.optString("temp")}° ${it.optString("cond")} · H ${it.optString("hi")}° L ${it.optString("lo")}°",
            desc = "${it.optString("temp")} degrees ${it.optString("cond")}" + it.optString("alert").takeIf { a -> a.isNotEmpty() }?.let { a -> ", $a" }.orEmpty()) }
    // (Calories, protein, carbs, fat and fluids complications removed Dec 12 2026, audit item 20: no nutrition on the watch.)
    fun readiness(ctx: Context): V? = acts(ctx)?.optJSONObject("face")?.takeIf { it.optString("date") == todayKey() && it.has("ready") }?.let {
        V("${it.optInt("ready")}", "ready", it.optInt("ready").toFloat(), desc = "Readiness ${it.optInt("ready")} ${it.optString("readyLabel")}") }
    fun workout(ctx: Context): V? {
        val f = acts(ctx)?.optJSONObject("face")?.takeIf { it.optString("date") == todayKey() }
        val w = f?.optString("workout").orEmpty().ifEmpty { "Rest day" }
        val mi = f?.optDouble("planMi", 0.0) ?: 0.0
        val wk = acts(ctx)?.optJSONArray("mileage")?.optJSONObject(0)
        val week = wk?.let { " · wk ${it.optDouble("mi")}" + (if (it.optDouble("goal") > 0) "/${it.optDouble("goal").toInt()}" else "") + " mi" }.orEmpty()
        return V(if (mi > 0) "${trim(mi)}mi" else "Rest", "today", long = w, desc = "Today: $w$week")
    }
    fun weekMiles(ctx: Context): V? {
        // 🏁 Dec 11 2026: against the training plan's week (Sun–Sat) when there is one; dot = on pace for the plan so far.
        val f = face(ctx)
        if (f != null && f.optDouble("weekPlan", 0.0) > 0) {
            val done = f.optDouble("weekDone"); val plan = f.optDouble("weekPlan"); val toDate = f.optDouble("weekPlanToDate")
            val st = if (toDate <= 0) 0f else if (done >= toDate * 0.9) GREEN else if (done >= toDate * 0.7) ORANGE else RED
            return V("${Math.round(done)}/${Math.round(plan)}", "wk mi", done.toFloat(), plan.toFloat(), desc = "This week ${trim(done)} of ${trim(plan)} planned miles", min = st)
        }
        return acts(ctx)?.optJSONArray("mileage")?.optJSONObject(0)?.let {
            val mi = it.optDouble("mi"); val g = it.optDouble("goal")
            V(trim(mi), "wk mi", mi.toFloat(), if (g > 0) g.toFloat() else 40f, desc = "This week ${trim(mi)} of ${g.toInt()} miles") }
    }
    /** 🌄 The face's background sky: today's look (0 clear … 6 storms, see TodayWeather.watchJson); text = the condition. */
    fun sky(ctx: Context): V? = acts(ctx)?.optJSONObject("weather")?.takeIf { System.currentTimeMillis() - it.optLong("at") < 12 * 3600_000L && it.has("dayCat") }?.let {
        V(it.optString("cond"), "sky", it.optInt("dayCat").toFloat(), 6f, desc = "Today looks " + listOf("clear", "partly cloudy", "overcast", "foggy", "rainy", "snowy", "stormy")[it.optInt("dayCat").coerceIn(0, 6)]) }
    fun phoneSteps(ctx: Context): Long = face(ctx)?.optLong("steps", 0) ?: 0
    private fun face(ctx: Context) = acts(ctx)?.optJSONObject("face")?.takeIf { it.optString("date") == todayKey() }
    /**
     * Days to race day; title = training week + today's steps ("W6/25 · 8,432 steps"); the ring = today's steps toward
     * 10,000 (owner, Dec 11 2026: the orange arc shows daily steps instead of the block's progress).
     */
    fun race(ctx: Context): V? {
        val f = face(ctx) ?: return null; if (!f.has("raceDays")) return null
        DaySteps.start(ctx)
        val d = f.optInt("raceDays"); val w = f.optInt("week"); val n = f.optInt("weeks"); val st = maxOf(DaySteps.today(ctx), f.optLong("steps", 0))   // the phone's count too (Samsung Health)
        val steps = if (st >= 10_000) String.format(Locale.US, "%.1fk", st / 1000.0) else String.format(Locale.US, "%,d", st)
        val title = listOfNotNull(if (w > 0) "W$w" + (if (n > 0) "/$n" else "") else null, "$steps steps").joinToString(" · ")
        return V("$d", title, st.toFloat(), STEP_GOAL.toFloat(),
            long = "🏁 $d days · $title", desc = "$d days to race day, $st steps today" + if (w > 0) ", training week $w of $n" else "")
    }
    const val STEP_GOAL = 10_000
    /** The next long run: "13mi" on "Sat"; the ring fills toward 31 miles (the 50K). */
    fun longRun(ctx: Context): V? {
        val f = face(ctx) ?: return null; val mi = f.optDouble("longMi", 0.0); if (mi <= 0) return null
        val d = try { java.time.LocalDate.parse(f.optString("longDate")) } catch (e: Exception) { return null }
        // Dec 13 2026 (owner: on Sunday "sat" looked like yesterday's): the date goes with the day ("sat 19"); tomorrow says "tmrw".
        val now = java.time.LocalDate.now()
        val day = when (d) { now -> "today"; now.plusDays(1) -> "tmrw"
            else -> d.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, Locale.US).lowercase() + " " + d.dayOfMonth }
        return V("${trim(mi)}mi", day, mi.toFloat(), 31f, desc = "Next long run ${trim(mi)} miles $day")
    }
    /** Training load (last 7 days vs last 28 days). Dot: green 0.8–1.3, orange 1.3–1.5 or under 0.8, red over 1.5 (injury risk). */
    fun load(ctx: Context): V? {
        val f = face(ctx) ?: return null; if (!f.has("load")) return null
        val r = f.optDouble("load"); val st = if (r > 1.5) RED else if (r > 1.3 || r < 0.8) ORANGE else GREEN
        return V(String.format(Locale.US, "%.2f", r), "load", r.toFloat(), 2f, desc = "Training load ${String.format(Locale.US, "%.2f", r)}" + when (st) { RED -> ", too fast a jump"; ORANGE -> if (r < 0.8) ", lighter than usual" else ", building fast"; else -> ", in the safe range" }, min = st)
    }
    private fun trim(d: Double) = if (d == Math.floor(d)) d.toInt().toString() else String.format(Locale.US, "%.1f", d)

    val SERVICES = listOf(BatteryComplication::class.java, WeatherComplication::class.java, ReadinessComplication::class.java, WorkoutComplication::class.java, WeekMilesComplication::class.java, StepsComplication::class.java,
        RaceComplication::class.java, LongRunComplication::class.java, LoadComplication::class.java, SkyComplication::class.java)
    /** New data from the phone: every face showing these refreshes. */
    fun refresh(ctx: Context) = SERVICES.forEach { c -> try { ComplicationDataSourceUpdateRequester.create(ctx, ComponentName(ctx, c)).requestUpdateAll() } catch (e: Exception) { } }
}

abstract class FaceComplication : ComplicationDataSourceService() {
    abstract fun value(ctx: Context): FaceData.V?
    abstract val sample: FaceData.V
    override fun onComplicationRequest(request: ComplicationRequest, listener: ComplicationRequestListener) {
        listener.onComplicationData(try { FaceData.build(this, request.complicationType, value(this)) } catch (e: Exception) { NoDataComplicationData() })
    }
    override fun getPreviewData(type: ComplicationType): ComplicationData = FaceData.build(this, type, sample)
}
class BatteryComplication : FaceComplication() { override fun value(ctx: Context) = FaceData.battery(ctx); override val sample = FaceData.V("72", "body", 72f) }
class WeatherComplication : FaceComplication() { override fun value(ctx: Context) = FaceData.weather(ctx); override val sample = FaceData.V("54°", "rain 3p", long = "☀️ 54° Clear · H 61° L 38°") }
class ReadinessComplication : FaceComplication() { override fun value(ctx: Context) = FaceData.readiness(ctx); override val sample = FaceData.V("80", "ready", 80f) }
class WorkoutComplication : FaceComplication() { override fun value(ctx: Context) = FaceData.workout(ctx); override val sample = FaceData.V("5mi", "today", long = "Easy Run 5 mi") }
class WeekMilesComplication : FaceComplication() { override fun value(ctx: Context) = FaceData.weekMiles(ctx); override val sample = FaceData.V("12", "wk mi", 12f, 40f) }
class RaceComplication : FaceComplication() { override fun value(ctx: Context) = FaceData.race(ctx); override val sample = FaceData.V("134", "W6/25 · 6,240 steps", 6240f, 10000f, long = "🏁 134 days · W6/25 · 6,240 steps") }
class LongRunComplication : FaceComplication() { override fun value(ctx: Context) = FaceData.longRun(ctx); override val sample = FaceData.V("13mi", "sat 19", 13f, 31f) }
class LoadComplication : FaceComplication() { override fun value(ctx: Context) = FaceData.load(ctx); override val sample = FaceData.V("1.12", "load", 1.12f, 2f, min = FaceData.GREEN) }
class SkyComplication : FaceComplication() { override fun value(ctx: Context) = FaceData.sky(ctx); override val sample = FaceData.V("Partly cloudy", "sky", 1f, 6f) }
