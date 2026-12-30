# Device protocols: what is known about every tracker

**One ring to track them all.** Open Ring wants to be *the* open, local app for health trackers: every ring,
watch and band that can be read without its maker's cloud, read on your phone and shown in one place. This page is
the shared knowledge behind that goal: for each device, what its Bluetooth protocol looks like, where that was
found, under which license, and how much work a driver would be. [DEVICES.md](DEVICES.md) shows people what works
today; this page is for whoever builds the next driver.

**Rules for using this page**
* Copying code: Open Ring is AGPL 3.0 or later from #653 on, so code under AGPL 3.0, GPL 3.0, GPL 2.0 or later, LGPL,
  MIT, Apache 2.0 or BSD (2 or 3 clause) may be copied (for example from Gadgetbridge and OpenStrap, both AGPL 3.0): keep the file's
  own copyright header and add the project to [NOTICE](../NOTICE) (project, link, license, copyright line, files).
  Code with no license, a noncommercial license (PolyForm Noncommercial) or GPL 2.0 only or the old 4 clause BSD (neither can be
  combined with AGPL 3.0) still gives facts only: UUIDs, message numbers and byte layouts, in our own words.
* A device is only "tested" once someone wore it with Open Ring ([DEVICES.md](DEVICES.md) links the proof).
* New findings go here (with the source and the date), so the next session does not search again.
* The Device check (Settings, Watch, *Check a ring or watch*, nightly only) makes a report that helps fill the gaps for
  unknown devices.

