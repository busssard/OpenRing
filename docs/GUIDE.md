# Open Ring user guide

What the app shows and where to find things. Parts marked *(in the nightly)* are only in the nightly
build for now and come to the stable release with the next one. Which devices work:
[DEVICES.md](DEVICES.md).

* [Install](#install)
* [Getting started](#getting-started)
* [The tabs](#the-tabs)
* [Find my ring](#find-my-ring)
* [Period tracker](#period-tracker)
* [Life factors](#life-factors) *(in the nightly)*
* [Settings](#settings)
* [If something does not show up](#if-something-does-not-show-up)
* [How the numbers are worked out](#how-the-numbers-are-worked-out)

## Install

Android 8.0 or newer.

1. Download the APK from the [latest release](https://github.com/busssard/OpenRing/releases/latest) on your phone and open it.
2. Allow your browser to install apps when Android asks (*Install unknown apps*), then tap **Install**.
3. If Play Protect warns you (it does for anything not from the Play Store): **More details**, then **Install anyway**.
4. If Android says the app is from an unverified developer, see below.

Updates install over the old version and keep your data.

**Stable or nightly:** the [latest release](https://github.com/busssard/OpenRing/releases/latest) is the
tested, stable version. The nightly (the newest pre-release on the
[releases page](https://github.com/busssard/OpenRing/releases)) has every change as soon as it is merged.
Stable versions are numbered 2.0, 2.1 and so on; a nightly after 2.1 is 2.1.1, 2.1.2 and so on. Either
installs over the other.

<details>
<summary>Android says "unverified developer"</summary>

This is Google's new check for apps from outside the Play Store. The setting below exists since
August 2026; Google plans to require it for apps from websites like this one in 2027 (a few countries
and app stores earlier). To install anyway, turn on one setting once:

1. Turn on the developer options: Settings, About phone, tap **Build number** seven times.
2. In Settings, System, Developer options, open **Apps from unverified developers** and turn it on.
   Android asks you to confirm that nobody is pressuring you.
3. Restart the phone, then wait one day. The wait is Google's protection against scam calls.
4. Go back to the setting, confirm with your fingerprint or PIN, and choose to allow it
   **always** (with 7 days, updates of Open Ring fail once the 7 days are over).
5. Open the APK again. Android warns once more, tap **Install anyway**.

The developer options can be turned off again afterwards. Menu names differ a little between phone
makers. Google's own description: [developer verification FAQ](https://developer.android.com/developer-verification/guides/faq).
</details>

<details>
<summary>Is it safe?</summary>

* The app has no internet permission, so Android blocks it from sending anything anywhere.
  [A check](../tests/check_privacy.sh) in every build makes sure that never changes.
* Every release APK is built by GitHub from this code after the tests pass. The release notes list
  its checksum, signing certificate and a link to the build, and it has a
  [provenance attestation](https://docs.github.com/en/actions/security-for-github-actions/using-artifact-attestations)
  (`gh attestation verify OpenRing-x.y.apk -R busssard/OpenRing`).
* Each change runs thousands of automated tests ([results and coverage](https://github.com/busssard/OpenRing/blob/badges/summary.md))
  and is scanned by [CodeQL](https://github.com/busssard/OpenRing/actions/workflows/codeql.yml). Each stable
  release is also tested on an Android 14 emulator ([runs](https://github.com/busssard/OpenRing/actions/workflows/emulator.yml)).
* All releases share one signing key, so nobody else can push an update to your phone.

More in [SECURITY.md](../SECURITY.md).
</details>

## Getting started

Tap **Get started**, then pick what you use: **Pair a ring** (Oura Ring), **Pair a watch** (Withings
Steel HR) or **Just this phone** (steps, screen time, period tracker). You can add the other device
later in Settings. Or tap **Just looking? Explore with demo data** to look around first. With both a
ring and a watch, the main device (chosen in Settings) gives the numbers and the other one fills the
time it was not worn. *(In the nightly)* on days you wore both, Sleep and Activity also show what each
one measured under the big number (for example "Ring 8,410, watch 9,120"). The heart rate charts on Body
and Sleep and the chart Sleep depth through the night get the choice **Main device**, **Ring**, **Watch**
or **Both**: Both draws the two over each other, and touch reads both at that minute. Your totals, stages
and scores stay the main device's, whatever you pick.

**With a watch:** remove the watch from the Withings app first. Allow Bluetooth access, enter your
profile (the watch gets it for distance and calories), then the watch setup finds, pairs and syncs it.

**With a ring:**

1. Allow Bluetooth access.
2. Enter age, sex, weight and height (used for calories, goals and age adjusted sleep targets).
3. Connect the ring. It only talks to apps that know its pairing key (32 characters). Three ways:
   * **Use my existing key**: the key the official Oura app uses; the official app keeps working too.
     Paste it with the **Paste** button. Tick *Install this key on a factory reset ring* only if the
     ring was reset since.
   * **Restore from a backup**: a backup file saved in Open Ring brings back the key and settings, a
     full backup also all history. A text file holding only the key works too.
   * **Pair and create a new key**: for a factory reset ring. The official app then stops working until
     the ring is reset again. To reset a Gen 3 or Ring 4 on its dock: take the ring off, put it back and
     wait 2 seconds, then flip the dock upside down until it glows blue, upright until red, upside down
     until purple, upright until yellow. Yellow means the reset started; blinking blue means done.
4. Back up the key the app shows you. It cannot be read back from the ring.

<details>
<summary>Where do I find the key of the official app?</summary>

* iPhone: make an unencrypted local backup and read `assa.sqlite` (table `ringconfiguration`, column `auth_key`).
* Rooted Android: `tools/android_oura_key_extract.py` from the [open_oura](https://github.com/Th0rgal/open_oura) project.
</details>

Keep the ring on its charger near the phone for the first sync, which copies the ring's whole history
and can take a while. Close the official Oura app during syncs; the ring accepts only one Bluetooth
link. Afterwards the app syncs when you open it (at most every half hour) and about every three hours
in the background (can be switched off in Settings). *(In the nightly)* the main screen shows how far
a sync got, and a short tour shows the main parts after the first sync.

## The tabs

The arrows at the top move between days; the main screen follows the newest day until you pick one.
Touch any chart with time on it (the night timeline, heart rate, trend lines, the screen time clock)
to read the exact time and value. *(In the nightly)* every tile folds with a tap on its title, and
Settings, Layout of the tabs lets you rearrange them.

* **Today:** your scores, a line about your day, the battery of your ring and watch, recent badges and
  Find my ring. With only a phone: steps and screen time.
* **Sleep:** the sleep score and its parts, sleep stages, a night timeline with every wake up, your
  recent nights, Further analysis with your last 30 nights and your average night. You choose how
  detailed the stages are (Settings); totals and scores stay the same. Nights keep the time zone you
  slept in, so a trip does not move your other nights. *(In the nightly)* enter a night you slept
  without a device by hand, and record sleep sounds (talking, snoring, coughs) with the phone; the
  clips stay on the phone and are never in a backup.
* **Ready:** the readiness score and its parts: last night's resting heart rate, HRV and temperature
  against your own usual values, and your recent sleep and activity.
* **Activity:** steps, active burn and the activity score with its parts. Workouts come from the
  watch. Steps from this phone fill the time the ring or watch was not worn.
* **Body:** heart rate through the day, HRV, skin temperature, blood oxygen and breathing rate over
  30 days, and the period tracker.
* **Screen:** your phone's screen time with a score, as a clock next to your sleep and as rows of the
  last days. Apps like maps can be left out. Phone use at night counts as awake (can be switched off).

*(In the nightly)* **Trends**, opened from Your months at the bottom of each tab, shows sleep,
readiness, steps, heart rate, temperature, screen time, sleep sounds and snoring, your cycle and life
factors by week, month or year over all your history, compares this month with the last, and marks
when a number stepped up or down and stayed there. A night the phone did not listen stays empty, it
never counts as quiet.

**Live** measures heart rate, HRV and blood oxygen on demand while its screen is open.

## Find my ring

Lost the ring at home? Find my ring (on Today, and in Settings, Ring) shows when it was last on a
finger and when this phone last heard it. Then walk around: a ring fills and the phone clicks faster
as you get closer. Turn on the spot with the phone against your chest and an arrow points to the
strongest signal. Or walk slowly through the room: a small map shows your path with the signal at
each spot, and a circle marks where to start looking.

It uses the ring's Bluetooth signal, so it tells warmer or colder, not metres; walls, blankets and
your body change it. The circle is an area of about a couple of metres, not a pin. The ring makes
no sound itself (the clicks come from the phone), and it only works while the ring has battery and
is within Bluetooth range.

## Period tracker

Shown when your profile says female, or switched on in Settings. Log a period with one tap. A calendar
shows the expected next period, your cycles over time sit next to the ring's night temperature, and a
reminder comes before the next period. The app finds the temperature rise after ovulation; this is an
estimate, not birth control. Your history can be imported from drip. Settings, Period tracker lets you choose
how the next period is estimated and shows how close each method was on your past cycles.

## Life factors

*(In the nightly.)* On Today, "What was today like?": tap what a day had (meditation, alcohol, caffeine
late, stress, a hard workout, sauna, friends, a holiday, illness, travel, your own). Hold a chip to add
when and how long; that time shows on the day's charts. Sleep shows what you logged before each night.
After enough days, Body shows how your nights went after each factor (HRV, lowest heart rate,
temperature, sleep score, and snoring on nights the phone listened), with a range and how sure that is. These are patterns in your own nights,
not medical advice, and no score changes. Life factors stay on this phone and are in your full backups.

## Settings

* **Ring:** your ring, Find my ring, pairing and the key.
* **Watch:** the watch, its battery and last sync, how often it syncs, the watch setup (alarm, hands)
  and the Device check (*Check a Withings watch*; in the nightly *Check a ring or watch*).
* **Phone:** steps from this phone and which device is the main one.
* **Profile and goals, Period tracker, Screen time** (apps left out, phone use at night).
* **Backup file** (the key, settings and all history in one file, for a new phone), **Automatic
  backups** (to a folder you choose) and **Export** (daily summaries as CSV, or the whole database).
  Backups are checked before they are saved.
* **Help and diagnostics:** the Data check and log, Re analyse all, *(in the nightly)* Show the tour
  again.
* **Advanced** (leave out a time someone else wore the ring), **Careful** (Delete all), **Ring games**
  (your ring as a game controller), **Updates** and **About**. *(In the nightly)* **Layout of the
  tabs** to rearrange and fold the tiles.

## If something does not show up

A sync that fails tries again by itself and then says in plain words what to try. If data is still
missing, open Settings, Help and diagnostics, **Data check and log**. It follows your data from the
device to the screen and shows the step where it stops, with a hint what to do. *Re analyse all*
works out everything already stored again, without a new sync. The data check contains no health
values, so you can paste it into a [bug report](https://github.com/busssard/OpenRing/issues/new/choose).

## How the numbers are worked out

Everything is calculated on your phone from what the device stores. Oura's formulas are not public,
so the scores are close to Oura's but not the same; deep and REM sleep are estimates.

**Not included:** workout detection from the ring, cardiovascular age, firmware updates. The ring's
steps are estimated from its activity, not counted.

* **Sleep stages.** When the ring sends its own stages (Gen 3 can), the app uses them. Ring 4 and
  Ring 5 send none, so Open Ring estimates a stage for every 30 seconds from heart rate, HRV and
  movement, with the rules of open_health. Sleep versus awake is reliable; deep and REM are estimates
  and have not been checked against a sleep lab. Oura's app uses a machine learning model trained on
  over 1,200 nights in sleep labs, which also uses temperature; Oura reports 79% agreement with a sleep
  lab for the four stages ([Oura blog](https://ouraring.com/blog/new-sleep-staging-algorithm/)).
  A Withings watch's nights use the watch's own stages.
* **Scores.** Each score is a weighted mix of its parts, with the weights open_health worked out from
  Oura's scoring engine. For sleep: total sleep 35%, restfulness 15%, and efficiency, REM, deep sleep,
  time to fall asleep and timing 10% each. How many points a part gives (for example for 7 hours of
  sleep) is not public, so those curves are our own, based on sleep research and Oura's help pages, and
  can be read in [the code](../app/src/main/java/app/openring/core/analysis/Scores.java). A part the
  device did not record is left out instead of lowering the score.
* **Your normal.** Readiness compares your resting heart rate, HRV and temperature with your own usual
  values. They become personal after about 14 nights; until then the app says so and early scores move more.
* **Known differences.** Where we know our count differs from Oura's, there is an issue, for example
  active calories ([#117](https://github.com/busssard/OpenRing/issues/117)) and sleep efficiency
  ([#107](https://github.com/busssard/OpenRing/issues/107)).

More detail for developers in [ARCHITECTURE.md](ARCHITECTURE.md#analysis).
