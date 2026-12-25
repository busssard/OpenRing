package app.openring.ble;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.os.Build;
import android.os.SystemClock;

import java.io.IOException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import app.openring.core.Protocol;
import app.openring.core.RingGate;
import app.openring.core.SyncProgress;
import app.openring.core.SyncProgress.Show;
import app.openring.core.withings.Frame;
import app.openring.core.withings.Records;
import app.openring.core.withings.Session;
import app.openring.core.withings.WatchSetup;
import app.openring.data.Db;
import app.openring.data.Prefs;
import app.openring.data.WatchStore;

/**
 * One sync with the Withings watch (issue #251, phase 1b): connect, download what is new, set its clock, let go.
 * Its own link, not {@link GattLink} (which is made for the ring), and its own lock ({@link RingGate#watch}). It also
 * holds the ring lock, taken without waiting ({@link RingManager#whileRingFree(Runnable, String, boolean)}, without marking the
 * ring busy, so a sync by hand is not refused), so the phone never
 * keeps two links, and gives it back between two messages as soon as a ring task asks for it ({@link RingGate#ringWanted}):
 * the ring always wins. A ring sync asked through the sync service while its watch part runs is the exception: it waits
 * there until the whole watch part has ended (up to about two minutes, issue #609), then runs. The order of the messages is {@code core/withings/Session}; every message is stored as it comes
 * ({@code data/WatchStore}) and decoded at the end. The log names steps, message types and lengths, never a value.
 */
@SuppressLint("MissingPermission")
public final class WatchSync {
    private WatchSync() {}

    /** The Steel HR's service, tried first; another Withings part only when it is missing ({@link WatchChannel}, issue #469). */
    public static final UUID SERVICE = UUID.fromString("00000020-5749-5448-0037-000000000000");
    /** The characteristic the requests go to and the answers come from (public notes; the Watch check showed write and notify). */
    public static final UUID CHANNEL = UUID.fromString("00000024-5749-5448-0037-000000000000");
    /** The MTU asked for (the public notes use 119); the watch may give less, pieces follow what it gives. */
    static final int MTU = 119;
    static final long CONNECT_MS = 15000, STEP_MS = 5000;

    public static final String RUNNING = "Watch sync running, the ring gets Bluetooth back at once when it needs it";
    public static final String BUSY = "The ring is busy right now. The watch syncs once it is free, or try again in a minute.";
    public static final String NO_WATCH = "No watch added yet. Settings, Watch, Set up the watch finds it.";
    public static final String DEMO = "Demo mode: syncing is off";
    public static final String BLUETOOTH_OFF = "Bluetooth is off. Switch it on to sync the watch.";
    public static final String ALREADY = "A watch sync is already running.";
    public static final String LONG_RUN = "Re analysing your history, the watch syncs after it.";
    /** The alarm and the hands do not retry by themselves (review of #332). */
    public static final String LONG_RUN_ALARM = "Re analysing your history. The alarm goes to the watch with the next sync after it.";
    public static final String LONG_RUN_HANDS = "Re analysing your history. Set the hands when it is done.";
    public static final String BUSY_HANDS = "The ring is busy right now. Try again in a minute.";
    public static final String NO_SERVICE = "This device did not show the Withings service. Check the watch again in Settings, Watch.";
    public static final String NOT_CONNECTED = "The watch did not connect. Keep it next to the phone, press its button and try again.";
    public static final String FAILED = "The watch sync failed. Settings, Help, Data check and log shows why.";

    /** True while a watch sync runs. */
    public static boolean running() {
        return RingGate.RING.watch.isLocked();
    }

    /**
     * What the main screen and Settings show of the sync running now (issue #478): step n of N, the data steps' percent.
     * Display only: it hears what the session already reports, every call to it is guarded ({@link #shown}), and nothing it
     * holds is ever sent to the watch.
     */
    public static final SyncProgress.Watch SHOWN = new SyncProgress.Watch();

