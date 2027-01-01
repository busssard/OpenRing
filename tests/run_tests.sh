#!/bin/sh
# Compile and run the JVM tests for the protocol and analysis core (no Android needed).
set -e
cd "$(dirname "$0")/.."
if [ -z "${TEST_OUT:-}" ]; then
  OUT=$(mktemp -d)
  trap 'rm -rf "$OUT"' EXIT
  trap 'exit 130' INT
  trap 'exit 143' TERM
else
  OUT=$TEST_OUT
fi
mkdir -p "$OUT"
# ui/Explain.java has no Android imports; it is compiled here so CoreTest can check its texts
if grep -q '^import android' app/src/main/java/app/openring/ui/Explain.java; then
  echo "FAIL  ui/Explain.java imports Android; keep it plain Java (CoreTest compiles it) or drop it from tests/run_tests.sh"
  exit 1
fi
javac -source 8 -target 8 -Xlint:-options -d "$OUT" $(find app/src/main/java/app/openring/core -name '*.java') app/src/main/java/app/openring/ui/Explain.java tests/java/CoreTest.java tests/java/FinderTest.java tests/java/WatchTest.java tests/java/ForecastTest.java tests/java/BatteryTest.java tests/java/DayLineTest.java tests/java/TodayTest.java tests/java/LifeTest.java tests/java/LayoutTest.java tests/java/TrendsTest.java tests/java/RingsTest.java
java $JAVA_OPTS -cp "$OUT" CoreTest
# the readiness baselines of core/analysis/Baselines against the old Analyzer code, bit for bit (issue #292, phase 1.5), on lines of its own
javac -source 8 -target 8 -Xlint:-options -cp "$OUT" -d "$OUT" tests/java/BaselinesTest.java
java $JAVA_OPTS -cp "$OUT" BaselinesTest
# the phone's days over years (core/DeviceHistory.PhoneRows) against a fingerprint from before the lookup, on lines of their own
javac -source 8 -target 8 -Xlint:-options -cp "$OUT" -d "$OUT" tests/java/PhoneHistoryTest.java
java $JAVA_OPTS -cp "$OUT" PhoneHistoryTest
java $JAVA_OPTS -cp "$OUT" FinderTest
java $JAVA_OPTS -cp "$OUT" WatchTest
java $JAVA_OPTS -cp "$OUT" ForecastTest
java $JAVA_OPTS -cp "$OUT" BatteryTest
java $JAVA_OPTS -cp "$OUT" DayLineTest
java $JAVA_OPTS -cp "$OUT" TodayTest
java $JAVA_OPTS -cp "$OUT" LifeTest
java $JAVA_OPTS -cp "$OUT" RingsTest
java $JAVA_OPTS -cp "$OUT" LayoutTest
java $JAVA_OPTS -cp "$OUT" TrendsTest
# the month calendars' cells and dots (core/MonthGrid) against the copies the views had before, on lines of their own
javac -source 8 -target 8 -Xlint:-options -cp "$OUT" -d "$OUT" tests/java/MonthGridTest.java
java $JAVA_OPTS -cp "$OUT" MonthGridTest
# Trends, phase 2 (issue #374): did something change, the events on the time axis, on lines of their own
javac -source 8 -target 8 -Xlint:-options -cp "$OUT" -d "$OUT" tests/java/TrendChangeTest.java
java $JAVA_OPTS -cp "$OUT" TrendChangeTest
# the emulator CI scripts: publishing the screenshots, the identical shot check (issues #57, #160)
bash tests/test_ci_scripts.sh
# the sleep sound detector (issue #380), compiled on its own line so other new suites never touch the same line
javac -source 8 -target 8 -Xlint:-options -cp "$OUT" -d "$OUT" tests/java/SoundTest.java
java $JAVA_OPTS -cp "$OUT" SoundTest
# the sentences of the tabs against the code before the move (issue #293, phase 0b), on lines of their own
javac -source 8 -target 8 -Xlint:-options -cp "$OUT" -d "$OUT" tests/java/DaySummaryTest.java
java $JAVA_OPTS -cp "$OUT" DaySummaryTest
# ring and watch worn together (issue #505, phase 1a) and the Steps tile's note (#370), after WatchTest whose made up days it reuses
javac -source 8 -target 8 -Xlint:-options -cp "$OUT" -d "$OUT" tests/java/BothDevicesTest.java
java $JAVA_OPTS -cp "$OUT" BothDevicesTest
# nights entered by hand (issue #427), compiled on its own line so other new suites never touch the same line
javac -source 8 -target 8 -Xlint:-options -cp "$OUT" -d "$OUT" tests/java/HandTest.java
java $JAVA_OPTS -cp "$OUT" HandTest
# look first at the ring's counter (issues #66, #106, #134): core/CounterCheck, the #106 sentence and the same drain as before, on lines of their own
javac -source 8 -target 8 -Xlint:-options -cp "$OUT" -d "$OUT" tests/java/CounterCheckTest.java
java $JAVA_OPTS -cp "$OUT" CounterCheckTest
# a full history batch that ends inside a group of events with one ring time (issue #577), on lines of its own
javac -source 8 -target 8 -Xlint:-options -cp "$OUT" -d "$OUT" tests/java/FullBatchTest.java
java $JAVA_OPTS -cp "$OUT" FullBatchTest
# what the screens show of a running sync, and that the protocol path stays the same (issue #478), on lines of its own
javac -source 8 -target 8 -Xlint:-options -cp "$OUT" -d "$OUT" tests/java/SyncProgressTest.java
java $JAVA_OPTS -cp "$OUT" SyncProgressTest
# the short tour (issue #453), compiled on its own line so other new suites never touch the same line
javac -source 8 -target 8 -Xlint:-options -cp "$OUT" -d "$OUT" tests/java/TourTest.java
java $JAVA_OPTS -cp "$OUT" TourTest
# the Bluetooth answer wait that ends when the link drops (issue #231), compiled on its own line so other new suites never touch the same line
javac -source 8 -target 8 -Xlint:-options -cp "$OUT" -d "$OUT" tests/java/LinkWaitTest.java
java $JAVA_OPTS -cp "$OUT" LinkWaitTest
# ble/Gatt, the Bluetooth write and close calls the ring and watch links share, with stand ins for Android's classes
# (tests/ble/shim); its own output folder, so the stand ins never reach the other suites
mkdir -p "$OUT/ble"
javac -source 8 -target 8 -Xlint:-options -d "$OUT/ble" $(find tests/ble/shim -name '*.java') app/src/main/java/app/openring/ble/Gatt.java tests/ble/GattTest.java
java $JAVA_OPTS -cp "$OUT/ble" app.openring.ble.GattTest
# ble/WatchChannel, the Withings sync channel of any part with the Steel HR's tried first (issue #469), on its own lines
# (core on the class path: the test compares it with core/WatchCheck.syncPart, review of 1e2e83a)
javac -source 8 -target 8 -Xlint:-options -cp "$OUT" -d "$OUT/ble" $(find tests/ble/shim -name '*.java') app/src/main/java/app/openring/core/withings/WatchUuid.java \
    app/src/main/java/app/openring/ble/WatchChannel.java tests/ble/WatchChannelTest.java
