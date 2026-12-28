package io.github.michealsizemore1.beyondstride.run

import android.content.Context
import io.github.michealsizemore1.beyondstride.Food
import io.github.michealsizemore1.beyondstride.NutritionStore
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Where foods come from on the Add food screen: recent foods (your log), your Command Center food database
 * (favorites, healthy foods, saved meals — shared to Firebase by the Command Center), and Open Food Facts.
 */
object FoodLibrary {
    data class Meal(val name: String, val category: String, val items: List<Food.Item>)

    private fun p(ctx: Context) = ctx.getSharedPreferences("foodlib", 0)
    private fun lib(ctx: Context): JSONObject = try { JSONObject(p(ctx).getString("lib", "{}")) } catch (e: Exception) { JSONObject() }
    /** Read-only copy for the lists (favorites, Healthy 7+, saved meals), parsed once per change (Dec 12 2026, Nutrition speed).
     *  Anything that changes the library still uses [lib] (a fresh copy). */
    @Volatile private var libCache: Pair<String, JSONObject>? = null
    private fun libRead(ctx: Context): JSONObject {
        val raw = p(ctx).getString("lib", "{}") ?: "{}"
        libCache?.let { (k, o) -> if (k === raw || (k.length == raw.length && k == raw)) return o }
        val o = try { JSONObject(raw) } catch (e: Exception) { JSONObject() }
        libCache = raw to o; return o
    }

    fun favorites(ctx: Context): List<Food.Item> {
        val l = Food.parseList(libRead(ctx).optJSONArray("favorites"))
        // ⭐ tapped here but not in the Command Center's list yet: show them already.
        val names = l.map { it.name.lowercase().trim() }.toSet()
        val pend = io.github.michealsizemore1.beyondstride.Hydration.changes(ctx).filter { it.f == "favAdd" }
            .mapNotNull { c -> try { Food.fromJson(JSONObject(c.x ?: "{}")) } catch (e: Exception) { null } }.filter { it.name.lowercase().trim() !in names }
        return l + pend
    }
    fun isFavorite(ctx: Context, name: String) = favorites(ctx).any { it.name.lowercase().trim() == name.lowercase().trim() }
    /** ⭐ Adds a food to Favorites (the Command Center's Food Database), with its picture. */
    fun addFavorite(ctx: Context, f: Food.Item) {
        val img = imageFor(ctx, f)
        val x = Food.toJson(f.copy(image = img), withId = false, withPhoto = true).put("servings", 1)
        io.github.michealsizemore1.beyondstride.Hydration.queue(ctx, "favAdd", x)
        Thread { HydrationSync.flush(ctx.applicationContext) }.start()
    }
    fun toggleFavorite(ctx: Context, f: Food.Item): Boolean {
        val fav = favorites(ctx).firstOrNull { it.name.lowercase().trim() == f.name.lowercase().trim() }
        return if (fav != null) {
            // Not sent yet? Just drop the waiting ⭐.
            val ch = io.github.michealsizemore1.beyondstride.Hydration.changes(ctx)
            val waiting = ch.firstOrNull { it.f == "favAdd" && it.id == null && (try { JSONObject(it.x ?: "{}").optString("name") } catch (e: Exception) { "" }).equals(f.name, true) }
            if (waiting != null) io.github.michealsizemore1.beyondstride.Hydration.saveChanges(ctx, ch - waiting) else delete(ctx, "fav", fav.name)
            false
        } else { addFavorite(ctx, f); true }
    }