    /**
     * Applies {@code s} to {@link #SHOWN} and tells the screens when due, through {@link SyncProgress#show}, which swallows
     * any error, so a sync never notices it (the guard lives in core so the JVM tests run it, review of 2fc3d99).
     */
    private static void shown(final RingManager ring, Show s) {
        SyncProgress.show(s, new Runnable() {
            @Override
            public void run() {
                ring.showChanged();
            }
        });
    }

    /** The session's step reports for a sync: handed on to {@code also} (may be null) as before, then shown, guarded ({@link SyncProgress#guard}). */
    private static Session.Progress shownSteps(final RingManager ring, final Session.Progress also) {
        return SyncProgress.guard(also, new Session.Progress() {
            @Override
            public void step(final String key, final int state) {
                shown(ring, new Show() {
                    @Override
                    public boolean apply() {
                        return SHOWN.step(key, state, SystemClock.elapsedRealtime());
                    }
                });
            }
        });
    }

    /**
     * One sync. Blocks for up to about two minutes; call it from a background thread. Returns null when everything was
     * asked and answered, else the plain sentence of what happened (also stored for Settings and the Data check). A sync
     * that did not start because the ring was busy is no attempt: the background job tries again at its next run.
     */
    public static String run(final Context ctx) {
        return run(ctx, SYNC, null, null, null);
    }

    /**
     * {@link #run(Context)} for the background job: {@code stop} is the job's own ticket, so when Android stops the job
     * ({@link RingManager#cancelSync}) this session ends between two messages, also when the stop came before it started,
     * and a setup or alarm the person started meanwhile is never ended by it (review of dadbb71).
     */
    public static String run(final Context ctx, RingManager.SyncTicket stop) {
        return run(ctx, SYNC, null, null, stop);
    }

    /** What a session does: a sync, the first setup (then the first sync), the alarm only, the hand calibration. */
    public static final int SYNC = 0, SETUP = 1, ALARM = 2, HANDS = 3;

    /**
     * The first setup after pairing (issue #251, watch setup): hello, sign in, the setup from the profile, setup finished
     * and the first sync, in one connection. {@code progress} hears each step. Null when all was done, else the sentence.
     */
    public static String setup(Context ctx, Session.Progress progress) {
        return run(ctx, SETUP, progress, null, null);
    }

    /** Sends the alarm as the app has it ({@link Prefs#watchAlarm}) in a short session of its own. */
    public static String alarm(Context ctx) {
        return run(ctx, ALARM, null, null, null);
    }

    /**
     * The hand calibration: the session stays open while {@code more} hands it moves, up to 5 minutes; at the end (also an
     * early one) calibration mode is switched off and the phone's time sent.
     */
    public static String hands(Context ctx, Session.More more, Session.Progress progress) {
        return run(ctx, HANDS, progress, more, null);
    }

    /** What the watch is told about the person, from the app's profile and the phone's settings. */
    public static WatchSetup.Profile profile(Context ctx) {
        Prefs p = Prefs.of(ctx);
        WatchSetup.Profile w = new WatchSetup.Profile();
        w.age = p.age();
        w.sex = p.sex();
        w.weightKg = p.weightKg();
        w.heightCm = p.heightCm();
        w.goal = p.watchGoal();
        w.metric = p.watchMetric();
        w.h24 = android.text.format.DateFormat.is24HourFormat(ctx);
        w.language = java.util.Locale.getDefault().getLanguage();
        w.year = java.time.LocalDate.now().getYear();
        return w;
    }