**Contents:** every project, library and export in one table (Projects and libraries, 28 December 2026), then rings (from the driver hunt of 19 November 2026, [#418](https://github.com/busssard/OpenRing/issues/418)),
then watches and bands (8 December 2026): Withings ScanWatch family, WHOOP, Fitbit, Garmin (21 December 2026).

Research for issue #418, 19 November 2026. Research only, no app code. Every protocol claim has a source link.
"Unknown" means I found nothing public, not that it is impossible.

How to read the licenses: Gadgetbridge is AGPL 3.0 ([LICENSE in the mirror](https://github.com/Freeyourgadget/Gadgetbridge)). Since #653 Open Ring is AGPL 3.0 or later too, so code from Gadgetbridge, from GPL 3.0 or GPL 2.0 or later projects and from MIT, Apache 2.0 or BSD (2 or 3 clause) projects may be copied, with the file's own copyright header kept and the project listed in [NOTICE](../NOTICE). Code with a noncommercial license (PolyForm Noncommercial), GPL 2.0 only and 4 clause BSD code (neither can be combined with AGPL 3.0) and repositories without a license still give facts only (UUIDs, opcodes, byte layouts), written in our own words. The notes on this page were written before #653, so where they say "facts only" next to AGPL or GPL, that is what was done then, not a limit now.

Prices: CHF from galaxus.ch where I could see them (19 November 2026), otherwise the launch price in the source. Popularity is a rough judgement from shop listings and press, not sales figures (none are public).

## Projects and libraries (28 December 2026)

Every open project, library and export that can help Open Ring read a tracker, in one table ([#655](https://github.com/busssard/OpenRing/issues/655)).
**A new source gets its line here, with the evidence** (link, license file, device list): the build run edits this
table in its pull requests, the other runs note a find in their own comment or bookkeeping and the build run adds it
(rule in CLAUDE.md). Licenses marked "checked" were read in the project's own license file on the date above. "Cited"
comes from the notes on this page or an issue: such code is copied only after someone has read the license file.
"Not checked" means nobody has looked yet, so it counts as facts only until someone does.

How Open Ring may use a source:
* **Copy code** (after [#653](https://github.com/busssard/OpenRing/issues/653)): AGPL 3.0, GPL 3.0, GPL 2.0 or later,
  LGPL, MIT, Apache 2.0, BSD (2 or 3 clause). The project goes into [NOTICE](../NOTICE) and the copied file keeps its
  own copyright header.
* **Facts only:** no license, a noncommercial license (PolyForm Noncommercial), GPL 2.0 only, the old 4 clause BSD
  (neither can be combined with AGPL 3.0), or unclear. UUIDs, message numbers and
  byte layouts, written in our own words.
* **Import:** another app's export, read locally on the phone.

| Project | Link | License | Devices covered | How Open Ring may use it | Evidence and issue |
|---|---|---|---|---|---|
| open_oura | [Th0rgal/open_oura](https://github.com/Th0rgal/open_oura) | MIT (checked) | Oura Ring 3, 4, 5 | Copy code (ported, in NOTICE) | Open Ring's ring support |
| open_health | [Th0rgal/open_health](https://github.com/Th0rgal/open_health) | MIT (checked) | Oura (scores and analysis, no device code) | Copy code (ported, in NOTICE) | Open Ring's scores |
| Gadgetbridge | [Codeberg](https://codeberg.org/Freeyourgadget/Gadgetbridge), [GitHub mirror](https://github.com/Freeyourgadget/Gadgetbridge) | AGPL 3.0 (checked) | QRing rings (Colmi, Yawell), Ultrahuman Ring Air, Amazfit Helio Ring (Zepp key), Withings Steel HR and ScanWatch, many Garmin watches and many more bands and watches (see its [device list](https://gadgetbridge.org/gadgets/)) | Copy code (after #653) | sections 1, 3, 6; [#418](https://github.com/busssard/OpenRing/issues/418), [#469](https://github.com/busssard/OpenRing/issues/469), [#570](https://github.com/busssard/OpenRing/issues/570) |
| colmi_r02_client | [tahnok/colmi_r02_client](https://github.com/tahnok/colmi_r02_client) | MIT (checked) | Colmi R02 and other QRing rings | Copy code | section 3.1 |
| qring fork | [qlam-ai/qring](https://github.com/qlam-ai/qring) | MIT (checked, the colmi_r02_client license kept) | QRing rings | Copy code | section 3.1 |
| colmi-r09 fork | [patmorli/colmi-r09-smart-ring](https://github.com/patmorli/colmi-r09-smart-ring) | MIT (checked, the colmi_r02_client license kept) | Colmi R09 (with temperature) | Copy code | section 5 |
| OpenCircuit | [perezjuanj/OpenCircuit](https://github.com/perezjuanj/OpenCircuit/wiki) | PolyForm Noncommercial (checked) | RingConn Gen 2, Gen 2 Air, Gen 3 | Facts only | section 3.2 |
| samsung-galaxy-ring-client | [jtmuller5/samsung-galaxy-ring-client](https://github.com/jtmuller5/samsung-galaxy-ring-client) | MIT (checked) | Samsung Galaxy Ring | Copy code | section 3.4 |
| SamsungOpenRing | [westmjeong-gif/SamsungOpenRing](https://github.com/westmjeong-gif/SamsungOpenRing) | MIT (checked) | Samsung Galaxy Ring (gestures) | Copy code | section 3.4 |
| smartring | [jphein/smartring](https://github.com/jphein/smartring) | AGPL 3.0 (checked) | Lefun rings | Copy code (after #653) | section 3.6 |
| viatom-ble | [ecostech/viatom-ble](https://github.com/ecostech/viatom-ble) | MIT (checked) | Wellue O2Ring, Viatom oximeters (live values) | Copy code | section 3.7 |
| o2r | [MackeyStingray/o2r](https://github.com/MackeyStingray/o2r) | GPL 3.0 (checked) | Wellue O2Ring (stored nights) | Copy code (after #653) | section 3.7 |
| YCBT SDK | [Gitee](https://gitee.com/mohan-slack/android-sdk) | MulanPSL 2.0 (cited) | rings built on the Yucheng SDK | Facts only (a binary library, no source to copy; as a dependency it needs the owner) | section 1 |
| withouthings | [DavidVentura/withouthings](https://github.com/DavidVentura/withouthings) | MIT (checked; section 6.1 said no license, a license file is there now) | Withings ScanWatch 2 | Copy code | section 6.1, [#469](https://github.com/busssard/OpenRing/issues/469) |
| OpenStrap protocol | [OpenStrap/protocol](https://github.com/OpenStrap/protocol) | AGPL 3.0 (checked) | WHOOP 4.0, 5.0, MG, generic heart rate straps; notes on the Oura Ring 4 | Copy code (after #653) | section 6.2 |
| WhoIsWhoop | [PedroMarMol/WhoIsWhoop](https://github.com/PedroMarMol/WhoIsWhoop) | no license file found (checked) | WHOOP | Facts only | section 6.2 |
| whoopsie-protocol | [zordhalo/whoopsie-protocol](https://github.com/zordhalo/whoopsie-protocol) | no license file found (checked) | WHOOP | Facts only | section 6.2 |
| openvitals | [tohmsc/openvitals-public](https://github.com/tohmsc/openvitals-public) | no license file found (checked) | WHOOP | Facts only | section 6.2 |
| OpenWhoop | [openwhoop.vatsa.online](https://openwhoop.vatsa.online/) | MIT (cited) | WHOOP (in the browser) | Copy code once its license file is checked | section 6.2 |
| garmin-proto-lab | link to find | no license (cited, review of #571) | newer Garmin watches | Facts only | section 6.4, [#570](https://github.com/busssard/OpenRing/issues/570) |
| OpenGarmin | link to find | AGPL "as far as found" (cited on #570), not checked | Garmin watches (iOS port) | Facts only until checked | section 6.4, #570 |
| garmin_sync_ios, garmin-bridge | link to find | not checked | Garmin watches (iOS, Linux) | Facts only until checked | section 6.4 |
| ringverse protocol | [ringverse/protocol](https://github.com/ringverse/protocol/blob/main/oura/BLE.md) | no license file found (checked) | Oura Ring 4 | Facts only | credits in ARCHITECTURE.md |
| BrightOura | [gi-os/BrightOura](https://github.com/gi-os/BrightOura) | MIT (checked) | Oura Ring 4 | Copy code | credits in ARCHITECTURE.md |
| **Gadgetbridge export** | [Gadgetbridge](https://gadgetbridge.org/) | your own data file | every device Gadgetbridge reads (row above) | Import | [#654](https://github.com/busssard/OpenRing/issues/654) |
| **FIT files** | [Garmin FIT SDK](https://github.com/garmin/fit-javascript-sdk) | Garmin's own "FIT Protocol License Agreement" (seen in the SDK), terms not read yet | Garmin watches and many other watches and bike computers that save FIT files | Import, facts only until the agreement is read | [#570](https://github.com/busssard/OpenRing/issues/570) |
| **Health Connect** | [Android](https://developer.android.com/health-and-fitness/guides/health-connect) | Android 14 and newer: part of Android (`android.health.connect`, no library); Android 13: the `androidx.health.connect` library, Apache 2.0 (checked in the AndroidX source) | whatever other apps on the phone save there (steps, heart rate, sleep) | Import (Android 13 needs the library: owner question on #655) | [#329](https://github.com/busssard/OpenRing/issues/329) |
| **Oura export** | the Oura app's data export | your own data file | Oura Ring (the official app's numbers) | Import | [#294](https://github.com/busssard/OpenRing/issues/294) |
| **drip** | [drip](https://gitlab.com/bloodyhealth/drip) | GPL, its rules library AGPL (cited in `core/DripCsv`), version not checked | period log (no device) | Import (done: its CSV export) | [#252](https://github.com/busssard/OpenRing/issues/252) |

Blogs and write ups (smittytone, mrvar0x, jw-tech, David Ventura's blog and others in section 5) are facts only.

## 1. Summary table

| Ring | Price | Protocol family | Companion app | Protocol source | License of source | Pairing / auth | Data from the ring | Effort |
|---|---|---|---|---|---|---|---|---|
| Oura Ring 3 / 4 (reference) | Ring 4 CHF 253, Ring 5 CHF 399 (Galaxus) | Oura | Oura | Open Ring itself; [open_oura](https://github.com/Th0rgal/open_oura) (Ring 3 and Ring 5 tested) | MIT (open_oura) | Per ring AES key, written by our app on a reset ring, no cloud | Raw events: HR, HRV, temperature, SpO2, motion, ring sleep events | Done (Ring 5: small check) |
| Colmi R02, R03, R06, R07, R09, R10, R12 | CHF 40 to 57 (Galaxus R03 CHF 56.81, Digitec R02 about CHF 40) | QRing (Yawell / QC Wireless) | QRing | [Gadgetbridge docs](https://gadgetbridge.org/gadgets/rings/yawell/), [colmi_r02_client](https://github.com/tahnok/colmi_r02_client), [smittytone blog](https://blog.smittytone.net/2025/04/09/hoard-of-the-rings-colmi/) | AGPL 3.0 (GB), MIT (tahnok) | Open: no bond, no key | HR log, steps, sleep with stages (deep, light, REM, awake), SpO2, stress, HRV (newer firmware), temperature (R09 only) | Small |
| Yawell R05, R10, R11 | similar to Colmi | QRing | QRing | [Gadgetbridge docs](https://gadgetbridge.org/gadgets/rings/yawell/) | AGPL 3.0 | Open | as Colmi; R05 has temperature | Small (same driver) |
| KSIX Saturn, KSIX Smartring | CHF 42.50 to 50 (Galaxus) | QRing per the shop listing | QRing per [Galaxus](https://www.galaxus.ch/en/s1/product/ksix-saturn-black-smart-rings-53474652); KSIX also has its own ["KSIX Ring" iOS app](https://apps.apple.com/app/id6744636975) for the Saturn | none specific; QRing facts above | n/a | Open if QRing | HR, SpO2, stress, sleep stages (listing) | Small if it really uses QRing; check the box first |
| Other QRing rebrands (TCH QRing R20 and more) | 10 to 60 | QRing | QRing | [mrvar0x security write up](https://mrvar0x.com/2026/05/19/reverse-engineering-hidden-capabilities-in-smart-ring-ecosystems/) | blog, facts only | No PIN, no session auth, no binding check | HR, SpO2, sleep and movement logs | Small (same driver) |
| RingConn Gen 2, Gen 2 Air, Gen 3 | Gen 2 Air CHF 192, Gen 2 CHF 228 to 240, Gen 3 CHF 283 (Galaxus) | RingConn (manufacturer string "JZ_Tech") | RingConn | [OpenCircuit PROTOCOL.md](https://github.com/perezjuanj/OpenCircuit/wiki), [GB issue #4506](https://codeberg.org/Freeyourgadget/Gadgetbridge/issues/4506), [GB PR #6508 (draft)](https://codeberg.org/Freeyourgadget/Gadgetbridge/pulls/6508) | PolyForm Noncommercial (OpenCircuit), AGPL (GB) | LE bond "Just Works" plus a per connection challenge answered with an SM3 hash of the ring's own MAC; no cloud, no account | HR, HRV, SpO2, skin temperature, steps, raw PPG pages; no sleep stage labels (app computes them) | Medium |
| RingConn Gen 1 | CHF 82 to 242 (Galaxus, several colours) | probably RingConn, unconfirmed | RingConn | none found | n/a | Unknown | Unknown | Unknown (likely medium if close to Gen 2) |
| Ultrahuman Ring Air | CHF 300 to 305 (Galaxus) | Ultrahuman | Ultrahuman | [GB protocol page](https://gadgetbridge.org/internals/specifics/ultrahuman-protocol/), [GB device page](https://gadgetbridge.org/gadgets/rings/ultrahuman/), [GB PR #4602](https://codeberg.org/Freeyourgadget/Gadgetbridge/pulls/4602) | AGPL (GB code), website docs facts only | No vendor app needed to pair (GB); no auth documented | Records about every 5 min: HR, HRV, SpO2, min and max skin temperature, steps, activity, stress; no sleep | Small to medium |
| Ultrahuman Rare | luxury edition, price not checked | probably Ultrahuman, unconfirmed | Ultrahuman | none found | n/a | Unknown | Unknown | Unknown |
| Ultrahuman Ring Pro | USD 399 to 479 ([getchargerless](https://getchargerless.com/smart-ring-comparison)) | Unknown | Ultrahuman | none found | n/a | Unknown | Unknown | Unknown |
| Samsung Galaxy Ring | CHF 381 to 408 (Galaxus) | Samsung (Accessory Protocol based) | Samsung Health + Galaxy Wearable | [samsung-galaxy-ring-client](https://github.com/jtmuller5/samsung-galaxy-ring-client), [SamsungOpenRing](https://github.com/westmjeong-gif/SamsungOpenRing) | MIT (both) | LE Secure Connections "Just Works" bond; ring talks only to its bonded peer; single bond; app protocol plaintext | So far decoded: HR records (likely min, avg, max) and a raw ~139 Hz sensor stream; temperature, SpO2, sleep, steps not decoded | Large |
| Amazfit Helio Ring | CHF 116 (Galaxus) | Zepp OS (Huami) | Zepp | [GB Amazfit ring page](https://gadgetbridge.org/gadgets/rings/amazfit/), [GB server pairing](https://www.gadgetbridge.org/basics/pairing/huami-xiaomi-server/) | AGPL | Key issued by Zepp servers at first pairing in the Zepp app; encrypted session | GB: Zepp OS feature set (HR, sleep, SpO2, stress etc.), experimental | Large, and blocked unless the person brings the key |
| Circular Ring 1, Slim, 2 | Slim USD 259 ([smartringsreviews](https://smartringsreviews.com/best-smart-rings-no-subscription/)) | Unknown | Circular | none found | n/a | Unknown | Unknown | Unknown (needs our own capture) |
| Movano Evie | US only | Unknown | Evie | none found | n/a | Unknown | Unknown | Not worth it (see below) |
| Luna Ring (Noise) Gen 1, 2 | listed on Galaxus, out of stock; Luna Ring 2.0 USD 300 | Unknown (Ambiq chip, [Ambiq](https://ambiq.com/news/noise-and-ambiq-collaborate-to-catalyze-a-transformative-lifestyle-shift-with-the-new-luna-smart-ring/)) | Luna | none found | n/a | Unknown | Unknown | Unknown |
| boAt Smart Ring Active / Active Plus | budget, India | Unknown | [boAt Ring](https://apps.apple.com/us/app/boat-ring/id6451240947) (Imagine Marketing) | none found | n/a | Unknown | Unknown | Unknown |
| Rogbid SR08, SR10, SR16 | SR16 USD 79.99 ([Notebookcheck](https://www.notebookcheck.net/Rogbid-s-new-79-99-smart-ring-launches-with-titanium-shell-and-display-to-rival-premium-health-trackers.1161225.0.html)) | "keepfit" SDK (KRWatch / JYouPro) for the SR08 | KRWatch, JYouPro (per GB thread) | [GB PR #4665](https://codeberg.org/Freeyourgadget/Gadgetbridge/pulls/4665) (closed for a later "keepfit" PR) | AGPL | an `isAuth` check exists, scheme not described | battery, heart rate mode seen so far | Medium to large, unclear |
| Lefun rings (e.g. Ti-Vision) | about USD 10 | Lefun | Lefun Health | [jphein/smartring](https://github.com/jphein/smartring), [GB issue #4503](https://codeberg.org/Freeyourgadget/Gadgetbridge/issues/4503) | AGPL 3.0 | One time bond, no cloud | HR, SpO2, BP estimate; steps and sleep failed on the tested ring | Medium, low value |
| JRing app rings | under EUR 20 | JRing | JRing | [jw-tech blog](https://jw-tech.fr/en/blog/smart-ring-reverse-engineering) | all rights reserved, facts only | not described; data unencrypted | steps, distance, calories, live HR | Medium, little documented |
| Da Rings (Moyoung) rings | budget | Moyoung? unconfirmed | [Da Rings](https://apps.apple.com/app/id6443980625) (MO YOUNG LIMITED) | none for rings (GB supports Moyoung watches) | n/a | Unknown | Unknown | Unknown |
| Wellue O2Ring / Viatom ring oximeters | unknown here | Viatom | ViHealth | [viatom-ble](https://github.com/ecostech/viatom-ble), [o2r](https://github.com/MackeyStingray/o2r) | MIT (viatom-ble), GPL 3.0 (o2r) | none described | SpO2, HR, motion, perfusion index live; stored night sessions as files | Medium |
| TESLA Ring G55 (Tesla Electronics, no link to Tesla Inc.) | budget | Unknown | Ring TESLA ([App Store](https://apps.apple.com/pl/app/tesla-ring/id6502275906), INTER-SAT LIMITED) | none found | n/a | Unknown | ring offers sleep stages, HR, SpO2, HRV, stress, 7 days offline storage ([manual](https://datart.cz/document/1/3/3/doc_6817331.pdf)) | Unknown |
| Femometer Ring Air / Smart Ring Gen2 | about EUR 125 on Kickstarter | Unknown | Femometer | none found (GB supports only the Femometer Vinca II thermometer) | n/a | Unknown | Unknown | Unknown |
| Muse Ring One / Ring One 2 | crowdfunded | Unknown | Muse | none found | n/a | Unknown | Unknown | Unknown |
| Happy Ring (Happy Health) | US, FDA cleared | Unknown | Happy | none found | n/a | Unknown | Unknown | Unknown |
| Velia (formerly Iris) | crowdfunded | Unknown | Velia | none found | n/a | Unknown | Unknown | Unknown |
| Yucheng "YCBT" SDK rings | unknown | Yucheng (玉成) | unknown | [binary SDK on Gitee](https://gitee.com/mohan-slack/android-sdk) | MulanPSL 2.0 (binary aar) | Unknown | Unknown | Unknown |
| Xiaomi, Huawei, Honor rings | none on sale that I found | n/a | n/a | only rumours ([TechRadar on Xiaomi](https://techradar.com/health-fitness/xiaomi-is-working-on-a-smart-ring-and-it-could-come-with-a-groundbreaking-new-feature)) | n/a | n/a | n/a | n/a |
| Dreame rings | announced 2026 ([GSMArena](https://m.gsmarena.com/dreame_enters_wearables_market_with_ai_and_ecgenabled_smart_rings-news-70999.php)) | Unknown | Dreame | none found | n/a | Unknown | Unknown | Unknown |

## 2. What Galaxus sells (galaxus.ch, 19 November 2026)

The category page itself does not render without JavaScript, so this comes from the top lists and product pages that did load. The visible brand filters were RingConn, Oura, Luna Ring, Ultrahuman and Samsung ([category page](https://www.galaxus.ch/en/s1/producttype/smart-rings-3773)).

| Brand and model | Price CHF | Source |
|---|---|---|
| Oura Ring 5 | 399 | [top list](https://www.galaxus.ch/en/s1/producttype/toplist/relevance/smart-rings-3773) |
| Oura Ring 4 | 253 | same |
| RingConn Smart Ring Gen 3 | 283 | same |
| RingConn Smart Ring Gen 2 | 228 to 240 (Rose Gold variants 411 to 434) | same, [rating list](https://www.galaxus.ch/en/s1/producttype/toplist/rating/smart-rings-3773) |
| RingConn Smart Ring Gen 2 Air | 192 | top list |
| RingConn Smart Ring Gen 1 | 82 to 242 depending on colour and size | [product page](https://www.galaxus.ch/en/s1/product/ringconn-smart-ring-gen1-14-pale-gold-smart-rings-46474731) |
| Samsung Galaxy Ring | 381 to 408 | [product page](https://www.galaxus.ch/en/s1/product/samsung-galaxy-ring-13-silver-smart-rings-54181062) |
| Ultrahuman Ring Air | 300 to 305 (refurbished 208.59) | [brand list](https://www.galaxus.ch/en/s1/producttype/toplist/brand/smart-rings-3773/ultrahuman-140919) |
| Amazfit Helio Ring | 116 | [product page](https://www.galaxus.ch/en/s1/product/amazfit-helio-ring-8-sport-8-titanium-smart-rings-52727980) |
| Colmi R03 | 56.81 | top list |
| Colmi R02 | listed, out of stock | [product page](https://www.galaxus.ch/en/s1/product/colmi-r02-smart-ring-11-gold-smart-rings-46316723) |
| KSIX Saturn (QRing app per listing) | 42.50 to 50 | [product page](https://www.galaxus.ch/en/s1/product/ksix-saturn-black-smart-rings-53474652) |
| KSIX Smartring (QRing app per listing) | 43.90 | top list, [Galaxus DE page](https://www.galaxus.de/en/s1/product/ksix-smartring-black-m-size-10-10-black-smart-rings-52275566) |
| KSIX BSR01N07 | 50 | [product page](https://www.galaxus.ch/en/s1/product/ksix-bsr01n07-black-smart-rings-59848018) |
| Luna Ring | listed, out of stock | [product page](https://www.galaxus.ch/en/s1/product/luna-ring-smart-ring-10-lunar-black-smart-rings-56445919) |

So the Swiss shop offers three price classes: premium (Oura, Samsung, Ultrahuman, around CHF 300 to 400), middle (RingConn, Helio, CHF 116 to 283) and budget (Colmi, KSIX, CHF 40 to 57). The budget rings there all use the QRing app.

## 3. Protocol families

### 3.1 QRing family (Colmi, Yawell, KSIX, many rebrands)

* Makers: Gadgetbridge says the rings are made by Yawell and sold under the Colmi brand among others; the QRing app is published by Shenzhen Qingcheng Wireless Technology ([Gadgetbridge](https://gadgetbridge.org/gadgets/rings/yawell/), [Digitec review](https://www.digitec.ch/en/page/colmi-review-the-affordable-smart-ring-is-impressive-34966)). A security researcher says the same app ecosystem serves more than 90 brands ([mrvar0x](https://mrvar0x.com/2026/05/19/reverse-engineering-hidden-capabilities-in-smart-ring-ecosystems/)). Rule of thumb from tahnok: if the listing tells you to use QRing, the ring speaks this protocol ([colmi_r02_client](https://github.com/tahnok/colmi_r02_client)). Gadgetbridge warns that some Colmi R02, R03 and R06 units with other hardware and another app are not this protocol ([Gadgetbridge](https://gadgetbridge.org/gadgets/rings/yawell/)).
* Transport: a Nordic UART style service `6E40FFF0-B5A3-F393-E0A9-E50E24DCCA9E`, write `6E400002…`, notify `6E400003…` ([colmi_r02_client](https://github.com/tahnok/colmi_r02_client)). A second service `de5bf728-d711-4e47-af26-65e3012a5dc7` (write `de5bf72a…`, notify `de5bf729…`) carries the larger "big data" transfers such as sleep and SpO2 (Gadgetbridge constants, [mirror](https://github.com/Freeyourgadget/Gadgetbridge)).
* Framing: 16 byte packets, byte 0 is the command, bytes 1 to 14 data, last byte is the sum of the other bytes modulo 256 ([colmi_r02_client](https://github.com/tahnok/colmi_r02_client)). Multi packet answers carry an index and count ([smittytone](https://blog.smittytone.net/2025/04/09/hoard-of-the-rings-colmi/)).
* Commands seen in Gadgetbridge's constants: set time 0x01, battery 0x03, HR history 0x15, HR interval 0x16, SpO2 auto 0x2c, stress 0x36 and 0x37, HRV 0x38 and 0x39, activity 0x43, big data 0xbc with type 0x27 sleep and 0x2a SpO2, factory reset 0xff (never send). HR history: one request per day, 288 values at 5 minute steps ([colmi_r02_client](https://github.com/tahnok/colmi_r02_client)).
* Auth: none. No bond and no key ([qring fork](https://github.com/qlam-ai/qring)); the link is unencrypted ([smittytone](https://blog.smittytone.net/2025/04/09/hoard-of-the-rings-colmi/)); anyone nearby can sync and read stored data ([mrvar0x](https://mrvar0x.com/2026/05/19/reverse-engineering-hidden-capabilities-in-smart-ring-ecosystems/)). Good for us, bad for the wearer's privacy; our ring screen should say so plainly.
* Data: steps, HR, sleep with ring computed stages, SpO2, stress, temperature (R05 and R09 only), HRV on recent firmware; no firmware update in GB ([Gadgetbridge](https://gadgetbridge.org/gadgets/rings/yawell/)). The ring is a cheap accelerometer plus PPG; its stages are its own guess.
* History length: about 7 days at 288 HR values per day per a hobby reverse engineer ([blog](https://personal-site-2gk.pages.dev/blog/ring-reverse-engineering)); whether a sync deletes anything on the ring: unknown.
* Extra: atc1441 has done firmware research on this ring (ATC_RF03), referenced in the colmi_r02_client README.
* Effort: small. Fixed packet size, no crypto, a public MIT reference, a well tested GB driver for the facts, and testing hardware for CHF 40 to 57 at Galaxus.

### 3.2 RingConn (Gen 2, Gen 2 Air, Gen 3; Gen 1 unknown)

* Transport: service `8327ad99-2d87-4a22-a8ce-6dd7971c0437`, write `8327ad98…`, notify `8327ad97…`; a second service `1d14d6ee…` with two write characteristics of unknown role ([OpenCircuit](https://github.com/perezjuanj/OpenCircuit/wiki), [GB #4506](https://codeberg.org/Freeyourgadget/Gadgetbridge/issues/4506)). Manufacturer string "JZ_Tech".
* Framing: answers are the command id with the top bit set, then payload, then an XOR of all bytes; commands carry no checksum and end in a literal 00. Bulk pages 0x47 (PPG) and 0x4c (activity and sleep) are acknowledged page by page (OpenCircuit PROTOCOL.md).
* Auth: two gates. First an LE Secure Connections "Just Works" bond (no passkey, key made locally by ECDH). Then, each connection, the ring sends a one byte challenge; the answer is the last three bytes of SM3 over (XOR of the last three MAC bytes, challenge). SM3 is the public Chinese hash standard GB/T 32905. No cloud account, no app secret; a factory fresh Gen 3 worked before the official app was ever installed ([OpenCircuit](https://github.com/perezjuanj/OpenCircuit/wiki), [GB #4506](https://codeberg.org/Freeyourgadget/Gadgetbridge/issues/4506), [GB PR #6508](https://codeberg.org/Freeyourgadget/Gadgetbridge/pulls/6508)). We would write SM3 ourselves from the published standard (about 150 lines of plain Java, tested against the standard's test vectors).
* Data: HR, HRV, SpO2, respiratory rate, skin temperature, steps, battery; no sleep stage byte, stages are computed by the app ([OpenCircuit wiki](https://github.com/perezjuanj/OpenCircuit/wiki)). Gen 3 adds a vibration motor and a 100 Hz raw PPG mode (OpenCircuit PROTOCOL.md).
* Data safety warning: the history is a replayed stream and each acknowledged frame moves the ring's own cursor, so the official app may never get those records ([GB PR #6508](https://codeberg.org/Freeyourgadget/Gadgetbridge/pulls/6508)). People must choose one app per ring, and we must store a frame before acknowledging it.
* Effort: medium. Auth and framing are understood; the activity record layout is still partly open in both projects; staging is ours (we already do our own estimate for Oura).

### 3.3 Ultrahuman Ring Air

* Name `UH_` plus 12 hex digits. Service `86f61000…` (state: battery, charging, temperature) and `86f65000…` (write `86f65001`, notify `86f65002`), first byte is the opcode ([GB protocol page](https://gadgetbridge.org/internals/specifics/ultrahuman-protocol/)).
* Opcodes: 0x02 set time, 0x04 get records from an index, 0x07 and 0x08 oldest and newest index, 0x70 airplane mode, 0x98 reset that wipes data (never send), 0xD1 and 0xD2 power saving and SpO2 (descriptions conflict).
* Records: 32 bytes, about every 5 minutes (2 s in workouts): three timestamps, HR, HRV, SpO2, measurement type (100 means not on finger), min and max skin temperature as float32, activity, steps, stress. Index numbering resets after a soft reset ([GB protocol page](https://gadgetbridge.org/internals/specifics/ultrahuman-protocol/)).
* Auth: GB pairs without the vendor app; no auth or encryption is documented ([GB device page](https://gadgetbridge.org/gadgets/rings/ultrahuman/)). Support is experimental, merged March 2025, the maintainers do not own the ring ([GB PR #4602](https://codeberg.org/Freeyourgadget/Gadgetbridge/pulls/4602)).
* Data: no sleep from the ring (our own estimate from 5 minute records), no live mode in GB, firmware updates not supported.
* Effort: small to medium. The protocol is small and index based (fits our cursor model well), but testing hardware costs CHF 300 and documented firmware is one version (02.00.07.46). Ring Pro and Rare: unknown.

### 3.4 Samsung Galaxy Ring

* Bond: LE Secure Connections, ring is NoInputNoOutput, so "Just Works"; any central can bond, no Samsung secret. Unbonded centrals get a fixed refusal instead of the hello; the ring is described as single bond, so the phone must forget it first ([samsung-galaxy-ring-client protocol notes](https://github.com/jtmuller5/samsung-galaxy-ring-client)).
* Protocol: plaintext TLV over service `1b1b`; an `a7` identity exchange, a control protocol `01 01 <type> 01`, and data channels with a doubled tag byte (`0a0a` history, `0b0b` battery, `2020` where the app writes the Samsung account email in plaintext). History sync needs echoing a per message token ([same](https://github.com/jtmuller5/samsung-galaxy-ring-client)). Gesture channel 0x16 documented by [SamsungOpenRing](https://github.com/westmjeong-gif/SamsungOpenRing), which connects as a second client next to Samsung's app.
* Data decoded so far: HR records (three values, probably min, avg, max) and a raw ~139 Hz stream; timestamps are float32 in ring units not yet tied to wall clock; temperature, SpO2, sleep and steps not decoded ([same](https://github.com/jtmuller5/samsung-galaxy-ring-client)).
* Effort: large. The gate is open (good news), but most of the health records still need decoding, and owners would have to unpair from Samsung Health (single bond). Ring 2 is reported delayed to 2027 ([Android Central](https://www.androidcentral.com/wearables/samsung-galaxy-ring/galaxy-ring-2-rumors-no-2026-an-early-2027-reveal)).

### 3.5 Zepp OS (Amazfit Helio Ring)

* GB lists the Helio Ring as experimental, using the Zepp OS protocol; it needs a key ([GB](https://gadgetbridge.org/gadgets/rings/amazfit/)). The key lives on Zepp's servers, "there is no way to generate these keys locally"; unpairing in Zepp or a hard reset invalidates it ([GB server pairing](https://www.gadgetbridge.org/basics/pairing/huami-xiaomi-server/)). Zepp OS traffic is encrypted with a shared session key after auth (GB's `Huami2021ChunkedDecoder`, [mirror](https://github.com/Freeyourgadget/Gadgetbridge)). The same key scheme applies to the Helio Strap ([OpenCircuit](https://github.com/perezjuanj/OpenCircuit/wiki)).
* Effort: large (Zepp OS is a big multi service protocol) and blocked by default: our app has no internet, so the person would have to get the key with an outside tool. That is a partial path, not a first target.

### 3.6 Lefun, JRing, keepfit (other budget families)

* Lefun: service `0x18D0`, write `0x2D01`, notify `0x2D00`, requests start `0xAB`, answers `0x5A`, CRC8, one time bond ([jphein/smartring](https://github.com/jphein/smartring)). Service `e7fe` was seen on another Lefun Health ring, and GB's Lefun bracelet driver did not finish syncing it ([GB #4503](https://codeberg.org/Freeyourgadget/Gadgetbridge/issues/4503)). The tested ring had no working accelerometer, so no steps or sleep.
* JRing: 20 byte frames, byte 0 command (0x03 summary, 0x14 live HR, 0x19 HR schedule), unencrypted ([jw-tech](https://jw-tech.fr/en/blog/smart-ring-reverse-engineering)).
* keepfit (KRWatch, JYouPro; Rogbid SR08 per GB thread): 20 byte packets, opcode first, commands behind an `isAuth` check of unknown kind ([GB PR #4665](https://codeberg.org/Freeyourgadget/Gadgetbridge/pulls/4665)).
* Effort: medium each, with little documentation and weak sensors. Lower priority than QRing.

### 3.7 Viatom / Wellue (O2Ring)

* Service `14839ac4-7d7e-415c-9a42-167340cf2339`; a fixed request returns a 19+ byte reading with SpO2, HR, battery, movement, perfusion index and a worn flag ([viatom-ble](https://github.com/ecostech/viatom-ble), MIT). Stored sessions can be downloaded as files ([o2r](https://github.com/MackeyStingray/o2r), GPL 3.0, facts only). No auth described.
* Effort: medium. Not a sleep ring but a night oximeter; useful as a second source for SpO2 dips.

### 3.8 Unknown protocols

Circular, Luna (Noise), boAt, Femometer, Muse, Happy Ring, Velia, TESLA Ring, Da Rings (Moyoung), the KSIX Ring app, Ultrahuman Ring Pro and Rare, RingConn Gen 1, Dreame, and rings built on the Yucheng YCBT SDK: I found no public protocol description. Movano (Evie) announced a merger with Corvex, an AI infrastructure firm, after exploring strategic options ([RTTNews](https://www.rttnews.com/3540154/movano-explores-strategic-options-pauses-form-10-q-filing.aspx), [Goodwin](https://www.goodwinlaw.com/en/news-and-events/news/2025/11/announcements-practices-cm-corvex-to-go-public-in-all-stock-merger)); the Evie was a US product, so it is not worth a driver.

Partial version for these: the Device check (Settings, Watch, *Check a ring or watch*, nightly only; #251, #430) records how an unknown ring or watch talks without pairing it (GATT table, names, a short notify capture, no health data). Its report gives us the facts we need, so Circular or Luna could become possible without us buying every ring.

## 4. Ranking

Score: effort (lower is better) x people who own it (EU and CH) x openness x cost of a test ring.

1. **QRing family (Colmi R02 to R12, Yawell, KSIX).** Small effort, no auth, full data including ring computed sleep stages, HRV and (R09) temperature; MIT reference plus GB facts; CHF 40 to 57 at Galaxus, so a test ring is cheap. One driver covers many brands. Buy a Colmi R09 (temperature) or R02/R03; check that the box says QRing.
2. **RingConn Gen 2 / Gen 2 Air / Gen 3.** Medium effort (SM3 auth plus framing, both understood; no cloud). The most listed mid price brand on Galaxus; Gen 2 Air is CHF 192. Two independent projects confirm the protocol. Sleep stages are ours to compute, which we already do. Needs the "one app per ring" warning because reading moves the ring's cursor.
3. **Ultrahuman Ring Air.** Small to medium effort, simple index based records with HR, HRV, SpO2 and temperature, no auth documented. Lower because a test ring costs CHF 300, GB support is experimental and the ring gives no sleep.

Next after those: Samsung Galaxy Ring (open gate, MIT notes, but most records undecoded and single bond: large), Wellue O2Ring (medium, niche), Oura Ring 5 check (small, open_oura has tested it).

**Blocked or not worth it now**

* Amazfit Helio Ring: key issued by Zepp's servers; our app cannot fetch it (no INTERNET permission, on purpose). Only possible if the person brings the key from an outside tool, and the Zepp OS protocol is large.
* Movano Evie: US only, and the company's future as a ring maker is unclear after the Corvex merger.
* Everything in 3.8: not blocked, but unknown; needs a Device check report from an owner before any estimate.

## 5. Sources

* Gadgetbridge: [rings](https://gadgetbridge.org/gadgets/rings/), [Yawell and Colmi](https://gadgetbridge.org/gadgets/rings/yawell/), [Ultrahuman](https://gadgetbridge.org/gadgets/rings/ultrahuman/), [Ultrahuman protocol](https://gadgetbridge.org/internals/specifics/ultrahuman-protocol/), [Amazfit ring](https://gadgetbridge.org/gadgets/rings/amazfit/), [server pairing](https://www.gadgetbridge.org/basics/pairing/huami-xiaomi-server/), [all gadgets](https://gadgetbridge.org/gadgets/), [GitHub mirror (AGPL 3.0)](https://github.com/Freeyourgadget/Gadgetbridge), issues and PRs [#1056](https://codeberg.org/Freeyourgadget/Gadgetbridge/issues/1056), [#4503](https://codeberg.org/Freeyourgadget/Gadgetbridge/issues/4503), [#4506](https://codeberg.org/Freeyourgadget/Gadgetbridge/issues/4506), [#4573](https://codeberg.org/Freeyourgadget/Gadgetbridge/issues/4573), [#4602](https://codeberg.org/Freeyourgadget/Gadgetbridge/pulls/4602), [#4646](https://codeberg.org/Freeyourgadget/Gadgetbridge/issues/4646), [#4665](https://codeberg.org/Freeyourgadget/Gadgetbridge/pulls/4665), [#6508](https://codeberg.org/Freeyourgadget/Gadgetbridge/pulls/6508), [keepfit docs PR](https://codeberg.org/Freeyourgadget/website/pulls/170)
* QRing: [colmi_r02_client (MIT)](https://github.com/tahnok/colmi_r02_client), [qring fork](https://github.com/qlam-ai/qring), [colmi-r09 fork](https://github.com/patmorli/colmi-r09-smart-ring), [smittytone](https://blog.smittytone.net/2025/04/09/hoard-of-the-rings-colmi/), [Halo](https://huggingface.co/blog/cyrilzakka/halo-introduction), [mrvar0x](https://mrvar0x.com/2026/05/19/reverse-engineering-hidden-capabilities-in-smart-ring-ecosystems/), [Digitec review](https://www.digitec.ch/en/page/colmi-review-the-affordable-smart-ring-is-impressive-34966), [ring RE blog](https://personal-site-2gk.pages.dev/blog/ring-reverse-engineering)
* RingConn: [OpenCircuit (PolyForm Noncommercial)](https://github.com/perezjuanj/OpenCircuit/wiki)
* Samsung: [samsung-galaxy-ring-client (MIT)](https://github.com/jtmuller5/samsung-galaxy-ring-client), [SamsungOpenRing (MIT)](https://github.com/westmjeong-gif/SamsungOpenRing)
* Oura: [open_oura (MIT)](https://github.com/Th0rgal/open_oura)
* Others: [jphein/smartring (AGPL)](https://github.com/jphein/smartring), [jw-tech JRing](https://jw-tech.fr/en/blog/smart-ring-reverse-engineering), [viatom-ble (MIT)](https://github.com/ecostech/viatom-ble), [o2r (GPL 3.0)](https://github.com/MackeyStingray/o2r), [Yucheng SDK](https://gitee.com/mohan-slack/android-sdk), [TESLA Ring manual](https://datart.cz/document/1/3/3/doc_6817331.pdf), [TESLA Ring app](https://apps.apple.com/pl/app/tesla-ring/id6502275906), [KSIX Ring app](https://apps.apple.com/app/id6744636975), [boAt Ring app](https://apps.apple.com/us/app/boat-ring/id6451240947), [Da Rings app](https://apps.apple.com/app/id6443980625), [Femometer Ring Air](https://www.notebookcheck.com/Femometer-bringt-smarten-Ring-speziell-fuer-Frauen.1190616.0.html), [Rogbid SR16](https://www.notebookcheck.net/Rogbid-s-new-79-99-smart-ring-launches-with-titanium-shell-and-display-to-rival-premium-health-trackers.1161225.0.html), [Movano](https://www.rttnews.com/3540154/movano-explores-strategic-options-pauses-form-10-q-filing.aspx), [Ultrahuman Ring Pro EU](https://www.notebookcheck.net/Ultrahuman-releases-new-smart-ring-with-15-day-battery-life-in-Europe.1236652.0.html), [price comparison](https://getchargerless.com/smart-ring-comparison)
* Galaxus: links in section 2.

## 6. Watches and bands (8 December 2026)

### 6.1 Withings ScanWatch family (ScanWatch, Horizon, Light, ScanWatch 2, Nova, Nova Brilliant)

* **Same protocol family as the Steel HR** that Open Ring already reads: the same frame (01, type, length, TLV), the same
  hello (`0x0101`) and challenge (`0x0128`), and the same mutual sign in: the app answers `SHA1(challenge + MAC + secret)`.
  Sources: David Ventura's ScanWatch 2 write up ([blog](https://blog.davidv.dev/posts/withings-re/)) and app
  [withouthings](https://github.com/DavidVentura/withouthings) (no license when first read; an MIT license file is there now, 28 December 2026), a Gadgetbridge developer in
  [issue #3595](https://codeberg.org/Freeyourgadget/Gadgetbridge/issues/3595) ("a similar protocol to the Steel HR").
* **Gadgetbridge** merged ScanWatch support on 14 November 2026 ([PR #7266](https://codeberg.org/Freeyourgadget/Gadgetbridge/pulls/7266),
  AGPL: facts only): pairing without the Withings app, steps, distance, calories, heart rate, sleep (light, deep, awake),
  workouts, ECG; ScanWatch 2 marked experimental; temperature, HRV, respiratory rate and cycle tracking not supported there.
* **withouthings** decodes temperature, breath rate, steps, heart rate, battery and ECG on a ScanWatch 2.
* **Connecting:** the watch may refuse switching notifications on until the link is encrypted, a moment after connecting
  (public notes on the original ScanWatch: wait about 2 s, retry); Open Ring tries up to 3 times, 2 s apart (#471).
* **Display screens:** the Steel HR's 7 screen ids are not sent to a ScanWatch (#471).
* **Sensors by model:** Horizon (2022, first generation) has no temperature and no HRV; ScanWatch 2, Nova and Nova
  Brilliant have 24/7 temperature, overnight HRV, SpO2 and ECG.
* **Open questions:** HRV and REM records (nobody decodes them yet); whether ECG works without the Withings app.
* **Status in Open Ring:** [#471](https://github.com/busssard/OpenRing/pull/471) (merged, in the nightly) and
  [#469](https://github.com/busssard/OpenRing/issues/469) (open). Effort: small for Steel HR parity, medium for temperature.

### 6.2 WHOOP 4.0, 5.0 and MG

* **Open:** several independent projects read the band over Bluetooth without the WHOOP app or subscription:
  [OpenStrap protocol](https://github.com/OpenStrap/protocol) (decoder for WHOOP 4, 5 and MG, and a generic heart rate
  strap; AGPL: facts only), [WhoIsWhoop](https://github.com/PedroMarMol/WhoIsWhoop) (connect, frames, battery, live heart
  rate and RR intervals), [whoopsie-protocol](https://github.com/zordhalo/whoopsie-protocol) (a written protocol
  reference), [openvitals](https://github.com/tohmsc/openvitals-public), [OpenWhoop](https://openwhoop.vatsa.online/) (MIT, browser).
* **Pairing as reported:** connect, bond, larger MTU, subscribe to the notify characteristics; no cloud key mentioned.
* **Data:** heart rate and beat to beat intervals each second (so HRV), a stored history that can be drained after time
  apart, motion; SpO2 only as raw light values without calibration; OpenStrap marks its skin temperature field as not a
  temperature. WHOOP 5.0 is reported to be the 4.0 format in a different envelope.
* **What Open Ring would compute itself:** sleep and its stages, readiness and strain, from heart rate, HRV and motion.
* **Effort:** medium (drain the stored history, much like the Oura ring). A used 4.0 is cheap, because without the
  subscription its own app stops working.

### 6.3 Fitbit (Charge, Inspire, Versa, Sense, Luxe)

* **Closed:** no open project syncs a current Fitbit without Google's app, and Gadgetbridge does not support them.
  The link is encrypted with keys tied to the Fitbit account; even the Charge 6 heart rate broadcast to gym equipment
  uses a non standard encrypted connection ([Fitbit community](https://community.fitbit.com/t5/Charge-6/Charge-6-cannot-connect-with-my-equipment/td-p/5573064)).
* The sleep score is computed in Fitbit's cloud ([DC Rainmaker](https://dcrainmaker.com/2023/10/fitbit-charge-depth-review.html)).
* Only the old ANT based Fitbit Ultra (2011) was ever read openly.
* **Verdict:** blocked, like the Amazfit Helio Ring above.

### 6.4 Garmin watches (Forerunner, Fenix, Instinct, Venu, vivoactive, vivosmart, Epix, Enduro) (21 December 2026)

* **Open, documented, large.** Gadgetbridge reads about 100 Garmin models (experimental) without Garmin Connect and
  documents the protocol ([protocol page](https://gadgetbridge.org/internals/specifics/garmin-protocol/),
  [devices](https://gadgetbridge.org/basics/topics/garmin/); AGPL: facts only). Further implementations built on the same
  facts: garmin-proto-lab (a clean room Python reference), OpenGarmin and garmin_sync_ios (iOS ports), garmin-bridge (Linux).
* **Transport:** newer watches have one service `6A4E2800-667B-11E3-949A-0800200C9A66` with write and notify pairs
  2820/2810, 2821/2811, 2822/2812 (Venu 3 and newer add 2823/2813, 2824/2814). On it runs a multiplexer ("Multi-Link",
  newer watches a reliable variant "MLR" with acknowledgements about 10 to 20 ms after receiving and a resend timeout of
  1 s doubling up to 20 s). Handle 0 manages services: register REGISTRATION to learn the watch's services, then GFDI
  (service 1) and optionally KEEP_ALIVE. Packets are at most 20 bytes on the plain variant. Older watches use separate
  characteristics per kind of data (a first protocol generation, less documented).
* **GFDI messages:** COBS encoded (Garmin's variant, chunks up to 254 bytes, a leading and trailing 0x00), then a two
  byte length (including length and CRC), a two byte message type, the data, a CRC-16. Answers are type 5000 with a status
  byte: 0x00 ack, 0x01 nak, 0x02 unknown or not supported; answers are not acknowledged. Message types are numbered from
  5000 (for example 5007 directory filter, 5008 set file flags with ARCHIVE 0x10, ERASE 0x20, WRITE 0x40, READ 0x80).
  Newer watches carry protobuf messages ("Smart" messages) inside GFDI for settings and some data.
* **Device information:** REGISTRATION answers the supported services, the multi link version, and product number,
  firmware and a unit id (which identifies the device to Garmin's servers; never sent anywhere by Open Ring).
* **Health data:** downloaded as FIT files (a public, documented format): daily monitoring files (steps, heart rate,
  intensity), and on newer models sleep, HRV, SpO2, stress and respiration. Open Ring would decode only the record types
  it needs, in its own code.
* **Pairing:** many models pair without the official app; some must be put into "Pair phone" mode first (Forerunner 165),
  and some are reported to need Garmin Connect once before (Instinct 2S, Fenix 5 Plus, Fenix 5X Plus, Gadgetbridge issue
  #3963). Garmin's own authentication (a register status "pending auth", an auth service id 14) is not described publicly.
* **What Garmin computes itself:** Body Battery, Training Readiness, stress score; Open Ring shows its own scores from the
  raw values instead.
* **Effort:** large (multiplexer, framing, file transfer, FIT decoder), in phases; needs a real Garmin watch to test.
  Plan: [#570](https://github.com/busssard/OpenRing/issues/570).
* **Status (28 December 2026):** phase 1 is built: the Device check names a Garmin (the service above, or a model word in
  the name for both generations, names that are ordinary words such as Edge or Venu only with Garmin's company id 0x0087,
  assumed; the older generation's own UUIDs are not in our sources yet) and points to #570; a FIT decoder
  and Garmin's allow list of messages exist and are tested on made up files only. Nothing is read from a watch yet.
  The GFDI numbers used besides 5000, 5007 and 5008 (5002 download, 5004 file data, 5024 device information, 5037
  synchronization, 5050 configuration, 5052 time request, REGISTRATION as Multi Link service 4) are assumed until a real
  watch shows them. Garmin's FIT license terms are still to be read before phase 3.

## 7. Order of work (8 December 2026, Garmin added 21 December)

The rule since 28 December 2026 ([#655](https://github.com/busssard/OpenRing/issues/655)): cheapest first by devices
gained, so an import that covers many devices at once (the Gadgetbridge export, #654) comes early; our own drivers go
first to the devices people use most and to those where an import loses the raw data.

1. Withings ScanWatch 2 (the owner buys one; #469).
2. QRing rings (Colmi and rebrands): cheapest test ring, open protocol, one driver for many brands.
3. RingConn Gen 2 and later: the most sold ring after Oura on Galaxus; per connection SM3 challenge.
4. WHOOP 4.0 and 5.0: open, used bands are cheap.
5. Garmin watches (#570): open and widely owned, but the largest driver; as soon as a Garmin is there to test with.
6. Ultrahuman Ring Air.
7. Samsung Galaxy Ring, once its health records are decoded publicly.

Blocked: Amazfit Helio (Zepp server key), Fitbit (account keys). Unknown: everything in 3.8; the Device check report (Settings, Watch, *Check a ring or watch*)
of an owner is the way in.