    /** Photos taken here for foods in a meal: by food id and by name (so the same food shows it again). */
    // Parsed once per change (Dec 12 2026): the saved photos are data URLs, so this text can be several MB, and it was parsed
    // again for every food row (up to 200 per Nutrition redraw) — the cause of Nutrition's 10-second freezes (⏱ Tab speed).
    @Volatile private var phCache: Pair<String, JSONObject>? = null
    private fun photos(ctx: Context): JSONObject {
        val raw = p(ctx).getString("photos", "{}") ?: "{}"
        phCache?.let { (k, o) -> if (k === raw || (k.length == raw.length && k == raw)) return o }
        val o = try { JSONObject(raw) } catch (e: Exception) { JSONObject() }
        phCache = raw to o; return o
    }
    fun setPhoto(ctx: Context, f: Food.Item, dataUrl: String, date: String) {
        val ph = JSONObject(photos(ctx).toString()).put("id:" + f.id, dataUrl).put("n:" + f.name.lowercase().trim(), dataUrl)
        p(ctx).edit().putString("photos", ph.toString()).apply()
        io.github.michealsizemore1.beyondstride.Hydration.queue(ctx, "foodPhoto", JSONObject().put("id", f.id).put("image", dataUrl), date)
        Thread { HydrationSync.flush(ctx.applicationContext) }.start()
    }
    /** A food renamed in a meal: the same food in Favorites / Healthy 7+ / saved meals (and its photo) gets the new name too (stand-alone). */
    fun rename(ctx: Context, old: String, new: String) {
        if (old.equals(new, false)) return
        val key = old.trim().lowercase(); val l = lib(ctx); var changed = false
        fun fix(a: JSONArray?) { if (a == null) return; for (i in 0 until a.length()) a.optJSONObject(i)?.let { o -> if (o.optString("name").trim().lowercase() == key) { o.put("name", new); changed = true } } }
        fix(l.optJSONArray("favorites")); fix(l.optJSONArray("healthy"))
        l.optJSONArray("meals")?.let { m -> for (i in 0 until m.length()) fix(m.optJSONObject(i)?.optJSONArray("items")) }
        if (changed) { setLib(ctx, l); libraryToWatch(ctx); quickToWatch(ctx) }
        val ph = JSONObject(photos(ctx).toString()); ph.optString("n:$key").takeIf { it.isNotEmpty() }?.let { ph.put("n:" + new.trim().lowercase(), it); p(ctx).edit().putString("photos", ph.toString()).apply() }
    }

    /** Stand-alone: the database saved as BeyondStride's own. */
    fun libJson(ctx: Context) = lib(ctx)
    fun setLib(ctx: Context, o: JSONObject) { p(ctx).edit().putString("lib", o.toString()).putLong("at", System.currentTimeMillis()).apply(); CloudCopy.dirty(ctx) }
    fun healthy(ctx: Context) = Food.parseList(libRead(ctx).optJSONArray("healthy"))
    /** Healthy 7+ foods as stored (with meal counts and scores) — for Pre-Run Meal Ideas. */
    fun healthyRaw(ctx: Context): List<JSONObject> = lib(ctx).optJSONArray("healthy")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()
    fun setHealthyRaw(ctx: Context, list: List<JSONObject>) {
        val l = lib(ctx).put("healthy", org.json.JSONArray().apply { list.forEach { put(it) } })
        p(ctx).edit().putString("lib", l.toString()).apply()
    }
    fun meals(ctx: Context): List<Meal> = libRead(ctx).optJSONArray("meals")?.let { a ->
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { Meal(it.optString("name"), it.optString("category"), Food.parseList(it.optJSONArray("items"))) }
    } ?: emptyList()

    /**
     * Deletes a food or saved meal from your lists: [list] "fav" / "healthy" / "meals" (also in the Command Center),
     * or "recent" (just hidden from Recent here).
     */
    fun delete(ctx: Context, list: String, name: String) {
        if (list == "recent") {
            val hid = (p(ctx).getStringSet("hiddenRecent", emptySet()) ?: emptySet()) + name.lowercase().trim()
            p(ctx).edit().putStringSet("hiddenRecent", hid).apply(); return
        }
        val key = if (list == "fav") "favorites" else list
        val l = lib(ctx); val a = l.optJSONArray(key) ?: return
        val out = JSONArray(); var removed = false
        for (i in 0 until a.length()) { val o = a.optJSONObject(i); if (!removed && o?.optString("name") == name) removed = true else out.put(a.get(i)) }
        l.put(key, out); p(ctx).edit().putString("lib", l.toString()).apply()
        io.github.michealsizemore1.beyondstride.Hydration.queue(ctx, "libDelete", JSONObject().put("list", list).put("name", name))
        Thread { HydrationSync.flush(ctx.applicationContext) }.start()
    }