    static String run(final Context ctx, final int mode, final Session.Progress progress, final Session.More more, final RingManager.SyncTicket stop) {
        final Prefs p = Prefs.of(ctx);
        final RingManager ring = RingManager.get(ctx);
        if (p.demo()) return DEMO;
        final String address = p.watchAddress();
        if (address == null) return NO_WATCH;
        final BluetoothAdapter a = RingScanner.adapter(ctx);
        if (a == null || !a.isEnabled()) return BLUETOOTH_OFF;
        // stopped before it began: no attempt, the job tries again at its next run
        if (stop != null && stop.stopped()) return Session.STOPPED;
        if (!RingGate.RING.watch.tryLock()) return ALREADY;
        // the job's sync carries its ticket, a sync by hand none: the line says "in the background" for the job's
        if (mode == SYNC) shown(ring, new Show() {
            @Override
            public boolean apply() {
                return SHOWN.start(stop != null);
            }
        });
        try {
            // before the ring lock: a full re decode after a new decoder can take long, and a ring sync waits at most 15 s
            String early = decodeStored(ctx, ring, mode);
            if (early != null) return early;
            final String[] out = {null};
            final long attempt = System.currentTimeMillis() / 1000;
            boolean ran = ring.whileRingFree(new Runnable() {
                @Override
                public void run() {
                    // the ring is free and the stored messages are decoded: the line says "connecting" from here (display only)
                    if (mode == SYNC) shown(ring, new Show() {
                        @Override
                        public boolean apply() {
                            return SHOWN.connecting();
                        }
                    });
                    try {
                        out[0] = locked(ctx, a, address, ring, mode, progress, more, stop);
                    } catch (RuntimeException e) {
                        // Bluetooth switched off meanwhile, a permission taken back, a full disk
                        ring.log("watch: failed (" + e.getClass().getSimpleName() + ")");
                        out[0] = FAILED;
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        out[0] = Session.STOPPED;
                    }
                }
            }, RUNNING, false);
            if (!ran) {
                ring.log("watch: not synced, the ring is busy");
                return mode == HANDS ? BUSY_HANDS : BUSY;
            }
            boolean ok = out[0] == null;
            // a sync or the setup (which ends with the first sync) counts as a sync; the alarm and the hands do not
            if ((mode == SYNC || mode == SETUP) && !DEMO.equals(out[0]) && !LONG_RUN.equals(out[0])) p.setWatchResult(attempt, ok, out[0]);
            return out[0];
        } finally {
            if (mode == SYNC) shown(ring, new Show() {
                @Override
                public boolean apply() {
                    return SHOWN.end();
                }
            });
            RingGate.RING.watch.unlock();
            // once more after the unlock: the update end() posted can run before it, and Settings keeps its line until
            // running() is false (review of 2fc3d99); display only, after everything the sync does
            if (mode == SYNC) shown(ring, new Show() {
                @Override
                public boolean apply() {
                    return true;
                }
            });
        }
    }

    /**
     * Decodes what is stored and not decoded yet, with the watch lock held but not the ring lock (review of dadbb71): every
     * message again after a new decoder ({@link WatchStore#ensureDecoded}), and the sessions whose decoding failed before
     * ({@link WatchStore#decodePending}). Null to go on, else the sentence to return. A failure here is logged and the sync
     * goes on: storing what the watch sends comes first, the decoding is tried again next time.
     */
    private static String decodeStored(Context ctx, RingManager ring, int mode) {
        Db db = Db.get(ctx);
        // demo mode was turned on meanwhile: never into the demo file (the ring's rule, issue #185)
        if (Db.DEMO.equals(db.fileName) || Prefs.of(ctx).demo()) return DEMO;
        if (!db.holdForRing()) return mode == HANDS ? LONG_RUN_HANDS : mode == ALARM ? LONG_RUN_ALARM : LONG_RUN;
        try {
            if (WatchStore.ensureDecoded(db)) ring.log("watch: every stored message decoded again (a new decoder or an older version)");
            Records.Decoded d = WatchStore.decodePending(db, -1);
            if (!d.steps.isEmpty() || !d.heart.isEmpty() || !d.battery.isEmpty() || d.name != null) ring.log("watch: decoded the messages of an earlier sync that were not decoded yet");
        } catch (RuntimeException e) {
            ring.log("watch: decoding the stored messages failed (" + e.getClass().getSimpleName() + "), tried again with the next sync");
        } finally {
            db.releaseForRing();
        }
        return null;
    }

