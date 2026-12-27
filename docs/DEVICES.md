# Devices

Every device Open Ring can talk to, and the ones people asked for. Each device is read directly over
Bluetooth, without the maker's account or app, and its data stays on your phone. The aim is that every
health device you own can be read this way, one by one. "In the nightly" means it is only in the
[nightly build](https://github.com/busssard/OpenRing/releases) for now.

## Rings and watches

| Device | Status | What Open Ring reads |
| --- | --- | --- |
| Oura Ring 4 | **Tested** on firmware 2.6.7, worn every day by the main tester ([#251](https://github.com/busssard/OpenRing/issues/251#issuecomment-6535845579)) | Heart rate, HRV, skin temperature, blood oxygen and movement (steps are estimated from it); sleep stages worked out by the app |
| Oura Ring 3 (Gen 3) | Should work, not tested yet (same Bluetooth protocol as far as known) | As Ring 4, and the ring's own sleep stages |
| Oura Ring 5 | Should work, not tested yet (same Bluetooth protocol as far as known) | As Ring 4 |
| Withings Steel HR | **Tested** with the owner's watch ([#251](https://github.com/busssard/OpenRing/issues/251#issuecomment-6797945803)) | Steps, heart rate, sleep (awake, light, deep), workouts, battery; sets the time, alarm and hands |
| Withings Steel HR Sport | Should work, not tested yet (same watch family as the Steel HR) | As Steel HR |
| Withings ScanWatch, ScanWatch Horizon, ScanWatch Light, ScanWatch 2, Nova | Being worked on ([#469](https://github.com/busssard/OpenRing/issues/469)). In the nightly the app tries to sync them like the Steel HR, not tested on a real watch yet | Planned: as Steel HR first, later ECG, blood oxygen and (ScanWatch 2, Nova) temperature |
| Garmin watches (Forerunner, Fenix, Instinct, Venu, vivoactive and others) | Being worked on ([#570](https://github.com/busssard/OpenRing/issues/570)): the plan is written, nothing is in the nightly yet. Pairing and reading need someone with a Garmin to test | Planned: steps and heart rate first, then sleep, HRV, blood oxygen, stress and breathing, read from the files the watch keeps |
| This phone | Works on Android 8.0 or newer (steps need a phone with a step counter) | Steps from the phone's own step counter, screen time |

A ring and a watch can be used together: the main device you choose in Settings gives the numbers,
the other one fills the time it was not worn. In the nightly, on days you wore both, Sleep and Activity
also show what each one measured, and the heart rate charts and the night chart let you pick Main device,
Ring, Watch or Both, so you can compare them. The numbers stay your main device's.

## Wanted

Rings are collected in [#418](https://github.com/busssard/OpenRing/issues/418). None of these can be read yet.
What is known about each one's protocol, and the order they are worked on, is on
[PROTOCOLS.md](PROTOCOLS.md) (for developers).
In the nightly, the Device check recognises the ones marked with a dot (•) and makes a report that
helps to build them.

* Ultrahuman Ring •
* Samsung Galaxy Ring •
* RingConn •
* Colmi, Yawell, KSIX and other rings of the QRing family •
* Rings of the Lefun family •
* Wellue O2Ring (Viatom) •
* Amazfit Helio • (likely out of reach: its key comes only from Zepp's servers, and Open Ring never
  goes online)
* Circular, Movano Evie
* WHOOP 4.0, 5.0 and MG (bands; their protocol is open, so they are on the list to build)
* Fitbit (likely out of reach: its link needs keys tied to the Fitbit account)

Something else? Open a Device request (below).

## How to help

**Your device is not on the list, or only wanted.** Open a
[Device request](https://github.com/busssard/OpenRing/issues/new?template=device_request.md). If you can,
run the Device check and paste its report:

1. Install the [nightly](https://github.com/busssard/OpenRing/releases) (the stable version checks
   only Withings watches).
2. Keep the ring or watch next to the phone.
3. In Open Ring: Settings, Watch, **Check a ring or watch**. Tap your device in the list.
4. Copy the report and paste it into the issue.

The report says how the device talks (its name, its Bluetooth services and how they are set up), never
what it measured, so it holds no health values.

**You own a device that should work but is not tested.** Try it and open a
[Device report](https://github.com/busssard/OpenRing/issues/new?template=device_report.md), also when
everything works: that is how a device becomes "tested". If something is missing, add the Data check
(Settings, Help and diagnostics, Data check and log, copy). It holds counts and dates, no health values.

Please never post raw data, database exports or screenshots of a real night: that is health data.