    /** A food's picture: its own, or the one saved with the same name in your food database. */
    private var picCache: Pair<String, Map<String, String>>? = null
    fun imageFor(ctx: Context, f: Food.Item): String {
        // A photo you took for this food wins, then its own picture, then a photo taken for a food with the same name.
        val ph = photos(ctx)
        ph.optString("id:" + f.id).takeIf { it.isNotEmpty() }?.let { return it }
        if (f.image.isNotEmpty()) return f.image
        ph.optString("n:" + f.name.lowercase().trim()).takeIf { it.isNotEmpty() }?.let { return it }
        val raw = p(ctx).getString("lib", "") ?: ""
        // Audit Dec 28 2026: keyed by length + hash (an edit keeping the same length showed an old picture). The prefs hand
        // back the same String object until the library changes, so its hash is worked out once, not per food row.
        val map = picCache?.takeIf { it.first.length == raw.length && it.first.hashCode() == raw.hashCode() }?.second ?: run {
            val m = HashMap<String, String>()
            (healthy(ctx) + favorites(ctx) + meals(ctx).flatMap { it.items }).forEach { if (it.image.isNotEmpty()) m[it.name.lowercase().trim()] = it.image }
            picCache = raw to m; m
        }
        return map[f.name.lowercase().trim()] ?: ""
    }

    /** The Command Center's calorie-target settings (shared with the food database). */
    fun calSettings(ctx: Context): JSONObject? = lib(ctx).optJSONObject("calSettings")

    /** Saves a meal (shown at once; the Command Center adds it to its saved meals). */
    fun saveMeal(ctx: Context, name: String, category: String, items: List<Food.Item>) {
        val l = lib(ctx)
        val meals = l.optJSONArray("meals") ?: JSONArray()
        val m = JSONObject().put("name", name).put("category", category).put("items", JSONArray().apply { items.forEach { put(Food.toJson(it, withId = false)) } })
        val out = JSONArray().put(m); for (i in 0 until meals.length()) out.put(meals.get(i))
        l.put("meals", out)
        p(ctx).edit().putString("lib", l.toString()).apply()
        io.github.michealsizemore1.beyondstride.Hydration.queue(ctx, "mealSave", m)
        Thread { HydrationSync.flush(ctx.applicationContext) }.start()
    }

    /** Your favorites and healthy foods together, no repeats (by name). */
    fun mine(ctx: Context): List<Food.Item> {
        val seen = HashSet<String>()
        return (favorites(ctx) + healthy(ctx)).filter { seen.add(it.name.lowercase().trim()) }
    }

    /** Foods logged in the last 3 weeks, newest first, no repeats (by name). */
    fun recent(ctx: Context, limit: Int = 40): List<Food.Item> {
        val seen = HashSet<String>()
        val hidden = p(ctx).getStringSet("hiddenRecent", emptySet()) ?: emptySet()
        return NutritionStore.days(ctx).sortedByDescending { it.date }.flatMap { it.foods.reversed() }
            .filter { it.name.isNotBlank() && it.name.lowercase().trim() !in hidden && seen.add(it.name.lowercase().trim()) }.take(limit)
    }

    /** A short list for the watch's Quick add: your favorites first, then recent foods. */
    fun quickToWatch(ctx: Context) {
        val seen = HashSet<String>()
        val list = (favorites(ctx).take(25) + recent(ctx, 25)).filter { seen.add(it.name.lowercase().trim()) }.take(40)
        NutritionStore.setQuick(ctx, JSONArray().apply { list.forEach { put(Food.toJson(it, withId = false)) } }.toString())
    }

    fun search(q: String, meal: String) = io.github.michealsizemore1.beyondstride.FoodSearch.search(q, meal)
    fun barcode(code: String, meal: String) = io.github.michealsizemore1.beyondstride.FoodSearch.barcode(code, meal)

    /** Your food database on the watch, for Quick add's search. */
    fun libraryToWatch(ctx: Context) {
        val list = mine(ctx).take(300)
        NutritionStore.setLibrary(ctx, JSONArray().apply { list.forEach { put(Food.toJson(it, withId = false)) } }.toString())
    }
}