    /** The sync itself, with the ring lock and the watch lock held. */
    private static String locked(Context ctx, BluetoothAdapter a, final String address, final RingManager ring, int mode, Session.Progress progress,
            Session.More more, final RingManager.SyncTicket stop) throws InterruptedException {
        final Db db = Db.get(ctx);
        // demo mode was turned on meanwhile: never into the demo file (the ring's rule, issue #185)
        if (Db.DEMO.equals(db.fileName) || Prefs.of(ctx).demo()) return DEMO;
        if (!db.holdForRing()) return mode == HANDS ? LONG_RUN_HANDS : mode == ALARM ? LONG_RUN_ALARM : LONG_RUN;
        Link link = new Link(ring);
        try {
            BluetoothDevice device = a.getRemoteDevice(address);
            ring.log("watch: paired with this phone: " + (device.getBondState() == BluetoothDevice.BOND_BONDED ? "yes" : "no"));
            String problem = link.open(ctx, device);
            if (problem != null) return problem;
            final long session = System.currentTimeMillis();
            final double captured = session / 1000.0;
            long now = session / 1000;
            // each request from its own start: only a whole answer of that request moved it (owner's report of 11 November)
            Session.Plan plan = plan(now, WatchStore.since(db, address, app.openring.core.withings.Proto.ACTIVITY, now),
                    WatchStore.since(db, address, app.openring.core.withings.Proto.HEART_RATE, now));
            long movementSince = WatchStore.since(db, address, app.openring.core.withings.Proto.MOVEMENT, now);
            plan.address = address;
            final Prefs prefs = Prefs.of(ctx);
            // the hands: from the moment calibration mode is asked for until it is switched off, the watch may be in it
            final boolean[] handsStarted = {false};
            // a sync's steps are also shown on the screens (issue #478); the setup, alarm and hands keep theirs as before
            plan.progress = mode == SYNC ? shownSteps(ring, progress) : mode != HANDS ? progress : new Session.Progress() {
                @Override
                public void step(String key, int state) {
                    if (WatchSetup.HANDS_START.equals(key) && state == Session.STARTED) {
                        handsStarted[0] = true;
                        prefs.setWatchCalibrating(true);
                    }
                    if (progress != null) progress.step(key, state);
                }
            };
            WatchSetup.Profile who = profile(ctx);
            // the counter first: a change made while this session runs stays pending (review of #332)
            int alarmChange = prefs.watchAlarmChange();
            WatchSetup.Alarm alarm = prefs.watchAlarm();
            if (mode == SETUP) {
                // a ScanWatch keeps its own display screens (issue #469): only a Steel HR, or a watch with no name, gets the Steel HR's
                boolean steelScreens = app.openring.core.withings.WatchUuid.sendSteelScreens(prefs.watchName());
                // the log names kinds, never the watch's name: an advertised name can hold part of a serial (issue #521)
                if (!steelScreens) ring.log("watch: setup leaves the display screens as they are (not a Steel HR)");
                plan.steps = WatchSetup.setup(plan, who, alarm, movementSince, steelScreens);
                plan.limitMs = 180000;
            } else if (mode == ALARM) {
                plan.steps = WatchSetup.alarmOnly(alarm);
            } else if (mode == HANDS) {
                plan.steps = WatchSetup.handsStart();
                plan.more = more;
                plan.last = WatchSetup.handsEnd(plan);
                plan.limitMs = 300000;
            } else {
                plan.steps = WatchSetup.sync(plan, who, prefs.watchAlarmPending() ? alarm : null, movementSince);
            }
            // a calibration whose link was lost: calibration mode off and the time first (review of #332)
            boolean closing = mode != HANDS && prefs.watchCalibrating();
            if (closing) plan.steps = WatchSetup.closeCalibrationFirst(plan.steps, plan);
            ring.log("watch: " + (mode == SETUP ? "setup" : mode == ALARM ? "alarm" : mode == HANDS ? "hand calibration" : "sync") + ", " + plan.steps.size() + " steps"
                    + (who.complete() ? "" : ", the user is not sent (sex not given)") + (closing ? ", hand setting left open last time is ended first" : ""));
            if (mode == SYNC) {
                final int steps = plan.steps.size();
                final long activityFrom = plan.activitySince, heartFrom = plan.heartSince;
                shown(ring, new Show() {
                    @Override
                    public boolean apply() {
                        SHOWN.plan(steps, now, activityFrom, movementSince, heartFrom);
                        return false;
                    }
                });
            }
            final int[] seq = {0};
            Session.Result r = Session.run(link, plan, new Session.Gate() {
                @Override
                public boolean ringWanted() {
                    return RingGate.RING.ringWanted();
                }

                @Override
                public boolean stopped() {
                    return stop != null && stop.stopped() || Thread.currentThread().isInterrupted();
                }
            }, new Session.Sink() {
                @Override
                public void received(final byte[] msg) throws IOException {
                    try {
                        WatchStore.addRaw(db, session, seq[0]++, address, msg, captured);
                    } catch (RuntimeException e) {
                        throw new IOException(e);
                    }
                    // stored first; then only read for the screens' percent (issue #478)
                    if (mode == SYNC) shown(ring, new Show() {
                        @Override
                        public boolean apply() {
                            return SHOWN.message(msg, SystemClock.elapsedRealtime());
                        }
                    });
                }

                @Override
                public void damaged(byte[] bytes, int type) throws IOException {
                    try {
                        WatchStore.addDamaged(db, session, seq[0]++, address, bytes, type, captured);
                    } catch (RuntimeException e) {
                        throw new IOException(e);
                    }
                }
            }, new Session.Log() {
                @Override
                public void log(String line) {
                    ring.log(line);
                }
            });
            link.close();
            if (mode == SYNC) shown(ring, new Show() {
                @Override
                public boolean apply() {
                    return SHOWN.saving();
                }
            });
            if (r.done.contains(WatchSetup.ALARM_ON) && !prefs.setWatchAlarmSent(alarmChange)) ring.log("watch: the alarm changed during the session, it goes with the next sync");
            if (r.done.contains(WatchSetup.FINISHED)) prefs.setWatchSetupAt(now);
            if (r.done.contains(WatchSetup.HANDS_STOP)) prefs.setWatchCalibrating(false);
            if (seq[0] > 0) {
                // this session, and any earlier one whose decoding failed and is still behind (oldest first)
                Records.Decoded d = WatchStore.decodePending(db, session);
                WatchStore.noteDevice(db, address, d.name, d.firmware >= 0 ? String.valueOf(d.firmware) : null, captured);
                // counts only, never a value
                ring.log("watch: stored " + seq[0] + " messages, decoded " + d.steps.size() + " step records, " + d.heart.size() + " heart rates, "
                        + d.sleep.size() + " sleep pieces, " + d.workouts.size() + " workouts, " + d.battery.size() + " charge readings, " + d.moves.size() + " intensity and climb records"
                        + (d.unknown > 0 ? ", " + d.unknown + " records not known yet" : "")
                        + (r.damaged > 0 ? ", " + r.damaged + " pieces lost on the way kept as they came" : "")
                        + (r.cut.isEmpty() ? "" : ", asked again from the same start: " + String.join(", ", r.cut)));
            }
            if (mode == HANDS) return WatchSetup.handsResult(r.ended, handsStarted[0], r.done.contains(WatchSetup.HANDS_STOP));
            return r.ended;
        } finally {
            link.close();
            db.releaseForRing();
        }
    }

