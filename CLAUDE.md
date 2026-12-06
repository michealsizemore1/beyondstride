# BeyondStride: rules for every Claude session

Read this before you change anything. These are the owner's standing decisions.

## The Life tab is permanent
- **Never remove, hide by default, or delete the Life tab** (LifeActivity, TodayLife, CcEngine, Life*.kt, assets/cc).
- "Disconnect the Command Center" or "remove the Command Center" means **stop the Life tab syncing with the Command Center website**. It does NOT mean removing the Life tab. The Life tab is the one real copy of that data now.
- If a request seems to mean removing the Life tab or its features, ask first. Do not guess.

## Command Center (CC) website
- Repo: michealsizemore1/ChatGPT-The-Master-App (daily-planner.html on GitHub Pages). **Keep the website up.** Never delete anything from it unless the owner asks.
- Since build-330 (Nov 21 2026) the app no longer syncs with the website in either direction, and the website no longer gets BeyondStride data. The website is frozen as it was.
- Keep `livetrack.html` (LiveTrack uses it).
- In My Life Master App, don't touch the other apps or shared files such as `master-backup-shared.js`.

## Phone and watch
- Phone and watch should match, **except** the Life tab and everything from the CC stays off the watch. Life notifications use `setLocalOnly(true)`.
- **One exception (owner's request, Nov 29 2026): 🧘 Meditate on the watch** (MeditateActivity: timer, bell/buzz, breathing guide). A finished session sends only date + minutes to the phone (`/medit/<ts>` data item → `CcEngine.queueMeditation` → `ccNative.addMeditation`), which adds it to the Life meditation log and turns that day's meditation check green. Nothing from Life is sent to the watch.

## Keys and privacy
- There are two separate AI keys: the app's Anthropic key and the CC website's own `ai_key`. Keep them separate.
- The Anthropic key stays on the phone only. Never put it in backups, the cloud copy, the watch, the CC or Firebase. Life backups exclude `ai_key` and any secrets.
- The owner's email is private. Never send it to outside services.

## Data that must keep flowing
- Daily summaries still go to Firebase. Nutrition Monthly/Yearly and the built-in Life pages use them.
- The Life backup (life_backup.json in file backups) must keep working.

## All-apps backup and self-check (Nov 28 2026)
- The nightly backup (Downloads/BeyondStride) also holds each Sizemore app's saved data as `apps/<pkg>.json` (AppsBackup.kt, read from each app's `allbackup` provider). Restoring that file sends each app its copy back. Files saved to Drive/OneDrive (Back up now, Share) leave out Health Records; health data never leaves the phone automatically. A new app must be added to `AppsBackup.APPS`, `AppUpdates`, `AppsActivity` (MY_APPS + APP_GROUPS) **and the `<queries>` list in AndroidManifest.xml** (without it Android hides the app and the Apps tab says "Not installed").
- SelfCheck.kt runs weekly (Sunday daytime) from the hourly job and from System health: backups, missed day reviews, impossible nutrition/run numbers, M&C Money pending/duplicate items. It only reads.
- RunsProvider.kt (Nov 29 2026, authority `<applicationId>.runs`) gives Run Studio (com.sizemore.runstudio) and Stride Strength (com.sizemore.strength, since Dec 4 2026), both verified by the shared Sizemore signing key (`CALLERS`), the last 90 days of activities: date, title, type, miles, duration, pace, elevation gain, source, weather line (temp, humidity, wind, AQI) and light (from the sun at the run's time and place). Nothing else.

## Run fixes (Dec 3 2026)
- 📏 Fix distance (RunDetail, `RunTrim.fixDistance`/`undoDistance`): for when the Stryd died and GPS measured the run. Scales the per-second distance and speed in `samples`, laps, stride; recomputes best efforts and Zone 2; keeps the recorded distance in `distFix.orig` (undo puts it back, marked `distUnfix`). The watch accepts a `/torun/` copy that has `distFix`/`distUnfix`.
- ⏻ Watch idle close (Dec 4 2026: the timer lives in `RunService.idleTick`, which keeps ticking with the screen off under its wake lock; the screen's `idleCheck` only shows the 30 s note): with no run going, 5 min untouched (`RunService.lastTouch`, set by `RunService.touched()` on any touch/rotary/key and on resume) → buzz at 4:30, then the service stops (Stryd disconnects) and `RunService.onIdleClose` closes the start screen.
- Apps tab: 💪 Fitness group = Stride Strength + Run Studio.
- Drone Academy (com.sizemore.droneacademy, Dec 5 2026; CC repo android-app/drone, releases drone-app-N) is listed under 🏠 Home & Hobbies, in AppUpdates, AppsBackup and the manifest queries.

- Fitness → Activities → Weekly/Monthly/Yearly mileage tables have a **Plan** column (scheduled miles from the training plan via `Insights.plannedMiles(planText)`), the Run column coloured against it once the period ends, and a "📅 Scheduled X mi · run Y mi" line under the TOTAL row (WeekTables `mileageSections`). The Activities calendar's Wk column shows miles run and "of N" scheduled for each week.

- 📌 Coach notes (Dec 5 2026): under each Coach AI answer, "📌 Save to a run" picks one of the last 40 runs and saves the question + answer onto that activity (`coachNotes` = JSON array string of {q,a,at}, `CoachAi.addCoachNote/removeCoachNote`); Activities shows them as 💬 Coach AI boxes under the run (tap = full answer, Remove).

## Speed (Dec 4 2026)
- Tab switches no longer rebuild the screen every time: Today/Fitness/Activities/Nutrition use `RunUi.resumeRender` (redraw only if `RunUi.dataSig` changed — activities, runs, plan, date, settings — or it's been 30–45 s; background syncs still call render()). Fitness reads 200 runs (not all) and keeps its heavy per-second results (Zone 2, CP, PBs, decoupling) in `RunUi.memo(key, runsSig…)` until a run or setting changes. New screens that re-render on resume should use `resumeRender` + `drawn`. Fitness's heavy numbers live in `FitnessActivity.Companion` (z2t, dec, cp, rec, load, z2, decAll); Today warms them in the background (`prewarm`) and a first Fitness visit shows a light loading page while they finish. Fitness reads `PhoneRuns.light()` copies (no samples/track/rr/logs; z2, bests, mmp, decoupling filled in), saved in files/runs_light and rebuilt when the run or HR settings change.

## AI (Dec 3 2026)
- The 5.5 models think before answering unless told not to, and that thinking counts against `max_tokens` (it caused blank Coach answers and unreadable Day Reviews). Every request sets `thinking`: Haiku 5.5 `disabled`, Sonnet 5.5 `between_tools` (it rejects `disabled`); Opus 5.5 always thinks (give it room). Kotlin: `AiFood.withThinking`; Life tab JS: `aiPrep` in daily-planner-storage-qol.js (also applied to direct `fetch` calls by a wrapper that joins text blocks). An empty answer is an error, never a blank reply; blank Coach turns are dropped.
- 🤖 AI check (Settings → System health, `AiCheck.kt`): each AI call records ok/error (app: `AiFood.tracked`; Life tab: `BSNative.aiResult`), shown as two health lines; "Test AI now" asks Haiku, Sonnet and the Life tab's AI a tiny question. Never stores the key or the text.
- Life → Bible: the Daily Bible Study card has "‹ Today · date ›" (like the Daily AI Review) to step through days with a saved study (`heroDay`, `fillPast` from `bibleStudy.nJournal`; Review study opens that day); the study screen has "‹ Earlier" / "Later ›" (Today ›) to step through saved days (`bibleStudy.nDates`).
- Life tab: 🧹 Clear on the Daily AI Review; calendar events can be moved to another day (📅 date in the edit dialog); Wellness shows today's single cuff readings under BP (`BpImport.readings`).

## Life tab independence (started Dec 4 2026)
- Goal (owner): eventually the Life tab no longer relies on the Command Center code (assets/cc running hidden behind it). Owner said **don't remove anything yet**: the CC code stays in charge until each area is moved and checked.
- Stage 1 (Dec 4 2026): `LifeStore.kt` keeps BeyondStride's own copy of every Life localStorage item (files/life_data, one file per item + index.json of `length:hash`). `assets/life/life-mirror.js` is injected by `LifeStore.sync` (from `CcEngine.ready`, every 10 min at most) and wraps `Storage.prototype.setItem/removeItem/clear` to send saves via `BSNative.lsPut` (big values in parts: `lsBigStart/Part/End`). `sync` compares both sides by length+hash (`__bsmManifest`), re-copies differences (`__bsmSend`) and drops removed items. Same secrets rule as the Life backup (no ai_key/tokens). System health shows "🌱 Life data copy". - Stage 1b (Dec 4 2026): the IndexedDB stores too (journal entries in my_life_command_center_large_storage, BookCoversDB, BookDocumentsDB, BibleImagesDB, OtherUploadsDB, JournalArchiveDB), read only (a missing store is never created). `__bsmIdb()` (at most every 30 min, after the localStorage check) lists every record as `\u0001idb|<db>|<store>|<key JSON>` → length:hash to `BSNative.lsIdbManifest`; `LifeStore.idbManifest` drops gone records and asks `__bsmIdbSend` for new/changed ones. Value = JSON `[key, value]`, Blobs as `{__blob:type,data:<data URL>}`. Read with `LifeStore.idbKeys`/`get`. System health line shows both counts.
- Stage 2 (Dec 4 2026), Daily: `LifeDaily.kt` reads Today's Focus (planner_<date> pt0t…dg2t/c) and the daily checks (states by key; reviewCheck/prepJournalCheck booleans; orange/blue→purple) from LifeStore. The checks list (key/id, group, label) is saved from the CC's own list (`saveDefs`, prefs lifedaily). Used (a) to fill Focus/checks/Bible checks at once while the CC is starting (LifeActivity reload, first try) and (b) `LifeDaily.check` after each Daily load compares with the CC's answer (2.5 s later) → System health "🌱 Daily read from BeyondStride's copy" (N in a row / what differs). Writes still go through the CC.
- Stage 3 (Dec 4 2026), Habits: `LifeHabitsData.kt` re-implements the CC's habit rules (h2IsDue/h2IsComplete/h2HabitStats; Sunday weeks; training-linked habits skip rest days from activities_data/ActivityStore "Rest Day" or bs_plan_days text) from LifeStore habits2_state. `LifeHabits.load` calls `LifeHabitsData.check` after each habitsPage → System health "🌱 Habits from BeyondStride's copy". Logging still goes through the CC.
- Stage 4 (Dec 5 2026), Bible: `LifeBibleData.kt` reads the Daily Bible Study card (status, label, passages, memory verse, step, plan, day), saved studies (`dates()` = bstudy_<date> with a study) and the Bible checks/Daily Bread text from LifeStore. One Year Chronological readings + book names copied from the CC into assets/life/bible.json (parseSeg/segLabel ported; matches the CC's labels for all 365 days). `LifeBible.load` calls `LifeBibleData.check` → System health "🌱 Bible from BeyondStride's copy". Studies and Bible AI still run in the CC.
- Stage 5 (Dec 5 2026), Reviews: `LifeReviewData.kt` reads the Daily AI Review for any day (dayreview_<date>), past reviews (with autoDayRev_ "how") and the Weekly Review (review_<Sunday>) from LifeStore. `LifeReviewData.check` (from LifeActivity reload, every 10 min at most) compares with ccNative.pastReviews/reviewDay/weekly (saved weekly fields only) → System health "🌱 Reviews from BeyondStride's copy". Typing and AI Fill still go through the CC.
- Stage 6 (Dec 5 2026), Calendar: `LifeCalendarData.kt` reads your events (journal_calendar_events) and money dates (meridian_money_data_v5 bills/subscriptions/income, same rules as journalMoneyCalendarEvents) from LifeStore; `events(date)` = calEvents without training-plan days. `check` (LifeActivity reload, every 10 min at most) compares 31 days (from a week ago) with ccNative.events → System health "🌱 Calendar from BeyondStride's copy". Adding/moving/deleting still goes through the CC.
- Stage 7 (Dec 5 2026), Library: `LifeLibraryData.kt` reads books (library_books, same sorts), count, finished this year and today's listening (planner_<today> gaAudiobook/Text/Time) from LifeStore. `LifeLibrary.load` calls `LifeLibraryData.check` → System health "🌱 Library from BeyondStride's copy" (title/author sorts compared as sets). Week chart and finish-by plan not ported yet; editing still goes through the CC.
- Stage 8 (Dec 5 2026), Wellness & Meditation: `LifeWellnessData.kt` reads the six Wellness checks with their values (planner_<today>, WELL list) and Meditation (spMeditation check, this Sunday-week's medit_sessions minutes/count, medit_scripture) from LifeStore. `LifeWellnessData.check` after each Daily load (json.wellness/json.meditation) → System health "🌱 Wellness & Meditation from BeyondStride's copy". The "today" meditation line and typing still go through the CC.
- Brain Games (LifeBrain.kt) never used the CC: already native (prefs "brain").
- Next: once the 🌱 System health lines have matched for a few days (owner sends a screenshot), switch each area's screen to read from its Life*Data object, then move the writes (checks, typing, logging, events, books) to LifeStore with the CC kept in step, then the Life-tab AI (Day Review fill, Bible Study, Explain/Suggest). Retire the CC code only when nothing uses it and the owner agrees.

## Spending card (Dec 3 2026)
- M&C Money also shares each account's name, type and balance (`accounts:[{n,t,b}]` in the spending JSON, android-app/www/android-bridge.js in the CC repo). TodaySpending shows them as 🏦 Balances (checking/savings, then cards/loans as owed); collapsed line adds the checking total.
