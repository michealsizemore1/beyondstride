package io.github.michealsizemore1.beyondstride.run

import android.content.Context
import io.github.michealsizemore1.beyondstride.Food
import io.github.michealsizemore1.beyondstride.Nutrition
import io.github.michealsizemore1.beyondstride.Readiness

/**
 * One time (Nov 24 2026, again Nov 28 2026 after sodas like Wild Cherry Pepsi and bagels were wrongly counted as natural):
 * (again Nov 29 2026: foods can be part added / part natural, from the label's Added Sugars line) natural sugar now covers vegetables too and is judged more carefully (Food.naturalSugar).
 * Re-adds up every day already logged so past days' added-sugar max, micronutrients and score use the new rule, then
 * re-sends the daily summaries so Nutrition Monthly/Yearly match. Foods logged from now on use the rule as they're added.
 */
object SugarRecheck {
    fun run(ctx: Context) {
        val pr = ctx.getSharedPreferences("nutfix", 0); if (pr.getBoolean("sugarNat3", false)) return
        val all = NutriDay.allJson(ctx)
        val days = try { Nutrition.parse(all.toString()) } catch (e: Exception) { emptyList() }
        val redone = days.filter { it.foods.isNotEmpty() }.map { Food.summarize(it, it.foods) }
        if (redone.isNotEmpty()) NutriDay.putAll(ctx, redone)
        pr.edit().putBoolean("sugarNat3", true).apply()
        try { Local.refill(ctx, Readiness.today()) } catch (e: Exception) { }   // refreshes the last 3 weeks the screens show
        DailySummary.resendAll(ctx)
    }
}