    /** What to ask for, with the phone's clock and zone (read again when the time is sent). */
    static Session.Plan plan(long now, long activitySince, long heartSince) {
        Session.Plan plan = new Session.Plan();
        plan.androidSdk = Build.VERSION.SDK_INT;
        plan.zone = java.time.ZoneId.systemDefault();
        plan.at(now, plan.zone);
        // the time is made again when it is sent: a hand calibration can last minutes (review of #332)
        plan.clock = new Session.Clock() {
            @Override
            public long now() {
                return System.currentTimeMillis() / 1000;
            }
        };
        plan.activitySince = activitySince;
        plan.heartSince = heartSince;
        return plan;
    }

    /** The Bluetooth link to the watch: whole messages out in pieces, pieces in as whole messages. */
    private static final class Link implements Session.Link {
        private final RingManager ring;
        private final LinkedBlockingQueue<Integer> conn = new LinkedBlockingQueue<Integer>(), found = new LinkedBlockingQueue<Integer>(),
                mtus = new LinkedBlockingQueue<Integer>(), acks = new LinkedBlockingQueue<Integer>(), writes = new LinkedBlockingQueue<Integer>();
        private final LinkedBlockingQueue<byte[]> messages = new LinkedBlockingQueue<byte[]>();
        private final Frame.Assembler assembler = new Frame.Assembler();
        private volatile boolean connected;
        private BluetoothGatt gatt;
        private BluetoothGattCharacteristic channel;
        /** The channel whose notifications are answers: {@link #CHANNEL} until {@link #open} found it (issue #469). */
        private volatile UUID listenOn = CHANNEL;
        private int mtu = 23;

