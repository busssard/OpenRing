# Development guide

Everything you need to build, test, change and release Open Ring. Read
[ARCHITECTURE.md](ARCHITECTURE.md) for how the app works inside.

## Repository layout

| Path | What it is |
| --- | --- |
| `app/src/main/java/app/openring/` | The app (plain Java, no third party libraries). Packages explained in ARCHITECTURE.md |
| `app/src/main/res/` | Icons (vector drawables), app name, theme. All screens are built in code, there are no layouts |
| `app/src/main/AndroidManifest.xml` | Permissions, activities, services. Must never request `INTERNET` |
| `tests/java/CoreTest.java` | Unit tests for `core/` (protocol, decoders, analysis), run by `tests/run_tests.sh`; `FinderTest.java` (Find my ring), `WatchTest.java` (the Withings watch) and `ForecastTest.java` (the period prediction methods and their backtest, issue #383), `BatteryTest.java` (Today's battery rows, `core/DeviceBattery`), `DayLineTest.java` (Today's Your day line: its decision tree, the line bank's rules, no line again within 30 days) and `TodayTest.java` (the order of Today's cards, `core/TodayCards`; the equal badge grid, `core/Grid`; the status line of each Settings section) and `LifeTest.java` (the life factors of `core/LifeTags`, issue #292: keys, chips, own tags, several days, texts, CSV columns, demo tags; and `core/LifeTimes`, issue #435: which tags take a time, the lengths, the band across midnight and clock changes, the heart rate during it, the demo's times), `TrendsTest.java` (Trends' weeks, months and years, the middle half, bedtimes across midnight and this month against the last, `core/analysis/Trends`, issue #374), `RingsTest.java` (other rings, `core/rings`, issue #418: each family from made up advertisements, Withings found as before, the Device check's lines and report for a ring, `Forbidden`, the `RingDriver` contract on a fake driver) and `LayoutTest.java` (the tiles of every tab, `core/Layout`: keys, the merge of a saved order with the standard one, folds, the drag's landing place, the edit session's draft in `core/LayoutDraft`, the chart device choices of `core/ChartDevices` and their draft, #505) run after it |
| `tests/pipeline/` | End to end test of `data/` on the JVM, with small stand ins for Android classes (`shim/`), run by `tests/run_pipeline.sh`; `TrendsPipelineTest.java` (Trends' values per day for the ring, the watch and the phone, screen time per day, the demo year, 3 years under 1.5 s) runs after `PipelineTest`, then `ExportPipelineTest.java` (the daily CSV's zone of each day, read at once and one day at a time, with the same answers), then `EffectPipelineTest.java` (life factors phase 2, `data/LifeEffects`: the demo's clear, not clear yet and too few factors, reading changes nothing stored, the kept result, a tag or a left out time works it out again, phase 3's line beside today's readiness after the demo's Alcohol and none after a day without tags, 3 years under 1 s; the period tracker's factors of the demo and an own tag's made day in the zone given, issue #383), then `TempPipelineTest.java` (the temp copies in the cache) and `RestorePipelineTest.java` (issues #359, #501, #407, and #505's chart choices in a backup: the one file copy helper byte for byte and where it is used, the shared reader's values against the old line, every row of every log table after a restore of this version and of schema 14 and 11, twice, and stopped at each merge step; the period card's Undo forgotten after Delete all, a restore and going back), then `UnreadablePipelineTest.java` (issue #537, `data/SafeRead`: a readable history gives the plain report, raw lines and last worn; without the nights or events table and with a damaged file the reads return the error and the page's sentence, nothing stored changes, the damaged file is kept), then `EventsPipelineTest.java` (storing the ring's events: each distinct event once, a second copy inserts none, no compiled statement left open, the time record tags 66 and 133 from one constant, `EventCodec.ANCHOR_TAGS_SQL`, the same rows counted as by the typed list) |
| `tests/check_privacy.sh`, `tests/check_version.sh` | Fail if the app gains network access or tracking code, or if the version is typed instead of counted or a change note is malformed |
| `tests/java/SoundTest.java` | The sleep sound detector of `core/analysis/SoundDetector` (issue #380: made up audio, sounds, snoring, coughs, clips, gaps) and phase 1b's `core/SleepSounds` (the microphone test's levels and threshold, bedtime and stop time, retention choices, texts, WAV, demo tones) and `core/analysis/AudioRing`, and phase 1c's `core/SoundMarks` (the Sounds strip's readout, the marks a touch reads, the listening spans, the marks outside the sleep window, the timeline rows, the zone and the clock), run at the end of `tests/run_tests.sh` |
| `tests/java/LinkWaitTest.java` | The Bluetooth answer wait of `core/LinkWait` (issue #231): an answer in time, a drop while waiting ends within a quarter second, a link already gone, an answer before the drop wins, the whole timeout without a drop, an interrupt, how the two texts are sorted and retried; with real queues and threads, run at the end of `tests/run_tests.sh` |
| `tests/java/CounterCheckTest.java` | Look first at the ring's counter, `core/CounterCheck` (issues #66, #106, #134: the reply against the cursor and the lowest held back counter, counter against clock, every attempt of a sync compared with the sync before, the stored note and its edge cases, the texts), the plain sentence for a download whose every event was held back (`SyncError`, #106, not tried again within the sync), the same events, cursor and batches from a made up legacy ring as on dev before (only the #106 stop's words differ), and the two places in `RingManager` pinned in the source; run by `tests/run_tests.sh` after `HandTest` |
| `tests/java/RingConnectTest.java` | Connecting and logging in to the ring, `core/RingConnect` (issues #241, #534, #232): a scanned ring that refuses the key left out at most twice (the saved ring's refusal at once), the text after that, last heard only for the saved ring, bonding only when a person started the task, the new sentences and kinds of `SyncError`, the factory reset's refusals without serials in the log; from the source, every task on the ring uses the one helper, no log call in `ble/`, `sync/` or `data/` writes an address, name or serial, and the background plan reaches `GattLink.open`; run at the end of `tests/run_tests.sh` |
| `tests/java/HandTest.java` | Nights entered by hand, `core/HandNight` (issue #427: the bar's times, snap, midnight, the clock change nights, wake marks, default times, the night and its partial score, readiness, when Today asks, the device against by hand choice), run at the end of `tests/run_tests.sh` |
| `tests/ble/` | Code of `ble/` on the JVM with small stand ins for Android's Bluetooth classes (`tests/ble/shim/`, their own output folder): `GattTest.java` (the shared write and close calls of `ble/Gatt`, #456) and `WatchChannelTest.java` (the Withings sync channel of `ble/WatchChannel`: the Steel HR's two look ups first and nothing else, another part only without it; the watch sync's open steps pinned from the source; issue #469), run at the end of `tests/run_tests.sh` |
| `tests/java/TourTest.java` | The short tour, `core/Tour` (issue #453: the steps, their parts and tabs, Next and Back past parts not on screen, the demo's ending, when it starts by itself, plain texts), run at the end of `tests/run_tests.sh` |
| `tests/java/SyncProgressTest.java` | What the screens show of a running sync, `core/SyncProgress` (issue #478: the ring's line and rough percent, the watch's step n of N and its data percent, the throttle), and that it is display only (WatchTest's made up watch gets the same bytes in the same order with and without it; the ring sink's storing lines and the watch sync's guarded calls pinned in the source), run at the end of `tests/run_tests.sh` |
| `tests/coverage.sh` | Runs the JVM suites with JaCoCo and writes the coverage report and badge files |
| `tests/java/BaselinesTest.java` | The readiness baselines of `core/analysis/Baselines` (issue #292, phase 1.5): bit for bit what the old inline code of `data/Analyzer` gave, on 2000 seeded made up histories, the windows and the minimum of 3, and `Baselines.usual` (the median of the 30 nights before, for phase 2; readiness's temperature keeps its minimum of 3 whatever `FactorEffect.USUAL_MIN` becomes, #443); compiled on its own line and run after CoreTest by `tests/run_tests.sh` |
| `tests/java/EffectTest.java` | Life factors phase 2 (issue #292), `core/analysis/FactorEffect`: on made up histories a strong effect clear, none not clear, ten factors without an effect and a factor on almost every day rarely clear, a 10 % effect found, factors logged only before the 365 days without a row, the minimums at their edges, the seed, whole weeks, the overlap, several days, left out nights, missing values, the usual's minimum, the first day that counts, the period tracker's factors, the demo's made up year of tags, the texts, 3 years under 500 ms; snoring as a fifth measure (#380 phase 2: clear and not clear, minimums in listened nights, its usual from listened nights only, the ring measures and rows bit for bit as without it, its texts); run at the end of `tests/run_tests.sh` |
| `tests/java/DaySummaryTest.java` | The sentences of the tabs, `core/analysis/DaySummary` (issue #293, phase 0b): the Readiness headline, the readiness and sleep debt line under Today's day line, each body signal's "usual" line and its colour (5 % from the usual), against a copy of the code `ui/Pages` ran before, on seeded made up days, and pinned for each kind of day; the line and digest note of Previous day activity (issue #117: below, about, above, over twice, the band and rounding edges, missing numbers); compiled on its own lines by `tests/run_tests.sh` |
| `tests/java/BothDevicesTest.java` | Ring and watch worn together, `core/BothDevices` (issue #505, phase 1a: the sources and the watch's other night kept on the day with every shown field the same, nights paired by overlap with the clock change nights, another zone and a watch night ending after 18:00, step totals only when both were worn an hour, the worn hours hint, the value of two series at a time with left out times) and the Steps tile's note of #370; run by `tests/run_tests.sh` after `DaySummaryTest` (it reuses WatchTest's made up days) |
| `tests/java/BothDevicesTest.java`, phase 1b1 | The same test for the charts with Main device, Ring, Watch or Both (issue #505, phase 1b1): what each choice draws (`BothDevices.lines`), the numbers the same for every choice on WatchTest's days, both heart rates of the day and of paired nights (`otherNightHeart`), the axis over two nights, the touch readout at the 30 minute reach and in left out times |
| `tests/java/BothDevicesTest.java`, phase 1b2 | "Sleep depth through the night" with Main device, Ring, Watch or Both (issue #505, phase 1b2, `core/BothStages`): when the chips show (both nights measured and paired), what each choice draws on the ring's and the watch's page, the stage at a time, the readout word for word (a Steel HR's "light and REM", outside a night, left out times), many short ring wakes kept, the card's numbers of both nights the same for every choice (fails when drawing changes a night), and the night heart rate's chips only with the ring's heart rate too (review of #547) |
| `tests/java/DeviceValuesTest.java` | Which device counts for each value, `core/DeviceValues` (issue #505, phase 2a): the saved text (Best for each, rows, unknown entries left out, a tap on a top chip dropping the rows that now equal its default), every top choice times every set of devices times every row for sleep and the heart rate of the day (210 cases, the default choices give the main device of before), the night through `nightFrom` on all 8 night combinations (840 checks), WatchTest's 15 days (its 30 fingerprints) through `MainDevice.of` (the default choices give every field and line of before, a row moves only its own value, a forgotten watch with rows saved gives the ring's day) and the fold's texts; run by `tests/run_tests.sh` after `BothDevicesTest` (it reuses WatchTest's made up days) |
| `build_apk.sh` | Builds and signs the APK without Gradle (used by CI) |
| `build.gradle`, `settings.gradle`, `app/build.gradle`, `gradle.properties`, `gradle/` | Gradle files for Android Studio (no wrapper script committed; CI does not use Gradle) |
| `.github/workflows/` | CI: `build.yml` (tests, APK, releases), `emulator.yml` (Android 14 screen test and screenshots), `codeql.yml` (security scan) |
| `.github/scripts/screens.sh`, `.github/scripts/badge.sh` | The emulator script that opens every screen with demo data; the README badge publisher |
| `.github/ISSUE_TEMPLATE/`, `.github/PULL_REQUEST_TEMPLATE.md` | Templates for issues (bug, idea) and pull requests |
| `docs/` | This guide and the architecture notes |
| `tests/java/TrendChangeTest.java` | Trends phase 2, `core/analysis/TrendChange` (issue #374): a known step found within a week of its date, the false alarm rate across all measures without a change, two steps, the events on the time axis, phase 3's marks of a life factor (only the picked one, on every other measure, one per period, never in a sentence) and no test on cycle, period and life measures; the events on the sleep sounds' charts and a step in snoring (#380 phase 2); run by `tests/run_tests.sh` after `TrendsTest`. Sleep sounds phase 2 (#380) in `TrendsTest`: Sounds and Snoring, a month without listening a gap, a quiet night 0, the readout with the time listened, the chips only with a night, their sentences; in `SoundTest`: the nights that count per day (`core/SoundNights`: stopped and an hour listened, gaps taken off, deleted sounds counted, two nights of a day, the day in the night's zone, the marks of a night); in `TrendsPipelineTest`: the demo's night listened, nights too short or still running as gaps, a quiet night 0, a night noted in Tokyo, the stamp, reading changes no sound row or clip file, 3 years with a night listened every other night; in `EffectPipelineTest`: snoring clear after Alcohol on made up nights listened, the ring measures as before any night was listened, a running night not counted. Phase 3 in `TrendsTest`: cycle and period length filed by their start, a cycle across New Year, two in a month, a left out one hollow and not in the mean, the cycle and period lines, the axis up to today, the days with a life factor per week, month and year with days so far, a gap month, own tags, a factor before the first day, the Life group's this month against the last; in `TrendsPipelineTest`: the demo's cycles and year of tags, reading changes nothing stored, a tag moves the stamp, 3 years with daily tags |
| `tools/make_icon.py` | Draws the icon (launcher, themed, notification, `docs/images/icon.svg` and `.png`) from one shape; run it after changing the icon |
| `changes/` | One note per user visible pull request; they count the version and become the release notes (see `changes/README.md`) |
| `CHANGELOG.md` | User facing changes up to 1.28 |
| `tools/version.sh` | Prints the version, counted from `changes/` |
| `README.md`, `CONTRIBUTING.md`, `SECURITY.md` | For users, contributors, and security and privacy |
| `LICENSE`, `NOTICE` | AGPL 3.0 or later (releases before #653 were MIT); credits for the ported open_oura and open_health code, and the list of code copied from other projects |
| `CLAUDE.md` | Rules and context for Claude sessions working on the repository |
| `tests/java/WatchIndexTest.java` | The Watch page's per day lookups, `core/withings/WatchDays.Index` (the night, the steps per hour, the battery drop), against a copy of the code before they were worked out once: every day of three made up years with trips and clock change days gives the same answers, and a tap only looks its day up; run at the end of `tests/run_tests.sh` |
| `tests/java/LiveTimersTest.java` | The timers of a Live session, `core/LiveTimers` (issue #233): each timer pinned by its numbers and at its edge, a copy of the inline code `startLive` had before giving the same steps on 1000 made up sessions with passes of 0.5 to 3 s, and the "No pulse" hint exactly once at the first pass after 45 s, where the old window missed it or posted it twice; run at the end of `tests/run_tests.sh` |
| `tests/java/BackupCryptTest.java` | The encrypted backup format, `core/BackupCrypt` (issue #506, step 1): round trips of 0 bytes, 1 byte, 1 MB, 1 MB + 1 and 64 MB made on the fly in a time limit, cuts at every byte and at every chunk edge, a flipped byte in each part of the header and in each chunk, chunks swapped, dropped or appended, wrong password and key, garbage headers, a producer or a disk that fails while writing (no file that looks complete, no chunk sealed twice), reads after a refused chunk, the rounds' upper bound, two files of one key, the password record reused, the rounds read from the header (the default 600 000 once), and known answer vectors for PBKDF2 HMAC SHA 256 (RFC 7914, UTF-8 of wide characters, the provider's own answers), HMAC SHA 256 (RFC 4231) and AES-256-GCM (McGrew and Viega cases 13 to 16); run at the end of `tests/run_tests.sh` |

## Building

* **Android Studio:** open the folder, let Gradle sync, then *Build > Build APK(s)*. Release builds are
  signed with the debug key so they install; that APK cannot update a release from GitHub. This path is
  not tested in CI; if it breaks, `build_apk.sh` is the reference build.
* **Command line, no Gradle:** `./build_apk.sh` produces `build/OpenRing.apk`. It needs a JDK (javac,
  jar, keytool), `zip`, the Android build tools (aapt2, d8 or dx, zipalign, apksigner) and an `android.jar`
  (API 34). It finds them in `$ANDROID_HOME` or `$ANDROID_SDK_ROOT`; otherwise install the tools (Ubuntu:
  `sudo apt install aapt apksigner zipalign dalvik-exchange`) and point `ANDROID_JAR=/path/to/android.jar`
  at the platforms/android-34 folder of any Android SDK (the apt packages do not include it). Without `KEYSTORE=...` it creates a local
  `release.keystore` (ignored by git); only the owner's key can produce updates for installed releases.
* **GitHub:** every push builds an APK and attaches it to the workflow run.

## Testing

Run all of them before every commit; CI runs them too.

```
./tests/run_tests.sh       # protocol framing, auth, history drain, decoders, staging, scores, sleep pattern
./tests/run_pipeline.sh    # storage, dating, interrupted sync, analysis, backup, sleep history, demo data
./tests/check_privacy.sh   # no INTERNET permission, no networking, analytics, ads or crash reporting code
./tests/check_version.sh   # the version is counted, change notes are well formed
./tests/coverage.sh        # the two JVM suites again, with a coverage report (optional locally)
```

**Coverage:** `./tests/coverage.sh` runs both JVM suites with JaCoCo and writes
`build/coverage/summary.md` (table per package), `build/coverage/html/` (line by line) and the badge
files. It measures the code the JVM tests can run (`core/`, `data/`); `ui/`, `ble/` and `sync/` need
Android and are covered by the emulator test and real rings, the summary says how much that is. CI runs
the tests through this script, shows the table in the run summary and keeps the HTML report as the
`coverage-report` artifact. When you add logic, add tests until its package stays at or above its
current coverage.

**Badges:** on `main`, CI writes small status files to the branch `badges` (`tests.json`,
`coverage.json`, `screenshots.json`, `summary.md`) that the README badges read through shields.io
(`.github/scripts/badge.sh`). The screenshots badge shows *generating* while the emulator runs.

`run_pipeline.sh` downloads sqlite-jdbc and org.json into `tests/.deps/` on its first run (JaCoCo too,
for the coverage script). All three are fixed versions: sqlite-jdbc and JaCoCo are checked by SHA-256,
org.json is the release tag `JSON_TAG` of stleary/JSON-java with its commit `JSON_COMMIT` (to update,
change both in `run_pipeline.sh`; an older clone is replaced on the next run). Every folder and file
the pipeline test creates goes into one run folder under `$TMPDIR` (or `/tmp`) that is removed at the
end, also after a failure; run with `KEEP_TEST_DIRS=1` to keep it for debugging. The demo is built for
yesterday's date, so what lands on which demo day changes daily; `DEMO_DATES=60 ./tests/run_pipeline.sh` runs only the
date dependent demo checks, once for each of the 60 days up to yesterday (issue #354; the other suites follow as usual). It compiles a
fixed list of `data/` files; when you add a file there that the pipeline needs, add it to the list.

**On Android:** `emulator.yml` runs for the release pull request into `main`, pushes to `main` and runs by hand (owner, 20 November: pull requests into `dev` skip it, the check passes at once). It installs the APK on an
Android 14 emulator, opens every screen with demo data and fails on any crash. Its screenshots are
pushed to the branch `screenshots` (from `main`, used by the README) or `screenshots-preview` (from
the release pull request and runs by hand). Pull requests from forks get the screenshots as the `screenshots`
artifact of the run.

On `screenshots-preview` each pull request has its own folder `pr-<number>/`, with `HEAD.txt` naming
the commit the pictures show; the root holds the latest run of any pull request and `LATEST.txt` says
which. `.github/scripts/publish_screens.sh` pushes them: it replaces only that folder, retries when
another pull request pushed at the same moment, drops the folders of closed pull requests (and of
deleted branches, for manual runs in `branch-<name>/`), and only warns if the preview cannot be pushed,
so a preview never turns the check red (the README pictures on `main` still fail loudly). Without
screenshots (the emulator failed before the screen test) it does nothing. `screens.sh` fails when two
shots are the same picture (`.github/scripts/same_shots.sh`); `tests/test_ci_scripts.sh` (run by
`run_tests.sh`) tests both scripts against a local repository.

The emulator uses the plain Android image (no Google apps) with 4 GB of memory; if a system "isn't
responding" dialog appears, the script taps *Wait*, and it fails if the dialog stays, so the README
pictures are never replaced by spoiled ones. Every adb call in `screens.sh` has a time limit (6 minutes for the boot, 3 for the install, 1 for
every other call, issue #278) and the emulator step stops after 30 minutes (the job after 40, publishing the pictures has 5 and only warns, #324). The emulator run is skipped for a pull request into `dev` and for a release pull request that changes nothing under `app/`, `tools/`, `build_apk.sh`, `screens.sh` or `emulator.yml` (the check still passes), and `build.yml` builds pull request branches only once (its push trigger is `dev` and `main`); release notes have one line per change note (`.github/scripts/release_notes.py`), the full notes linked, so a stuck emulator fails with a line that
says so instead of hanging. A pull request into `dev` gets no pictures: when you add a screen or a
state worth seeing, add it to `.github/scripts/screens.sh`, and the pictures come with the release
pull request (or a run by hand on your branch); look at them then. The main screen accepts
these extras for automation:
`demo` (boolean), `tab` (0 Today, 1 Sleep, 2 Ready, 3 Activity, 4 Body, 5 Screen), `analysis`
(boolean, unfolds Further analysis), `period` (0 week, 1 30 days, 2 year, 3 all), `day` (yyyy-mm-dd),
`settings` (opens Settings at a card: `top`, `blocks`, `ring` (the Ring block opened, where Today's ring battery row leads), `profile`, `period`, `stages`, `watch`, `phone`, `screen`, `games`, `layout`, `backups` or `advanced`; `stages`, `watch` and `phone` open their Ring, Watch or Phone block first, `blocks` shows every section closed (as each time Settings opens), from the Ring block; every other card opens its own section first; with a card the page gets
an empty space at its end, so even the last card reaches the top), `finder` (boolean, opens Find my ring; in demo it shows a finished search walk), `finder_turn` (boolean, with `finder`: the demo's turn on the spot instead), `finder_start` (boolean, with `finder`: the screen before any walk), `finder_details` (boolean, with `finder`: the full last worn text and How it works opened), `finder_blink` (boolean, with `finder`: the demo's Make it blink counting down), `live` (boolean, demo mode only: opens Live with its made up readings), `live_spo2` (boolean, with `live`: blood oxygen on), `left_out` (boolean, demo mode only: leaves out the day before yesterday 13:00 to 17:00 in the demo file, issue #254), `unworn` (boolean, demo mode only: leaves out the day before yesterday 00:00 to 21:30 the same way, before the night that ends yesterday morning, a day off the finger, issue #240), `watch` (boolean, demo mode only: opens the Device check, once the Watch check, with its made up scan, issue #251), `watch_report` (boolean, with `watch`: picks the made up watch and shows its made up report), `device_ring` (boolean, with `watch`: picks the made up QRing ring and shows its report and the line of its family, issue #418), `device_oura` (boolean, with `watch`: picks the made up Oura ring, which the check leaves alone: its two lines, no report, issue #458), `key_unreadable` (boolean, demo mode only: the main screen's status line for a saved ring key this phone cannot read, issue #199), `period_edit` (boolean, demo mode only, with `tab` 4: opens the period tracker's day editor on Body for a day of the newest made up period; nothing is saved without a tap, issue #252), `badges` (boolean: opens the Badges page, issue #265), `period_ask` (boolean, demo mode only: the period cards show the question "Have your periods stopped?" with the demo's own numbers until it is answered; nothing is saved without a tap, issue #252), `period_rise` (boolean, demo mode only: Body's night temperature line opens touched on the first high night of the rise it marks, phase 2 of #252), `drip` (boolean, demo mode only: opens Import from drip with a made up drip file, `core/DripCsv.demo`, compared with the demo's log; the preview only, demo mode never imports, issue #252), `drip_correct` (boolean, with `drip`: opens Correct on the file's first short period), `watch_data` (boolean, demo mode only: opens the Watch page with the made up watch's data, issue #251 phase 1b), `main_device` (int, demo mode only: 0 ring, 1 watch, 2 phone, the main device as Settings picks it; it stays picked, issues #251 and #329), `devices` (int, demo mode only: 1 shows the tabs as for a person with only the watch, 2 only the phone; nothing stored, issue #373), `phone_ask` (boolean, demo mode only: Activity shows the card that asks for Physical activity instead of the demo's phone steps; demo mode never asks, issue #329), `watch_setup` (boolean, demo mode only: opens the Watch setup with every step done, issue #251), `watch_setup_part` (int, with `watch_setup`: 1 scrolls to the alarm, 2 to the hands), `watch_setup_hands` (boolean, with `watch_setup`: the hand calibration's controls, nothing sent), `card` (string, demo mode only, underscores for spaces: the main screen opens scrolled to the first text that starts with it, for shots of cards near the end of a long page, the watch statistics).

Two more extras for the period tracker: `period_how` (boolean, demo mode only: How it works opened on the Period card, in
Your cycles and on the night temperature card on Body; closed is the default, issues #252 and #363) and `period_month` (int,
demo mode only: the Period card's calendar opens this many months after the shown day's month, with the expected cycles there;
owner's feedback of 11 November on #252).

Four for Trends (issue #374; it only reads, so no demo mode needed): `trends` (int, opens Trends at a group: 0 Sleep, 1 Readiness,
2 Activity, 3 Body, 4 Screen, 5 Life (phase 3, only with a logged factor); with `day` the shown day, whose week, month or year opens
touched when it is an earlier one), `trends_measure` (int, a measure of `core/analysis/Trends`, for example 10 steps, 13 cycle length,
14 period length), `trends_period` (int, 0 weeks, 1 months, 2 years) and `trends_factor` (string, a life factor's key such as
`alcohol`: with `trends 5` the factor shown, with any other group the factor marked under the chart instead of None).

Two for Today: `battery_open` (boolean, demo mode only: the battery lines under the scores folded open, owner's wish of 17
November) and `day_line_why` (boolean, demo mode only: Why this line opened on the Your day card, each check of
`core/DayLine`'s tree; owner's wish of 16 November).

Two for the nights by hand (issue #427): `hand_night` (boolean, demo mode only: today and the day before yesterday show as without a
device night, nothing stored; Today asks for last night, and the demo's made up night by hand shows on the day before yesterday) and
`hand_entry` (boolean, demo mode only: opens the entry of a night by hand for last night with two wake marks, its times worked out
as at 09:00 of today whatever the hour, issue #458; nothing is saved without Save).

One for the short tour (issue #453): `tour` (int: 0 to 6 opens the tour at that step, 7 the demo's ending, the same as
Settings' Show the tour again with 0; -1 keeps the tour from starting by itself on this start, also in demo mode). `screens.sh`
sends `tour -1` with every `launch` and `launch_kept`, so no other shot is covered, and waits for the bubble before each tour shot; a later `--ei tour` on the same line wins.

One for the life factors: `life_more` (boolean, demo mode only: Today's row "What was today like?" opens with its More,
All factors and the ways on; issue #292). With `card WHAT_WAS` the row is at the top (also for a past day, "What was this day like?"); `card LIFE_FACTORS` opens
Sleep, Readiness or Body at their life factors card; `life_read` (int, demo mode only: Body's month view opens with the day
this many days before today read, as a touch would read it, in that day's month). `life_time` (boolean, demo mode only: "When and how long?"
opens on Today's row for Sauna, or the first chip that takes a time, on the day shown; nothing is saved without a tap; issue #435). Body's
heart rate chart of a day with a logged time has the content description "Heart rate of the day with your logged times", for a touch on its band. `life_effect` (string, demo mode only, a factor's key such as `alcohol` or `meditation`: Body's card Life factors and your
nights opens with that factor's row open and its chart touched on its newest night after a day with it; issue #292, phase 2). With `card
LIFE_FACTORS_AND` the card is at the top.

Two for sleep sounds (issue #380, phase 1b; demo mode never records): `sounds` (string, demo mode only: `consent` opens the text
before the first night, `test` the microphone test's made up result (nothing is recorded or saved), `list` the clip list of the
demo's night) and `sounds_start` (boolean, what the bedtime notification's Start sends: listening starts from the screen in front;
in demo mode it only says that demo mode never records). `settings` also takes `sounds` (the Sleep sounds part of the Phone block).
Phase 1c adds `sounds_mark` (boolean, demo mode only: the Sleep tab's Sounds strip under the stages opens touched on the demo's snoring
stretch, with its row and Play under the strip).

One for the tiles: `layout_reset` (boolean, demo mode only: every tab of the demo back in the standard layout before the
screen opens; `screens.sh` sends it with every `launch`, `launch_kept` keeps the layout of the steps before). `analysis` opens
Further analysis once without saving it.

**With a ring:** Settings, Help, *Data check and log* shows each step from ring to screen and the
Bluetooth log. The data check holds counts and dates only, so it is safe to share; raw events are not.

## Making a change

1. Open or pick an issue. For anything not trivial, write the design on the issue first: the cause
   (with file names), the proposal (numbers, texts), what it cannot do, the tests.
2. Branch from `dev` (`fix/issue-12-short-name`, `feature/...`, `docs/...`) and open the pull request
   into `dev`. Never commit to `dev` or `main`; `main` only takes releases from `dev` (see below).
3. Follow the existing style: Java 8 language level, 4 spaces, no libraries, UI in code with `Ui`
   helpers and `Charts` views, colors from `Ui`, explanations in `ui/Explain.java`.
4. User facing text: plain and short, explain every number, no dashes as punctuation (commas or
   brackets instead).
5. Add tests for logic. Keep `core/` free of Android imports.
6. Open a pull request with what changed, why, how it was tested, and `Fixes #N`. Check that the checks
   pass (Build APK, CodeQL; the emulator test runs only for the release into `main`, its preview
   screenshots are then in `screenshots-preview`, folder `pr-<number>`).

### Common tasks

* **New setting:** add a getter and setter in `data/Prefs.java`, the control in `ui/SettingsActivity.java`
  (inside the matching section card), and re-run the analysis (`Analyzer.runAll`) if it changes results.
* **New decoder for a ring event:** add the tag constant and decoder to `core/EventCodec.java`, a unit
  test with real bytes in `CoreTest`, then use it in `data/Analyzer.java`.
* **New chart:** add a view to `ui/Charts.java`; extend `Charts.Scrub` for touch readout.
* **Details that fold:** use `ui/Fold.java` (owner's wish of 17 November), never a toggle of your own: `Fold.card` for a
  section of Settings (title, one line status with the most used setting, chevron; `SettingsActivity.fold` keeps it open
  through a rebuild), `Fold.inline` for a row inside a card (How it works, Why this line, the battery lines on Today).
  Closed by default; the explanations of the numbers go inside.
* **Tiles (owner's wish of 18 November):** every card a page puts on a tab becomes a tile after the page is built
  (`ui/Tiles.arrange`, called by `MainActivity.render` after the page and the Trends card are built, so that card is a tile too): its caption becomes the header of a shared `Fold`, a tap folds it.
  Moving is an edit session (owner's wish of 20 November, extra `edit_layout` from Settings' Rearrange tiles): every tile gets a
  frame and a handle (drag to move, tap for a menu, also for TalkBack), Reset and Save replace Sync and Settings in the header,
  and changes stay in a `core/LayoutDraft` until Save (Back with unsaved changes asks). Folded score cards show a small dial (`Tiles.dials`, owner's wish of 21 November). The order and folds are
  saved per tab by a stable key (`core/Layout`: from the caption, or `Tiles.name` for a card without one or with a caption
  that changes), so give a new card a caption or a name; it then appears at its standard place for people who moved tiles.
  A card without a caption gets "note" and its first words up to the first number (`Layout.noteKey`); when those words can
  change (a date, a name, a count in words), give it a `Tiles.name`, as Activity's note on the days that count has.
  A tile in its standard state saves nothing (`Layout.fold`, `Layout.orderToSave`), so Settings' count agrees with the tabs.
  `Tiles.summary` sets the line a folded tile shows (its key number, `Layout.parts` leaves out missing values, empty for no
  line); without it the first big number of the card is used.
* **Today's order:** `core/TodayCards` (the scores, then Your day, so its sentence and line are on the first screen; the
  screen test fails when they are not, from the line `today first screen` that demo mode logs).
* **New game:** subclass `ui/games/Game.java`, add it to `GamesActivity.create` before the motion check (which stays last) and raise `COUNT`. Games live in Settings, card *Ring games* (issue #15).
* **Demo data:** `data/Demo.java` generates five weeks in the ring's own format; keep it realistic,
  it is what screenshots and visitors see. Before them it adds about 11 months of made up results only (`Demo.olderYear`, issue
  #374: copies of its own analysed nights and days at new dates, with a change built in), so Trends has a year; Re analyse all
  keeps them (`Demo.YEAR_UNTIL`, only in the demo file), and checks of the five weeks start after them. The five weeks are analysed
  before the year is added; after Re analyse all in demo mode their baselines include the year (readiness, temperature deviation,
  sleep debt and the symptom radar of the day summaries change, the nights do not). Keep its story too (a busy month, an easy last week, a short cold, a best
  night, quiet days and phone free evenings; issue #265), so it earns every kind of badge on any day (the pipeline test
  checks that). The tests' own histories (`Demo.history` without the story) stay exactly as before #265.

## Versions and releases

Nobody types a version number, so pull requests never conflict over one.

1. A pull request with a change people will notice adds **one** new file `changes/YYYY-MM-DD-short-name.md`
   with one to five bullets written for users (details in `changes/README.md`). Do not edit
   `CHANGELOG.md`, `build_apk.sh` or the version in `app/build.gradle`.
2. The version is counted: `tools/version.sh` gives `VERSION_CODE = 29 + notes`. The name (owner's
   decision, 3 November 2026): a stable release is 2.y (2.0, 2.1 ...: one up for each release with new
   notes, read from the release tags `v2.<y>`, `VERSION_CHANNEL=stable` on `main`), a nightly is 2.y.x
   (x the notes since the stable 2.y). Before the first 2.x release the old rule 1.(28 + notes) stays.
   `build_apk.sh` and `app/build.gradle` both call `tools/version.sh` (`tests/check_version.sh` fails
   otherwise). The About screen reads the installed version. Notes are
   never deleted or renamed, so the code only grows (Android refuses lower codes).
3. **Two channels.** Pull requests are merged into `dev`. Every push to `dev` replaces the pre-release
   **nightly** with a new APK signed with the release key, named "<version> nightly <commit>"; its notes
   list the change notes on `dev` that `main` does not have yet. For the owner and testers who want
   every change at once.
4. **Stable releases** come only from `dev`: the owner opens (or merges the open) pull request from `dev`
   into `main`. `release-gate.yml` fails for a pull request into `main` from any other branch (make
   its check `from-dev` required in the ruleset for `main`). When that merge adds a note to `main`,
   `build.yml` builds the APK signed with the release key (repository secrets `KEYSTORE_B64`,
   `KEYSTORE_PASS`), attests its provenance and publishes the GitHub Release `vX.Y`. Its notes are the
   change notes added since the last stable release, plus checksum and certificate. Versions that
   already have a release are skipped. A nightly and the stable release after it share the version
   code, so either can be installed over the other.

**Old branches are deleted by themselves.** `branch-cleanup.yml` runs after every closed pull request
and once a day (`.github/scripts/stale_branches.py`): it deletes a branch whose pull request was merged,
or closed without merging more than 14 days ago, as long as the branch still points at that pull
request's commit. It keeps `main`, `dev`, the screenshot and badge branches, every branch an open pull
request comes from or goes into (stacked pull requests), and branches without a pull request.

Changes without a note (docs, CI, a refactor nobody notices) publish nothing. Because a PR does not know
its final number, write "next version" in PR texts, not a number.
