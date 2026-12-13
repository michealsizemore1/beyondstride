# Duplicates & leftovers audit — Dec 12 2026 (review only, nothing cut)

Owner asked for a list of duplicative things to cut; he picks by number. Life tab rules still apply.

## A. Leftovers nobody can see (safe, no visible change)
1. AllRunsActivity — "All runs" screen, never opened anywhere (+ its `showAll` branches in RunsActivity, manifest entry).
2. TodayComingUp.kt — card removed Nov 27, file kept unused.
3. Watch nutrition screens — `showNutrition()` and the food/weight entry screens in wear RunActivity (~400 lines), unreachable since Dec 10.
4. ActivityAnalysis `streakLoad`, `acwr`, `prs` — never called.
5. LifeDashboard card — "no longer shown"; only its `Chart` class is used (Wellness).
6. One-time fixes that already ran: DecafCatchUp, SugarRecheck (every app start), Stryd-job cleanup + Strava prefs delete (every Today open), `addHeatScreenOnce`.
7. `Standalone.on` / `CommandCenter.autoOn` always true; the miles load ratio is coded 3 times (ActivityStore ×2, ActivityAnalysis).

## B. Visible duplicates (owner's choice)
8. Two Daily AI Reviews a day: DayReviewAi (11:50 PM, training/food/sleep) and LifeReviewUpgrade (next day, full). Keep the full one.
9. Two training-load ratios that can disagree: stress (Today, Fitness) vs miles (watch face, Fitness, Sunday note).
10. Morning Report screen (MorningReportActivity) repeats Today's "This morning"; notification could open Today.
11. Body Battery tile overlaps Readiness + Recovery time.
12. Nutrition: three calorie histories (LAST 7 DAYS bars, THIS WEEK charts, WEEKLY·MONTHLY·YEARLY tables).
13. Three weekly wrap-ups: Sunday "Your week" notification, Weekly Run Notes (AI), Life Weekly Review.
14. Two AI chats: Coach AI and Life → Tools → Ask AI about everything.
15. "Stand-alone · cloud copy …" status line on Today, Activities and Nutrition (leftover from the website-sync days); Settings/System health already show it.
16. Classic menu style (phone + watch) — a second Settings layout to maintain.
17. Resting HR and Critical Power appear on both Fitness and Readiness.
18. Two plan calendars: Activities calendar and Workouts → Calendar & edit.
19. Two watch run lists: watch's own Run history and watch Activities.
20. Watch face nutrition complications (Calories, Protein, Carbs, Fat, Fluids) still offered.
21. Today 📅 Calendar card vs Life card's My Schedule (check overlap).
22. System health and 🕒 Automatic updates both list background jobs.

## C. Looked duplicative, keep
- Nightly backup zip + cloud copy + Google backup (different failures they protect against).
- Life "📓 Full" Command Center page and the 🌱 copy checks: needed until the Life tab independence work is finished.
- Cardiovascular drift (HR by temperature) vs aerobic decoupling (within one run): different measures.
- Today cards for Markets / Spending / Retirement: glances of other apps, owner-requested.

Size note: assets/cc (the Command Center page, 2.6 MB) is most of the app's weight and can't go yet; these cuts remove clutter and upkeep more than megabytes.
