package io.github.michealsizemore1.beyondstride.run

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import kotlin.random.Random

/**
 * 🔍 Whodunit (Nov 28 2026) — a murder mystery for Brain Games, in the spirit of Clue.
 *
 * Every case is made up fresh from a seed (the date for the Daily Case, so it's the same all day; a random one for
 * practice): a setting, a victim, 6 suspects, 6 weapons and 6 rooms, one of each being the answer. Each suspect, weapon
 * and room has a few traits (left-handed, tall, glasses; heavy/light; floor, windows…). The game hides true clues in
 * 6 interviews and 6 room searches, chosen so that together they point to exactly ONE suspect, weapon and room —
 * mostly by combining clues ("the killer is tall" + "…wears glasses" + an alibi), not by giving it away.
 *
 * You visit interviews and searches (each one costs a little score), cross things off in the notebook, then make ONE
 * accusation. Correct: 100 points minus 5 for every visit past the ones you needed (never below 40). Wrong: 0, and the
 * solution is explained. Progress is saved on this phone (prefs "brain"), so you can leave and come back.
 */
class LifeMystery(private val act: Activity, private val view: LinearLayout, private val back: () -> Unit, private val record: (Int) -> Boolean) {
    private val p = act.getSharedPreferences("brain", 0)
    private fun d(v: Int) = RunUi.dp(act, v)
    private fun lp(top: Int = 8) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = d(top) }

    // ── Case data ──────────────────────────────────────────────────────
    private class Item(val name: String, val icon: String, val traits: Map<String, String>)
    private class Clue(val dim: Int, val allowed: Set<Int>, val text: String)      // dim 0 suspects, 1 weapons, 2 rooms
    private class Spot(val kind: Int, val idx: Int, val clues: MutableList<Clue> = mutableListOf(), var flavor: String = "")   // kind 0 interview, 1 search
    private class Case(val seed: Long, val title: String, val intro: String, val victim: String, val items: List<List<Item>>, val answer: IntArray,
                       val spots: List<Spot>, val needed: Set<Int>)

    private class Setting(val place: String, val intro: String, val rooms: List<Pair<String, Map<String, String>>>, val roomIcon: List<String>)

    private val SETTINGS = listOf(
        Setting("Blackwood Manor", "A thunderstorm has cut off Blackwood Manor. At 10 o'clock the butler found %s dead. No one has left the house — the killer is still here.",
            listOf("Library" to mapOf("floor" to "ground", "window" to "yes"), "Conservatory" to mapOf("floor" to "ground", "window" to "yes"),
                "Wine Cellar" to mapOf("floor" to "basement", "window" to "no"), "Kitchen" to mapOf("floor" to "ground", "window" to "no"),
                "Study" to mapOf("floor" to "upstairs", "window" to "yes"), "Ballroom" to mapOf("floor" to "upstairs", "window" to "no")),
            listOf("📚", "🪴", "🍷", "🍳", "🖋", "💃")),
        Setting("the Midnight Express", "Somewhere in the snowy mountains the Midnight Express stopped for a fallen tree. In the night %s was found dead. The train hasn't moved — the killer is on board.",
            listOf("Dining Car" to mapOf("floor" to "front", "window" to "yes"), "Lounge Car" to mapOf("floor" to "front", "window" to "yes"),
                "Baggage Car" to mapOf("floor" to "rear", "window" to "no"), "Sleeper Car" to mapOf("floor" to "middle", "window" to "yes"),
                "Galley" to mapOf("floor" to "front", "window" to "no"), "Observation Car" to mapOf("floor" to "rear", "window" to "yes")),
            listOf("🍽", "🛋", "🧳", "🛏", "🍳", "🔭")),
        Setting("Summit Ski Lodge", "A blizzard has closed the road to Summit Ski Lodge. After dinner %s was found dead. With the road closed, the killer is one of the guests.",
            listOf("Great Room" to mapOf("floor" to "ground", "window" to "yes"), "Sauna" to mapOf("floor" to "basement", "window" to "no"),
                "Boot Room" to mapOf("floor" to "basement", "window" to "no"), "Bar" to mapOf("floor" to "ground", "window" to "yes"),
                "Guest Suite" to mapOf("floor" to "upstairs", "window" to "yes"), "Game Room" to mapOf("floor" to "upstairs", "window" to "no")),
            listOf("🔥", "♨️", "🥾", "🍸", "🛏", "🎱")))

    private val SUSPECTS = listOf("Colonel Ashford" to "🎖", "Mrs. Whitlock" to "👒", "Dr. Penrose" to "🩺", "Miss Carmine" to "💄", "Professor Hale" to "🎓",
        "Reverend Greene" to "📿", "Captain Rourke" to "⚓", "Lady Vance" to "💎", "Mr. Okafor" to "💼", "Nurse Delaney" to "🧑‍⚕️")
    private val VICTIMS = listOf("Lord Edmund Blackwood", "the wealthy Mr. Thaddeus Crane", "the famous author Vivian Holt", "the banker Silas Mortimer",
        "the art dealer Celeste Marlowe", "the inventor August Pryce")
    // name, icon, weight, kind
    private val WEAPONS = listOf(Triple("Fireplace Poker", "🔥", "heavy" to "blunt"), Triple("Silk Rope", "🪢", "light" to "cord"), Triple("Poison Vial", "🧪", "light" to "poison"),
        Triple("Letter Opener", "🗡", "light" to "blade"), Triple("Antique Pistol", "🔫", "heavy" to "gun"), Triple("Bronze Bookend", "🗿", "heavy" to "blunt"),
        Triple("Ice Pick", "🧊", "light" to "blade"), Triple("Wrench", "🔧", "heavy" to "blunt"))

    private fun build(seed: Long): Case {
        val r = Random(seed)
        val set = SETTINGS[r.nextInt(SETTINGS.size)]
        val victim = VICTIMS[r.nextInt(VICTIMS.size)]
        val sus = SUSPECTS.shuffled(r).take(6).map { (n, ic) ->
            Item(n, ic, mapOf("hand" to if (r.nextInt(3) == 0) "left" else "right", "height" to if (r.nextBoolean()) "tall" else "short", "glasses" to if (r.nextInt(5) < 2) "yes" else "no")) }
        val weps = WEAPONS.shuffled(r).take(6).map { (n, ic, a) -> Item(n, ic, mapOf("weight" to a.first, "kind" to a.second)) }
        val rooms = set.rooms.mapIndexed { i, (n, t) -> Item(n, set.roomIcon[i], t) }.shuffled(r)
        val items = listOf(sus, weps, rooms)
        val ans = intArrayOf(r.nextInt(6), r.nextInt(6), r.nextInt(6))
        val all = (0 until 6).toSet()
        fun traitSet(dim: Int, key: String) = all.filter { items[dim][it].traits[key] == items[dim][ans[dim]].traits[key] }.toSet()

        // Every true clue that could be found, per kind.
        val pool = mutableListOf<Clue>()
        // Suspects: traits of the killer, and alibis (always true: the people named are innocent).
        val hand = items[0][ans[0]].traits["hand"]
        pool += Clue(0, traitSet(0, "hand"), if (hand == "left") "The fatal blow came from the victim's left side — the killer is left-handed." else "The fatal blow came from the victim's right side — the killer is right-handed.")
        val ht = items[0][ans[0]].traits["height"]
        pool += Clue(0, traitSet(0, "height"), if (ht == "tall") "A muddy smear high on the doorframe: whoever did this is tall." else "A footstool had been dragged over to reach the light switch: the killer is short.")
        val gl = items[0][ans[0]].traits["glasses"]
        pool += Clue(0, traitSet(0, "glasses"), if (gl == "yes") "A smudged print from an eyeglass lens on a wine glass near the body: the killer wears glasses." else "A witness saw the killer's face in the lamplight — no glasses.")
        val innocent = all - ans[0]
        innocent.forEach { a -> pool += Clue(0, all - a, "${sus[a].name} was on a long-distance phone call the whole evening — the operator confirms it.") }
        val inn = innocent.toList().shuffled(r)
        for (k in 0 until inn.size - 1 step 2) pool += Clue(0, all - inn[k] - inn[k + 1], "${sus[inn[k]].name} and ${sus[inn[k + 1]].name} were playing cards together from dinner until the scream. Neither left the table.")
        // Weapons.
        val w = items[1][ans[1]]
        pool += Clue(1, traitSet(1, "weight"), if (w.traits["weight"] == "heavy") "The coroner: the weapon was heavy." else "The coroner: the weapon was light — small enough to slip into a pocket.")
        val noBlood = setOf("cord", "poison"); val wk = w.traits["kind"]!!
        val bloodSet = all.filter { (items[1][it].traits["kind"] in noBlood) == (wk in noBlood) }.toSet()
        pool += Clue(1, bloodSet, if (wk in noBlood) "There's no wound and no blood at all." else "There was blood at the scene.")
        if (wk != "gun") pool += Clue(1, all.filter { items[1][it].traits["kind"] != "gun" }.toSet(), "Nobody in the house heard a shot.")
        if (wk != "blade") pool += Clue(1, all.filter { items[1][it].traits["kind"] != "blade" }.toSet(), "No cut of any kind on the body.")
        (all - ans[1]).forEach { i -> pool += Clue(1, all - i, "The ${weps[i].name} is clean and exactly where it belongs — it wasn't used.") }
        // Rooms.
        val rm = items[2][ans[2]]
        val win = rm.traits["window"]
        pool += Clue(2, traitSet(2, "window"), if (win == "yes") "Rain-soaked leaves on the victim's coat: the murder room has a window that was open." else "No light reached the murder room from outside — it has no windows.")
        val fl = rm.traits["floor"]!!
        pool += Clue(2, traitSet(2, "floor"), when (fl) { "upstairs" -> "The scream came from upstairs."; "basement" -> "The scream echoed up from below — the basement."
            "ground" -> "The scream came from the ground floor."; "front" -> "The scream came from the front of the train."; "rear" -> "The scream came from the back of the train."; else -> "The scream came from the middle of the train." })
        (all - ans[2]).forEach { i -> pool += Clue(2, all - i, "The ${rooms[i].name} was locked from 8 o'clock on, and the only key was with the host.") }

        // Pick clues until each of suspect / weapon / room has exactly one left. Trait and combined clues first, so
        // it takes some thinking; single eliminations fill in the rest.
        val chosen = mutableListOf<Clue>()
        for (dim in 0..2) {
            var cand = all
            // Clues that rule out several at once (traits, card-table alibis) come first; one-at-a-time eliminations last;
            // a clue that names the answer outright never.
            val mine = pool.filter { it.dim == dim && it.allowed.size > 1 }.shuffled(r).sortedBy { if (it.allowed.size in 2..4) 0 else 1 }
            for (c in mine) {
                if (cand.size == 1) break
                val next = cand intersect c.allowed
                if (next.size < cand.size && next.isNotEmpty()) { chosen += c; cand = next }
            }
            // Safety net: eliminate whoever is left one by one (can't happen in practice, but the case must be solvable).
            (cand - ans[dim]).forEach { i -> chosen += pool.first { it.dim == dim && it.allowed == all - i } }
        }
        // 12 places to look: 6 interviews and 6 searches. Suspect clues are mostly told in interviews, the rest found in searches.
        val spots = (0 until 6).map { Spot(0, it) } + (0 until 6).map { Spot(1, it) }
        val order = chosen.shuffled(r)
        val ints = spots.filter { it.kind == 0 }.shuffled(r).toMutableList(); val srch = spots.filter { it.kind == 1 }.shuffled(r).toMutableList()
        order.forEach { c ->
            val first = if (c.dim == 0) ints else srch; val second = if (c.dim == 0) srch else ints
            val spot = first.firstOrNull { it.clues.isEmpty() } ?: second.firstOrNull { it.clues.isEmpty() } ?: spots.minBy { it.clues.size }
            spot.clues += c
        }
        val flavorSus = listOf("“I was in my room reading. I didn't hear a thing until the scream.”", "“Terrible business. We all had our reasons to dislike the victim, you know.”",
            "“I'd rather not say where I was. But I didn't do it.”", "“I went for a walk to clear my head. Nobody saw me, I'm afraid.”", "“The victim owed half the guests money. Start there.”")
        val flavorRoom = listOf("Nothing out of place — a half-finished cup of tea, still warm.", "A torn page from a diary, unreadable in the damp.", "Footprints everywhere — too many guests passed through to tell anything.",
            "A guest's scarf, but its owner says it was left here at lunch.", "An ashtray with a single cigar. Everyone here smokes cigars.")
        spots.filter { it.clues.isEmpty() }.forEach { it.flavor = if (it.kind == 0) flavorSus.random(r) else flavorRoom.random(r) }
        val needed = spots.indices.filter { spots[it].clues.isNotEmpty() }.toSet()
        val title = "The ${listOf("Midnight", "Silent", "Last", "Crimson", "Winter", "Final").random(r)} ${listOf("Guest", "Toast", "Hour", "Letter", "Bell", "Dance").random(r)}"
        return Case(seed, title, set.intro.format(victim), victim, items, ans, spots, needed)
    }

    // ── Saved progress ──────────────────────────────────────────────────
    private fun dailySeed() = LocalDate.now().toEpochDay() * 7919 + 13
    private fun key(seed: Long) = "case_$seed"
    private fun state(seed: Long): JSONObject = try { JSONObject(p.getString(key(seed), "{}")) } catch (e: Exception) { JSONObject() }
    private fun saveState(seed: Long, j: JSONObject) = p.edit().putString(key(seed), j.toString()).apply()
    private fun visited(j: JSONObject): MutableSet<Int> { val a = j.optJSONArray("v") ?: JSONArray(); return (0 until a.length()).map { a.getInt(it) }.toMutableSet() }
    private fun marks(j: JSONObject): JSONObject = j.optJSONObject("m") ?: JSONObject()

    private var case: Case? = null
    private var practice = false

    /** Entry: the Daily Case (or the practice case in progress). */
    fun open(practiceCase: Boolean = false) {
        practice = practiceCase
        val seed = if (practiceCase) p.getLong("practiceSeed", 0L).let { if (it == 0L) newPracticeSeed() else it } else dailySeed()
        case = build(seed); home()
    }
    private fun newPracticeSeed(): Long { val s = Random.nextLong(1, Long.MAX_VALUE / 2); p.edit().putLong("practiceSeed", s).apply(); return s }

    private fun header(title: String, onBack: () -> Unit) {
        view.removeAllViews()
        view.addView(LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(RunUi.text(act, "‹ Back", RunUi.ACCENT, 15f, true).apply { setPadding(0, d(4), d(12), d(4)); setOnClickListener { onBack() } })
            addView(RunUi.text(act, title, Color.WHITE, 16f, true)) })
    }

    // ── Case home ───────────────────────────────────────────────────────
    private fun home() {
        val c = case ?: return; val st = state(c.seed); val v = visited(st)
        header("🔍 Whodunit", back)
        val done = st.optBoolean("done")
        view.addView(RunUi.card(act).apply {
            addView(RunUi.text(act, (if (practice) "Practice case · " else "Today's case · ") + c.title, RunUi.ACCENT, 13f, true))
            addView(RunUi.text(act, c.intro, Color.WHITE, 14.5f).apply { setPadding(0, d(6), 0, 0) })
            addView(RunUi.text(act, "Find the killer, the weapon and the room. Each interview or search costs a little score — think before you look. You get ONE accusation.", RunUi.MUTED, 12.5f).apply { setPadding(0, d(8), 0, 0) })
            addView(RunUi.text(act, "Looked in ${v.size} of 12 places · clues found: ${v.sumOf { c.spots[it].clues.size }}", RunUi.DIM, 12f, true).apply { setPadding(0, d(6), 0, 0) })
        }, lp(10))
        if (done) { result(c, st, false); return }
        fun section(t: String) = view.addView(RunUi.text(act, t, Color.WHITE, 15f, true).apply { setPadding(d(4), d(16), 0, d(2)) })
        section("🗣 Interview")
        c.spots.forEachIndexed { i, s -> if (s.kind == 0) view.addView(spotRow(c, i, s, i in v), lp(6)) }
        section("🔎 Search")
        c.spots.forEachIndexed { i, s -> if (s.kind == 1) view.addView(spotRow(c, i, s, i in v), lp(6)) }
        view.addView(RunUi.button(act, "📓 Notebook", 0xFF374151.toInt(), Color.WHITE) { notebook() }, lp(16))
        view.addView(RunUi.button(act, "⚖️ Make your accusation", RunUi.ACCENT) { accuse() }, lp(8))
        if (!practice) view.addView(RunUi.text(act, "A new case every day. Want more? Solve this one, then try a practice case.", RunUi.DIM, 12f).apply { setPadding(d(4), d(8), 0, 0) })
    }

    private fun spotRow(c: Case, i: Int, s: Spot, seen: Boolean): LinearLayout {
        val it = c.items[if (s.kind == 0) 0 else 2][s.idx]
        return LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL; setPadding(d(14), d(12), d(14), d(12)); background = RunUi.rounded(RunUi.CARD, d(14).toFloat())
            addView(LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(RunUi.text(act, it.icon, Color.WHITE, 22f).apply { setPadding(0, 0, d(10), 0) })
                addView(RunUi.text(act, (if (s.kind == 0) "Talk to " else "Search the ") + it.name, Color.WHITE, 15f, true), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(RunUi.text(act, if (seen) "✓" else "▶", if (seen) RunUi.MUTED else RunUi.ACCENT, 18f, true)) })
            if (seen) addView(RunUi.text(act, spotText(c, s), RunUi.MUTED, 13f).apply { setPadding(d(32), d(6), 0, 0) })
            setOnClickListener { visit(c, i) }
        }
    }
    private fun spotText(c: Case, s: Spot): String {
        val who = c.items[0][s.idx].name
        return if (s.clues.isEmpty()) (if (s.kind == 0) "$who: ${s.flavor}" else s.flavor)
        else s.clues.joinToString("\n") { if (s.kind == 0) "$who: “${it.text}”" else "🔎 ${it.text}" }
    }
    private fun visit(c: Case, i: Int) {
        val st = state(c.seed); val v = visited(st)
        if (i !in v) { v += i; st.put("v", JSONArray(v.toList())); saveState(c.seed, st) }
        val s = c.spots[i]; val it = c.items[if (s.kind == 0) 0 else 2][s.idx]
        AlertDialog.Builder(act, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle(it.icon + " " + it.name).setMessage(spotText(c, s))
            .setPositiveButton("Got it") { _, _ -> home() }.setNeutralButton("📓 Notebook") { _, _ -> notebook() }.setOnCancelListener { home() }.show()
    }

    // ── Notebook: tap each name to cycle  ·  → ✗ → ✓ ────────────────────
    private fun traitLine(dim: Int, it: Item) = when (dim) {
        0 -> listOf(if (it.traits["hand"] == "left") "left-handed" else "right-handed", it.traits["height"]!!, if (it.traits["glasses"] == "yes") "glasses" else "no glasses").joinToString(" · ")
        1 -> listOf(it.traits["weight"]!!, when (it.traits["kind"]) { "cord" -> "strangling"; "poison" -> "poison"; "blade" -> "blade"; "gun" -> "gunshot"; else -> "blunt blow" }).joinToString(" · ")
        else -> listOf(when (it.traits["floor"]) { "ground" -> "ground floor"; "upstairs" -> "upstairs"; "basement" -> "basement"; "front" -> "front of train"; "rear" -> "back of train"; else -> "middle of train" },
            if (it.traits["window"] == "yes") "window" else "no window").joinToString(" · ")
    }
    private fun notebook() {
        val c = case ?: return
        header("📓 Notebook") { home() }
        val st = state(c.seed); val m = marks(st); val v = visited(st)
        view.addView(RunUi.text(act, "Tap a name to mark it ✗ (ruled out) or ✓ (it's this one). Use the traits with the clues below.", RunUi.MUTED, 12.5f).apply { setPadding(d(4), d(8), 0, 0) })
        listOf("🧑 Suspects", "🗡 Weapons", "🚪 Rooms").forEachIndexed { dim, label ->
            view.addView(RunUi.card(act).apply {
                addView(RunUi.text(act, label, RunUi.ACCENT, 14f, true))
                c.items[dim].forEachIndexed { i, it ->
                    val k = "$dim-$i"; val mark = m.optInt(k, 0)
                    addView(LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, d(8), 0, d(8))
                        addView(RunUi.text(act, when (mark) { 1 -> "✗"; 2 -> "✓"; else -> "·" }, when (mark) { 1 -> 0xFFF87171.toInt(); 2 -> 0xFF4ADE80.toInt(); else -> RunUi.DIM }, 20f, true).apply { minWidth = d(30) })
                        addView(LinearLayout(act).apply { orientation = LinearLayout.VERTICAL
                            addView(RunUi.text(act, it.icon + " " + it.name, if (mark == 1) RunUi.DIM else Color.WHITE, 14.5f, true))
                            addView(RunUi.text(act, traitLine(dim, it), RunUi.MUTED, 12f)) }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                        setOnClickListener { m.put(k, (mark + 1) % 3); st.put("m", m); saveState(c.seed, st); notebook() }
                    })
                }
            }, lp(10))
        }
        view.addView(RunUi.card(act).apply {
            addView(RunUi.text(act, "📜 Clues found", RunUi.ACCENT, 14f, true))
            val found = v.sorted().filter { c.spots[it].clues.isNotEmpty() }
            if (found.isEmpty()) addView(RunUi.text(act, "None yet — interview suspects and search rooms.", RunUi.MUTED, 13f).apply { setPadding(0, d(6), 0, 0) })
            found.forEach { addView(RunUi.text(act, spotText(c, c.spots[it]), Color.WHITE, 13f).apply { setPadding(0, d(8), 0, 0) }) }
        }, lp(10))
        view.addView(RunUi.button(act, "⚖️ Make your accusation", RunUi.ACCENT) { accuse() }, lp(12))
    }

    // ── Accusation ──────────────────────────────────────────────────────
    private fun accuse() {
        val c = case ?: return
        val pick = intArrayOf(-1, -1, -1)
        val st0 = state(c.seed); val m = marks(st0)
        for (dim in 0..2) for (i in 0 until 6) if (m.optInt("$dim-$i", 0) == 2) pick[dim] = i
        fun step(dim: Int) {
            if (dim == 3) {
                AlertDialog.Builder(act, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Your accusation")
                    .setMessage("${c.items[0][pick[0]].name}, with the ${c.items[1][pick[1]].name}, in the ${c.items[2][pick[2]].name}.\n\nYou only get one try. Sure?")
                    .setPositiveButton("Accuse!") { _, _ -> solve(c, pick) }.setNegativeButton("Not yet", null).show(); return
            }
            val names = c.items[dim].map { it.icon + "  " + it.name }.toTypedArray()
            AlertDialog.Builder(act, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle(listOf("Who did it?", "With what?", "Where?")[dim])
                .setSingleChoiceItems(names, pick[dim]) { dlg, w -> pick[dim] = w; dlg.dismiss(); step(dim + 1) }
                .setNegativeButton("Cancel", null).show()
        }
        step(0)
    }
    private fun solve(c: Case, pick: IntArray) {
        val st = state(c.seed); val v = visited(st)
        val right = (0..2).all { pick[it] == c.answer[it] }
        val extra = (v - c.needed).size
        val score = if (right) maxOf(40, 100 - 5 * extra) else 0
        st.put("done", true); st.put("right", right); st.put("score", score); st.put("pick", JSONArray(pick.toList())); saveState(c.seed, st)
        val best = record(score)
        home(); if (best && right) android.widget.Toast.makeText(act, "🏆 New best!", android.widget.Toast.LENGTH_SHORT).show()
    }
    private fun result(c: Case, st: JSONObject, unused: Boolean) {
        val right = st.optBoolean("right"); val score = st.optInt("score")
        view.addView(RunUi.card(act).apply { gravity = Gravity.CENTER_HORIZONTAL
            addView(RunUi.text(act, if (right) "🕵️ Case closed!" else "❌ The killer got away", Color.WHITE, 18f, true))
            addView(RunUi.text(act, "$score", RunUi.ACCENT, 44f, true).apply { setPadding(0, d(6), 0, 0) })
            addView(RunUi.text(act, "points", RunUi.MUTED, 12f))
            addView(RunUi.text(act, "It was ${c.items[0][c.answer[0]].name}, with the ${c.items[1][c.answer[1]].name}, in the ${c.items[2][c.answer[2]].name}.", Color.WHITE, 14.5f, true).apply { gravity = Gravity.CENTER; setPadding(0, d(10), 0, 0) })
            if (!right) st.optJSONArray("pick")?.let { a -> addView(RunUi.text(act, "You said ${c.items[0][a.getInt(0)].name}, the ${c.items[1][a.getInt(1)].name}, the ${c.items[2][a.getInt(2)].name}.", RunUi.MUTED, 13f).apply { gravity = Gravity.CENTER; setPadding(0, d(4), 0, 0) }) }
        }, lp(10))
        view.addView(RunUi.card(act).apply {
            addView(RunUi.text(act, "How it could be solved", RunUi.ACCENT, 14f, true))
            c.needed.sorted().forEach { i -> val s = c.spots[i]; val it = c.items[if (s.kind == 0) 0 else 2][s.idx]
                s.clues.forEach { cl -> addView(RunUi.text(act, "${it.icon} ${it.name}: ${cl.text}\n   → leaves " + cl.allowed.joinToString(", ") { c.items[cl.dim][it].name }, Color.WHITE, 12.5f).apply { setPadding(0, d(8), 0, 0) }) } }
            addView(RunUi.text(act, "Put together, only one suspect, one weapon and one room fit every clue. You looked in ${visited(st).size} places; ${c.needed.size} had the clues you needed.", RunUi.MUTED, 12.5f).apply { setPadding(0, d(10), 0, 0) })
        }, lp(10))
        view.addView(RunUi.button(act, "🎲 New practice case", RunUi.ACCENT) { newPracticeSeed(); open(true) }, lp(12))
        if (practice) view.addView(RunUi.button(act, "Today's case", 0xFF374151.toInt(), Color.WHITE) { open(false) }, lp(8))
        view.addView(RunUi.button(act, "Back to games", 0xFF374151.toInt(), Color.WHITE) { back() }, lp(8))
    }
}
