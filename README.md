<img src="docs/images/icon.png" width="96" align="right" alt="Open Ring icon: a ring with an infinity sign cut into its band">

# Open Ring

Open Ring wants to become the app for tracking your health while keeping your data to yourself. It
reads smart rings and watches over Bluetooth, starting with the Oura Ring, and works everything out on
your phone: no account, no subscription, no internet. Your data never leaves your phone.

The aim is one place for all your health devices and notes, each read locally (see the
[roadmap](ROADMAP.md)). Hobby project, not affiliated with Oura or Withings, not a medical device.

**Website:** [busssard.github.io/OpenRing](https://busssard.github.io/OpenRing/), the short version
with pictures, and how to join in.

[![Download](https://img.shields.io/github/v/release/busssard/OpenRing?label=download&color=7c8cff)](https://github.com/busssard/OpenRing/releases/latest)
[![Tests](https://img.shields.io/endpoint?cacheSeconds=300&url=https%3A%2F%2Fraw.githubusercontent.com%2Fbusssard%2FOpenRing%2Fbadges%2Ftests.json)](https://github.com/busssard/OpenRing/blob/badges/summary.md)
[![Coverage](https://img.shields.io/endpoint?cacheSeconds=300&url=https%3A%2F%2Fraw.githubusercontent.com%2Fbusssard%2FOpenRing%2Fbadges%2Fcoverage.json)](https://github.com/busssard/OpenRing/blob/badges/summary.md)
[![Screenshots](https://img.shields.io/endpoint?cacheSeconds=300&url=https%3A%2F%2Fraw.githubusercontent.com%2Fbusssard%2FOpenRing%2Fbadges%2Fscreenshots.json)](https://github.com/busssard/OpenRing/actions/workflows/emulator.yml)
![Internet access: none](https://img.shields.io/badge/internet%20access-none-3fb950)

## Get it

* **Stable:** the [latest release](https://github.com/busssard/OpenRing/releases/latest), the tested
  version for everyday use.
* **Nightly:** the newest pre-release on the [releases page](https://github.com/busssard/OpenRing/releases),
  with every change as soon as it is merged, for people who like to try new things first.

To install, open the APK file on your phone, allow your browser to install apps when Android asks, then
tap **Install**. Android 8.0 or newer. Updates keep your data. You can go from stable to the nightly at any
time; back from a nightly to stable works once the next stable release is out. Play Protect warnings and the new "unverified developer" check are explained in the
[guide](docs/GUIDE.md#install).

## Devices

| Status | Devices |
| --- | --- |
| Tested on a real device | Oura Ring 4, Withings Steel HR |
| Should work, not tested yet | Oura Ring 3 and Ring 5, Withings Steel HR Sport |
| Being worked on (in the nightly) | Withings ScanWatch family |
| Wanted | Ultrahuman, Samsung Galaxy Ring, RingConn, Colmi and other budget rings |

No device at all? **Just this phone** counts your steps and screen time and has the period tracker.
Every device with its details: [docs/DEVICES.md](docs/DEVICES.md).

## What it can do

Screenshots show made up demo data. You can look around the same way: tap **Just looking? Explore with
demo data** when you start.

**Sleep.** Sleep stages, a night timeline with every wake up, your last 30 nights and your average night.
You choose how detailed the chart is; the numbers stay the same. Touch any chart to read the exact time
and value.

<img src="https://raw.githubusercontent.com/busssard/OpenRing/screenshots/sleep.png" width="45%" alt="Sleep tab: sleep score, recent nights and sleep depth through the night">

**Readiness and body.** Sleep, readiness and activity scores with the parts they are made of. Heart rate,
HRV, skin temperature and blood oxygen with their trends; readiness compares them with your own usual
values.

<img src="https://raw.githubusercontent.com/busssard/OpenRing/screenshots/readiness.png" width="45%" alt="Readiness tab: score, what readiness means and last night's body signals">

**Your phone.** Screen time as a clock next to your sleep, and steps counted by the phone itself.
They fill the gaps when the ring is off, and make the app useful without any device.

<img src="https://raw.githubusercontent.com/busssard/OpenRing/screenshots/screen.png" width="45%" alt="Screen tab: screen score and a clock of when the phone was used">

**Period tracker.** Log with one tap, see the expected next period and the temperature rise after
ovulation from the ring. An estimate, not birth control.

<img src="https://raw.githubusercontent.com/busssard/OpenRing/screenshots/body-period-calendar.png" width="45%" alt="Period calendar with logged, expected and fertile days">

**Find my ring.** Lost it at home? Walk around and the signal says warmer or colder, and a small map of
your path shows where to look.

<img src="https://raw.githubusercontent.com/busssard/OpenRing/screenshots/finder.png" width="45%" alt="Find my ring: signal strength meter and direction circle">

**New in the nightly:** trends over months and years, life factors (what a day was like, and how your
nights went after it), nights entered by hand, sleep sounds recorded by the phone, a short tour, and a
Device check that recognises other rings.

Every tab and setting is explained in the [user guide](docs/GUIDE.md).

## Privacy

The app has no internet permission, so Android blocks it from sending anything anywhere, and
[a check](tests/check_privacy.sh) in every build keeps it that way. Backups and exports are files on
your phone, where you put them.

## How to help

* **Your device is not supported yet?** Open a
  [Device request](https://github.com/busssard/OpenRing/issues/new?template=device_request.md) and attach
  what the Device check shows (see [devices](docs/DEVICES.md#how-to-help)).
* **You own a device that should work but is not tested?** Try it and tell us in a
  [Device report](https://github.com/busssard/OpenRing/issues/new?template=device_report.md), also when
  everything works.
* Something wrong, or an idea? [Open an issue](https://github.com/busssard/OpenRing/issues/new/choose).
  Never post health data: the Data check and the Device check hold none.

## For developers

* [ROADMAP.md](ROADMAP.md): where the app is going
* [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md): build, test, make a change, release
* [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md): how the app talks to the devices and analyses the data
* [CONTRIBUTING.md](CONTRIBUTING.md), [SECURITY.md](SECURITY.md) and [CLAUDE.md](CLAUDE.md) (rules for AI assisted work)

## Credits and license

Built on the reverse engineering work of [open_oura](https://github.com/Th0rgal/open_oura) and
[open_health](https://github.com/Th0rgal/open_health) by Thomas Marchand, cross checked with
[ringverse](https://github.com/ringverse/protocol/blob/main/oura/BLE.md),
[OpenStrap](https://github.com/OpenStrap/protocol), [BrightOura](https://github.com/gi-os/BrightOura)
and Gadgetbridge (protocol facts only, no code copied). The Screen tab's clock and day rows follow the
idea of [ScreenTime](https://github.com/markusfisch/ScreenTime) by Markus Fisch (no code copied).
AGPL 3.0 or later, see [LICENSE](LICENSE) and [NOTICE](NOTICE) (earlier releases were MIT).