java $JAVA_OPTS -cp "$OUT/ble:$OUT" app.openring.ble.WatchChannelTest
# life factors phase 2, the effect for you (issue #292), compiled on its own line so other new suites never touch the same line
javac -source 8 -target 8 -Xlint:-options -cp "$OUT" -d "$OUT" tests/java/EffectTest.java
java $JAVA_OPTS -cp "$OUT" EffectTest
# the Watch page's per day lookups (WatchDays.Index) against the code before they were worked out once, on lines of their own
javac -source 8 -target 8 -Xlint:-options -cp "$OUT" -d "$OUT" tests/java/WatchIndexTest.java
java $JAVA_OPTS -cp "$OUT" WatchIndexTest
# how the ring key is stored when the Keystore fails (issue #550: core/KeySeal), on lines of its own
# (in the middle, away from the lines other open pull requests add)
javac -source 8 -target 8 -Xlint:-options -cp "$OUT" -d "$OUT" tests/java/KeySealTest.java
java $JAVA_OPTS -cp "$OUT" KeySealTest
# the timers of a Live session (issue #233), compiled on its own line so other new suites never touch the same line
javac -source 8 -target 8 -Xlint:-options -cp "$OUT" -d "$OUT" tests/java/LiveTimersTest.java
java $JAVA_OPTS -cp "$OUT" LiveTimersTest
# the encrypted backup format (issue #506, step 1: core/BackupCrypt), compiled on its own line so other new suites never touch the same line
javac -source 8 -target 8 -Xlint:-options -cp "$OUT" -d "$OUT" tests/java/BackupCryptTest.java
java $JAVA_OPTS -cp "$OUT" BackupCryptTest
# connecting and logging in to the ring (issues #241, #534, #232: core/RingConnect, the new texts, no address or serial in the log), on lines of its own
javac -source 8 -target 8 -Xlint:-options -cp "$OUT" -d "$OUT" tests/java/RingConnectTest.java
java $JAVA_OPTS -cp "$OUT" RingConnectTest