        Link(RingManager ring) {
            this.ring = ring;
        }

        private final BluetoothGattCallback cb = new BluetoothGattCallback() {
            @Override
            public void onConnectionStateChange(BluetoothGatt g, int status, int state) {
                connected = state == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS;
                conn.offer(connected ? 1 : -Math.max(1, status));
                if (!connected) writes.offer(-1);
            }

            @Override
            public void onServicesDiscovered(BluetoothGatt g, int status) {
                found.offer(status);
            }

            @Override
            public void onMtuChanged(BluetoothGatt g, int m, int status) {
                mtus.offer(status == BluetoothGatt.GATT_SUCCESS ? m : -1);
            }

            @Override
            public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
                acks.offer(status);
            }

            @Override
            public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int status) {
                writes.offer(status);
            }

            @Override
            public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] value) {
                piece(c, value);
            }

            @Override
            @SuppressWarnings("deprecation")
            public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
                if (Build.VERSION.SDK_INT >= 33) return; // the value overload has it
                piece(c, c.getValue());
            }
        };

        private void piece(BluetoothGattCharacteristic c, byte[] v) {
            if (!listenOn.equals(c.getUuid()) || v == null) return;
            List<byte[]> out;
            synchronized (assembler) {
                out = assembler.take(v.clone());
            }
            // bytes it had to drop too, in order: the session stores them and counts their answer as cut off (review of dadbb71)
            for (byte[] m : out) messages.offer(m);
        }

        /** Connects, finds the channel, asks for the MTU and switches its notifications on; null when ready, else the sentence. */
        String open(Context ctx, BluetoothDevice device) throws InterruptedException {
            long t0 = SystemClock.elapsedRealtime();
            ring.log("watch: connecting");
            gatt = device.connectGatt(ctx.getApplicationContext(), false, cb, BluetoothDevice.TRANSPORT_LE);
            if (gatt == null) return NOT_CONNECTED;
            Integer st = conn.poll(CONNECT_MS, TimeUnit.MILLISECONDS);
            if (st == null || st < 0) {
                ring.log("watch: " + (st == null ? "no connection within " + CONNECT_MS / 1000 + " s" : "connection failed, status " + (-st)));
                return NOT_CONNECTED;
            }
            ring.log("watch: connected in " + (SystemClock.elapsedRealtime() - t0) + " ms");
            // fast only while it downloads; the link is closed right after
            gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH);
            SystemClock.sleep(300);
            if (!gatt.discoverServices()) return NO_SERVICE;
            Integer d = found.poll(STEP_MS * 2, TimeUnit.MILLISECONDS);
            // the Steel HR's service and channel first, with the same two calls as always; another part only when they find none (issue #469)
            channel = d != null && d == BluetoothGatt.GATT_SUCCESS ? WatchChannel.find(gatt, SERVICE, CHANNEL) : null;
            String part = WatchChannel.otherPart(channel);
            ring.log("watch: " + gatt.getServices().size() + " services, Withings channel " + (channel == null ? "missing" : "found")
                    + (part == null ? "" : " in service part " + part));
            if (channel == null) return NO_SERVICE;
            // its answers come on the channel found: the Steel HR's is CHANNEL, as before
            listenOn = channel.getUuid();
            if (gatt.requestMtu(MTU)) {
                Integer m = mtus.poll(STEP_MS, TimeUnit.MILLISECONDS);
                if (m != null && m > 23) mtu = m;
            }
            ring.log("watch: MTU " + mtu);
            boolean ok = gatt.setCharacteristicNotification(channel, true);
            BluetoothGattDescriptor cccd = channel.getDescriptor(Protocol.CCCD);
            if (ok && cccd != null) {
                // a ScanWatch may refuse this until its link is encrypted, a moment after connecting (public notes on the
                // ScanWatch, facts only): on a refusal, wait and try again; a Steel HR takes it the first time, as before
                for (int attempt = 1; ; attempt++) {
                    acks.clear();
                    boolean started = Gatt.startDescriptorWrite(gatt, cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                    Integer ack = started ? acks.poll(STEP_MS, TimeUnit.MILLISECONDS) : null;
                    ok = ack != null && ack == BluetoothGatt.GATT_SUCCESS;
                    if (ok || !app.openring.core.withings.WatchUuid.retryNotifications(attempt) || !connected) break;
                    ring.log("watch: notifications not confirmed" + (ack == null ? "" : ", status " + ack) + ", again in "
                            + app.openring.core.withings.WatchUuid.NOTIFY_WAIT_MS / 1000 + " s");
                    SystemClock.sleep(app.openring.core.withings.WatchUuid.NOTIFY_WAIT_MS);
                }
            }
            ring.log("watch: notifications " + (ok ? "on" : "not confirmed"));
            return ok ? null : NOT_CONNECTED;
        }

        @Override
        public void send(byte[] msg) throws IOException, InterruptedException {
            List<byte[]> pieces = Frame.pieces(msg, mtu - 3);
            for (byte[] piece : pieces) {
                if (!connected || gatt == null) throw new IOException("link gone");
                writes.clear();
                boolean started = Gatt.startWrite(gatt, channel, piece);
                if (!started) throw new IOException("write refused");
                Integer st = writes.poll(STEP_MS, TimeUnit.MILLISECONDS);
                if (st == null || st != BluetoothGatt.GATT_SUCCESS) throw new IOException(st == null ? "write not confirmed" : "write status " + st);
            }
        }

        @Override
        public byte[] next(long ms) throws IOException, InterruptedException {
            long until = SystemClock.elapsedRealtime() + ms;
            while (true) {
                byte[] m = messages.poll(Math.min(250, Math.max(1, until - SystemClock.elapsedRealtime())), TimeUnit.MILLISECONDS);
                if (m != null) return m;
                if (!connected) throw new IOException("link gone");
                if (SystemClock.elapsedRealtime() >= until) return null;
            }
        }

        void close() {
            if (gatt != null && Gatt.close(gatt)) ring.log("watch: closed" + (assembler.dropped > 0 ? ", " + assembler.dropped + " pieces dropped" : ""));
            connected = false;
            gatt = null;
        }
    }
}
