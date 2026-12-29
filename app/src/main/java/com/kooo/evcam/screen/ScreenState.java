/*
 * Zeekr Shortcut - https://github.com/dts88/zeekr-shortcut-car
 * Copyright (C) 2026 dts88
 * SPDX-License-Identifier: GPL-3.0-only
 * Additional terms under GPL-3.0 section 7 apply to dts88's code; see NOTICE.md.
 */

package com.kooo.evcam.screen;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import com.kooo.evcam.AppLog;
import com.kooo.evcam.blackbox.BlackBox;
import com.kooo.evcam.recording.ScreenOffRecording;
import com.kooo.evcam.recovery.Recovery;
import com.kooo.evcam.telemetry.Readings;
import com.kooo.evcam.telemetry.Signal;
import com.kooo.evcam.telemetry.Telemetry;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class ScreenState {

    private static final String TAG = "ScreenState";
    static final long WAKE_POLL_MS = 2_000L;
    static final long WAKE_SETTLE_MAX_MS = 2_000L;
    static final long STARTUP_SETTLE_MAX_MS = 2_500L;

    public interface Listener {
        void onScreenOff();

        void onScreenOn();
    }

    public enum Source {
        VEHICLE,
        VEHICLE_READ,
        ANDROID,
        LOST
    }

    public static final class Now {
        public final boolean dark;
        public final Source source;
        public final long darkForMs;
        public final boolean androidOff;
        public final long androidOffForMs;
        public final Boolean vehicle;
        public final Boolean screenPowerEvent;
        public final Integer ignition;
        public final Telemetry.CarLink carLink;
        public final boolean interactive;
        public final boolean known;
        public final boolean wakePending;
        public final boolean litNeedsEvidence;
        public final long doorAgoMs;
        public final long touchAgoMs;
        public final Boolean seat;
        public final String doorWhich;

        Now(boolean dark, Source source, long darkForMs, boolean androidOff, long androidOffForMs, Boolean vehicle,
            Boolean screenPowerEvent, Integer ignition, Telemetry.CarLink carLink, boolean interactive, boolean known,
            boolean wakePending, boolean litNeedsEvidence, long doorAgoMs, long touchAgoMs, Boolean seat,
            String doorWhich) {
            this.dark = dark;
            this.source = source;
            this.darkForMs = darkForMs;
            this.androidOff = androidOff;
            this.androidOffForMs = androidOffForMs;
            this.vehicle = vehicle;
            this.screenPowerEvent = screenPowerEvent;
            this.ignition = ignition;
            this.carLink = carLink;
            this.interactive = interactive;
            this.known = known;
            this.wakePending = wakePending;
            this.litNeedsEvidence = litNeedsEvidence;
            this.doorAgoMs = doorAgoMs;
            this.touchAgoMs = touchAgoMs;
            this.seat = seat;
            this.doorWhich = doorWhich;
        }
    }

    private static final class Facts {
        final ScreenTransitions.State state;
        final long darkAtMs;
        final long androidOffAtMs;
        final Source source;
        final Boolean event;
        final Integer ignition;
        final long unpoweredLitAtMs;

        Facts(ScreenTransitions.State state, long darkAtMs, long androidOffAtMs, Source source, Boolean event,
              Integer ignition, long unpoweredLitAtMs) {
            this.state = state;
            this.darkAtMs = darkAtMs;
            this.androidOffAtMs = androidOffAtMs;
            this.source = source;
            this.event = event;
            this.ignition = ignition;
            this.unpoweredLitAtMs = unpoweredLitAtMs;
        }
    }

    private enum Settle {
        NONE,
        STARTUP,
        WAKE
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final List<Listener> LISTENERS = new ArrayList<>();
    private static final List<Runnable> WHEN_KNOWN = new ArrayList<>();
    private static Context app;
    private static boolean installed;
    private static volatile Facts facts = new Facts(new ScreenTransitions.State(false, null, 0), 0, 0, null, null, null, 0);
    private static volatile Settle settle = Settle.NONE;
    private static int settleGen;
    private static String wakeHow = "";
    private static boolean wakeCapped;
    private static boolean wakeOnLink;
    private static final PersonEvidence EVIDENCE = new PersonEvidence();
    private static String touchHow = "";
    private static boolean poweredAloneNoted;
    private static final RemoteMove REMOTE = new RemoteMove();

    private ScreenState() {
    }

    public static synchronized void install(Context context) {
        if (installed) {
            return;
        }
        installed = true;
        app = context.getApplicationContext();
        boolean off = !interactive(app);
        facts = new Facts(ScreenTransitions.initial(off), 0, 0, off ? Source.ANDROID : Source.VEHICLE_READ, null, null, 0);
        Telemetry telemetry = Telemetry.get();
        telemetry.addListener(VEHICLE);
        telemetry.keepCore(app);
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent intent) {
                String action = intent == null ? null : intent.getAction();
                if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                    androidWentOff();
                } else if (Intent.ACTION_SCREEN_ON.equals(action)) {
                    androidWentOn("broadcast");
                }
            }
        };
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            app.registerReceiver(receiver, filter);
        }
        if (off) {
            startWakePoll();
        } else if (telemetry.carLink() != Telemetry.CarLink.UNAVAILABLE) {
            settle = Settle.STARTUP;
            settleGen++;
            MAIN.postDelayed(STARTUP_CAP, STARTUP_SETTLE_MAX_MS);
        }
        AppLog.i(TAG, "installed, androidOff=" + off + " settle=" + settle);
        DisplayWatch.install(app);
    }

    public static boolean dark() {
        return facts.state.dark();
    }

    public static Source source() {
        Facts f = facts;
        return f.state.dark() ? f.source : null;
    }

    public static boolean androidOff() {
        return facts.state.androidOff;
    }

    public static boolean vehicleJudges() {
        return facts.state.vehicle != null;
    }

    public static boolean known() {
        return settle == Settle.NONE;
    }

    public static long darkForMs() {
        Facts f = facts;
        return f.state.dark() && f.darkAtMs > 0 ? SystemClock.elapsedRealtime() - f.darkAtMs : -1;
    }

    public static long androidOffForMs() {
        Facts f = facts;
        return f.state.dark() && f.androidOffAtMs > 0 ? SystemClock.elapsedRealtime() - f.androidOffAtMs : -1;
    }

    public static Now describeNow() {
        Facts f = facts;
        Settle s = settle;
        long now = SystemClock.elapsedRealtime();
        Telemetry telemetry = Telemetry.get();
        Readings r = telemetry.readings();
        boolean dark = f.state.dark();
        return new Now(dark, dark ? f.source : null, dark && f.darkAtMs > 0 ? now - f.darkAtMs : -1,
                f.state.androidOff, dark && f.androidOffAtMs > 0 ? now - f.androidOffAtMs : -1, f.state.vehicle,
                r.bool(Signal.SCREEN_POWER_EVENT), r.code(Signal.IGNITION), telemetry.carLink(),
                DisplayWatch.interactiveNow(), s == Settle.NONE, s == Settle.WAKE,
                ScreenTransitions.litNeedsEvidence(f.state), EVIDENCE.doorAgoMs(now), EVIDENCE.touchAgoMs(now),
                r.bool(Signal.SEAT_DRIVER), EVIDENCE.doorWhich());
    }

    public static boolean refresh() {
        Context context = app;
        if (context == null) {
            return dark();
        }
        if (interactive(context)) {
            androidWentOn("noticed");
            ScreenTransitions.State s = facts.state;
            if (!s.androidOff && Boolean.TRUE.equals(s.vehicle)) {
                Telemetry.get().reconcileNow(false, NOTHING);
            }
        } else {
            androidWentOff();
        }
        return dark();
    }

    public static void whenKnown(Runnable action) {
        if (settle == Settle.NONE) {
            action.run();
            return;
        }
        WHEN_KNOWN.add(action);
    }

    public static void addListener(Listener listener) {
        if (!LISTENERS.contains(listener)) {
            LISTENERS.add(listener);
        }
    }

    public static void removeListener(Listener listener) {
        LISTENERS.remove(listener);
    }

    private static final Runnable NOTHING = () -> {
    };

    private static final Telemetry.Listener VEHICLE = ScreenState::vehicleChanged;

    private static void vehicleChanged(Readings readings) {
        Telemetry.CarLink link = Telemetry.get().carLink();
        boolean connected = link == Telemetry.CarLink.CONNECTED;
        Boolean event = connected ? readings.bool(Signal.SCREEN_POWER_EVENT) : null;
        Integer ignition = connected ? readings.code(Signal.IGNITION) : null;
        long now = SystemClock.elapsedRealtime();
        if (connected) {
            EVIDENCE.doors(openDoors(readings), now);
        }
        ScreenTransitions.State before = facts.state;
        ScreenTransitions.State next = ScreenTransitions.verdict(before, link, event, ignition,
                EVIDENCE.door(now), EVIDENCE.touch(now), connected && seatTaken(readings), EVIDENCE.touchAtMs(), now);
        boolean linkSettled = ScreenTransitions.linkSettled(link,
                connected ? VehicleScreen.whileLit(event, ignition) : null, readings.knownCount());
        boolean startupEnds = settle == Settle.STARTUP && linkSettled;
        boolean wakeEnds = settle == Settle.WAKE && wakeOnLink && linkSettled;
        if (startupEnds) {
            endSettle();
        }
        if (before.unknownSinceMs == 0 && next.unknownSinceMs > 0) {
            BlackBox.noteImportant("Vehicle signals unreadable for screen/ignition (car link " + link
                    + "): treating as lit for up to " + ScreenTransitions.LOST_MAX_MS / 60_000L
                    + " min before assuming absent");
        }
        move(next, event, ignition);
        scheduleLostCheck(next, now);
        notePoweredAlone(next, connected, ignition);
        if (connected) {
            noteRemoteMove(REMOTE.readings(next.dark(), next.androidOff, readings.text(Signal.GEAR),
                    readings.bool(Signal.SEAT_DRIVER), VehicleScreen.ignitionLow(ignition),
                    readings.code(Signal.SENTRY_MODE), now), now);
        }
        if (startupEnds) {
            drainWhenKnown();
        }
        if (wakeEnds) {
            wakeRead(settleGen, false);
        }
    }

    private static final Runnable UNKNOWN_CHECK = () -> vehicleChanged(Telemetry.get().readings());

    private static final Runnable STARTUP_CAP = () -> {
        if (settle == Settle.STARTUP) {
            endSettle();
            AppLog.i(TAG, "no vehicle reading within " + STARTUP_SETTLE_MAX_MS + "ms after start: judged as unreadable");
            vehicleChanged(Telemetry.get().readings());
            drainWhenKnown();
        }
    };

    private static void androidWentOff() {
        if (settle == Settle.WAKE) {
            endSettle();
            BlackBox.noteImportant("Android woke (" + wakeHow + ") then turned off before vehicle signals arrived: still sleeping");
            drainWhenKnown();
            return;
        }
        Facts f = facts;
        if (f.state.androidOff) {
            return;
        }
        boolean startup = settle == Settle.STARTUP;
        if (startup) {
            endSettle();
        }
        ScreenTransitions.State next = ScreenTransitions.androidOff(f.state);
        move(next, f.event, f.ignition);
        scheduleLostCheck(next, SystemClock.elapsedRealtime());
        if (startup) {
            drainWhenKnown();
        }
    }

    private static void androidWentOn(String how) {
        if (!facts.state.androidOff || settle == Settle.WAKE) {
            return;
        }
        settle = Settle.WAKE;
        final int gen = ++settleGen;
        wakeHow = how;
        MAIN.removeCallbacks(WAKE_CAP);
        MAIN.postDelayed(WAKE_CAP, WAKE_SETTLE_MAX_MS);
        Telemetry telemetry = Telemetry.get();
        if (!awaitLink(telemetry)) {
            telemetry.reconcileNow(true, () -> wakeRead(gen, false));
        }
    }

    private static boolean awaitLink(Telemetry telemetry) {
        if (wakeOnLink) {
            return false;
        }
        telemetry.retryLinkIfFailed();
        if (telemetry.carLink() != Telemetry.CarLink.CONNECTING) {
            return false;
        }
        wakeOnLink = true;
        return true;
    }

    private static final Runnable WAKE_CAP = () -> wakeRead(settleGen, true);

    private static void wakeRead(int gen, boolean capped) {
        if (settle != Settle.WAKE || gen != settleGen) {
            return;
        }
        Telemetry telemetry = Telemetry.get();
        if (!capped && awaitLink(telemetry)) {
            return;
        }
        endSettle();
        Context context = app;
        if (context != null && !interactive(context)) {
            BlackBox.noteImportant("Android woke (" + wakeHow + ") then turned off before vehicle signals arrived: still sleeping");
            drainWhenKnown();
            return;
        }
        boolean connected = telemetry.carLinkConnected();
        Readings r = telemetry.readings();
        Boolean event = connected ? r.bool(Signal.SCREEN_POWER_EVENT) : null;
        Integer ignition = connected ? r.code(Signal.IGNITION) : null;
        wakeCapped = capped && connected;
        long now = SystemClock.elapsedRealtime();
        if (connected && !capped) {
            EVIDENCE.doors(openDoors(r), now);
        }
        ScreenTransitions.State next = ScreenTransitions.verdict(ScreenTransitions.androidOn(facts.state), telemetry.carLink(),
                capped ? null : event, capped ? null : ignition, EVIDENCE.door(now), EVIDENCE.touch(now),
                connected && !capped && seatTaken(r), EVIDENCE.touchAtMs(), now);
        move(next, event, ignition);
        scheduleLostCheck(next, now);
        drainWhenKnown();
    }

    private static final Runnable WAKE_POLL = new Runnable() {
        @Override
        public void run() {
            if (!facts.state.androidOff) {
                return;
            }
            Context context = app;
            if (context != null && interactive(context)) {
                androidWentOn("noticed");
            }
            MAIN.postDelayed(this, WAKE_POLL_MS);
        }
    };

    private static void startWakePoll() {
        MAIN.removeCallbacks(WAKE_POLL);
        MAIN.postDelayed(WAKE_POLL, WAKE_POLL_MS);
    }

    private static void endSettle() {
        settle = Settle.NONE;
        settleGen++;
        wakeOnLink = false;
        MAIN.removeCallbacks(STARTUP_CAP);
        MAIN.removeCallbacks(WAKE_CAP);
    }

    private static void drainWhenKnown() {
        if (WHEN_KNOWN.isEmpty()) {
            return;
        }
        List<Runnable> queued = new ArrayList<>(WHEN_KNOWN);
        WHEN_KNOWN.clear();
        for (Runnable action : queued) {
            try {
                action.run();
            } catch (RuntimeException e) {
                AppLog.w(TAG, "deferred action failed: " + e);
            }
        }
    }

    private static void move(ScreenTransitions.State next, Boolean event, Integer ignition) {
        Facts before = facts;
        ScreenTransitions.Edge edge = ScreenTransitions.edge(before.state, next);
        long now = SystemClock.elapsedRealtime();
        long darkAt = before.darkAtMs;
        long offAt = before.androidOffAtMs;
        Source source = before.source;
        if (edge == ScreenTransitions.Edge.DARK) {
            darkAt = now;
            offAt = next.androidOff ? now : 0;
            source = next.androidOff ? Source.ANDROID
                    : before.state.unknownSinceMs > 0 && VehicleScreen.whileLit(event, ignition) == null ? Source.LOST
                    : Source.VEHICLE;
        } else if (edge == ScreenTransitions.Edge.HEAD_UNIT_SLEEPS) {
            offAt = now;
        } else if (edge == ScreenTransitions.Edge.WOKE_WHILE_DARK) {
            offAt = 0;
        } else if (edge == ScreenTransitions.Edge.LIT) {
            darkAt = 0;
            offAt = 0;
            source = null;
        }
        long unpoweredAt = !next.dark() || !Boolean.FALSE.equals(event) ? 0
                : before.unpoweredLitAtMs > 0 ? before.unpoweredLitAtMs
                : Boolean.TRUE.equals(next.vehicle) && VehicleScreen.unpoweredLit(event, ignition) ? now : 0;
        Facts after = new Facts(next, darkAt, offAt, source, event, ignition, unpoweredAt);
        facts = after;
        if (edge != null) {
            try {
                switch (edge) {
                    case DARK:
                        wentDark(before, after);
                        break;
                    case HEAD_UNIT_SLEEPS:
                        headUnitSleeps(after);
                        break;
                    case WOKE_WHILE_DARK:
                        wokeWhileDark(after);
                        break;
                    default:
                        wentLit(before, after);
                        break;
                }
            } catch (RuntimeException e) {
                AppLog.e(TAG, "edge " + edge + " failed", e);
                BlackBox.noteImportant("ScreenState: edge " + edge + " failed (" + e + ")");
            }
        }
        Parked.screenMoved(before.state, next, edge);
        noteUnpoweredLit(before, after, now);
    }

    private static void noteUnpoweredLit(Facts before, Facts after, long now) {
        if (before.unpoweredLitAtMs == 0 && after.unpoweredLitAtMs > 0) {
            BlackBox.noteImportant("Screen lit while car unpowered (ign ACC or lower): kept dark (screen_power_event="
                    + VehicleScreen.eventText(after.event) + ", ign=" + VehicleScreen.ignitionText(after.ignition) + ")");
        } else if (before.unpoweredLitAtMs > 0 && after.unpoweredLitAtMs == 0 && after.state.dark()) {
            BlackBox.noteImportant("Unpowered screen-lit period ended, still dark (screen_power_event="
                    + VehicleScreen.eventText(after.event) + ", ign=" + VehicleScreen.ignitionText(after.ignition)
                    + "), lasted " + (now - before.unpoweredLitAtMs) / 1000 + "s");
        }
    }

    private static void wentDark(Facts before, Facts after) {
        BlackBox.noteImportant("Screen dark (" + (after.source == Source.ANDROID
                ? "Android screen off; screen_power_event=" + VehicleScreen.eventText(after.event)
                + ", ign=" + VehicleScreen.ignitionText(after.ignition)
                : after.source == Source.LOST
                ? "vehicle signals lost for " + ScreenTransitions.LOST_MAX_MS / 60_000L
                + " min with no touch: assumed absent; Android still on"
                : "vehicle signals: screen_power_event"
                + VehicleScreen.change(VehicleScreen.eventText(before.event), VehicleScreen.eventText(after.event))
                + ", ign" + VehicleScreen.change(VehicleScreen.ignitionText(before.ignition),
                VehicleScreen.ignitionText(after.ignition)) + "; Android still on")
                + ")");
        // 下车之前的证据到此作废：再亮要人再拉一次车门、再碰一次应用；这一下还读到开着的车门，要先关上、再拉开才算
        Telemetry telemetry = Telemetry.get();
        EVIDENCE.wentDark(telemetry.carLinkConnected() && doorOpen(telemetry.readings()));
        ScreenOffRecording.onScreenOff(app);
        com.kooo.evcam.camera.CameraKeeper.get(app).screenOff(after.state.androidOff);
        for (Listener listener : new ArrayList<>(LISTENERS)) {
            try {
                listener.onScreenOff();
            } catch (RuntimeException e) {
                AppLog.e(TAG, "onScreenOff failed in " + listener, e);
                BlackBox.noteImportant("ScreenState: listener onScreenOff failed (" + e + "), continuing");
            }
        }
        if (after.state.androidOff) {
            startWakePoll();
        }
    }

    private static void headUnitSleeps(Facts after) {
        long darkMs = after.darkAtMs > 0 ? after.androidOffAtMs - after.darkAtMs : -1;
        BlackBox.noteImportant("Head unit sleeping (Android off): "
                + (darkMs < 0 ? "dark start unknown" : "+" + darkMs / 1000 + "s after dark")
                + "; screen_power_event=" + VehicleScreen.eventText(after.event)
                + ", ign=" + VehicleScreen.ignitionText(after.ignition));
        // 车机要睡由相机管家自己判（ChannelRules.headUnitSleeps：安卓熄屏、没在开车），录像停不停也是它定
        // （2026-11-02「熄屏判断收归通道调度」，以前这里先叫录像那一侧照它那张表判）。
        // 相机：通道眼里的熄屏也看安卓熄没熄屏（车机要睡不等黑满 30 秒，ChannelRules.darkForChannel）—— 叫醒调度，不等下一个两秒
        com.kooo.evcam.camera.CameraKeeper.factsChanged();
        long now = SystemClock.elapsedRealtime();
        noteRemoteMove(REMOTE.headUnitSleeps(now), now);
        startWakePoll();
    }

    private static void wokeWhileDark(Facts after) {
        MAIN.removeCallbacks(WAKE_POLL);
        long darkMs = after.darkAtMs > 0 ? SystemClock.elapsedRealtime() - after.darkAtMs : -1;
        BlackBox.noteImportant("Android woke (" + wakeHow + ") without human presence evidence (screen_power_event="
                + VehicleScreen.eventText(after.event) + ", ign=" + VehicleScreen.ignitionText(after.ignition)
                + (wakeCapped ? "; vehicle signals timed out after " + WAKE_SETTLE_MAX_MS / 1000 + "s" : "")
                + "): head unit awake, screen dark, holding restore"
                + (darkMs < 0 ? "" : ", +" + darkMs / 1000 + "s after dark"));
        wakeCapped = false;
        com.kooo.evcam.camera.CameraKeeper.factsChanged();
    }

    private static void wentLit(Facts before, Facts after) {
        MAIN.removeCallbacks(WAKE_POLL);
        long now = SystemClock.elapsedRealtime();
        long darkMs = before.darkAtMs > 0 ? now - before.darkAtMs : -1;
        boolean door = EVIDENCE.door(now);
        String doorWhich = EVIDENCE.doorWhich();
        boolean touch = EVIDENCE.touch(now);
        Telemetry telemetry = Telemetry.get();
        boolean seat = telemetry.carLinkConnected() && seatTaken(telemetry.readings());
        // 总原则（规格 §0）：停车熄屏是特殊情况；人回来了，特殊情况就结束了，回到用户设定的状态
        BlackBox.noteImportant("Screen lit (" + (after.state.vehicle == null ? "no vehicle API, Android-only: Android on"
                : (door ? "door=" + (doorWhich == null ? "open " : doorWhich + " ") : "")
                + (touch ? "touch=" + touchHow + " " : "") + (seat ? "driverSeat=occupied" : "")
                + "; vehicle: screen_power_event"
                + VehicleScreen.change(VehicleScreen.eventText(before.event), VehicleScreen.eventText(after.event))
                + ", ign" + VehicleScreen.change(VehicleScreen.ignitionText(before.ignition),
                VehicleScreen.ignitionText(after.ignition)))
                + (before.state.androidOff ? "; Android: " + wakeHow : "")
                + ")" + (darkMs < 0 ? "" : ", dark for " + darkMs / 1000 + "s"));
        wakeCapped = false;
        Parked.leave();
        ScreenOffRecording.onScreenOn();
        com.kooo.evcam.camera.CameraKeeper.get(app).screenOn();
        Recovery.bringBackUiAfterScreenOn(app);
        Recovery.restore(app, "screen-on");
        for (Listener listener : new ArrayList<>(LISTENERS)) {
            try {
                listener.onScreenOn();
            } catch (RuntimeException e) {
                AppLog.e(TAG, "onScreenOn failed in " + listener, e);
                BlackBox.noteImportant("ScreenState: listener onScreenOn failed (" + e + "), continuing");
            }
        }
    }

    private static void notePoweredAlone(ScreenTransitions.State s, boolean connected, Integer ignition) {
        boolean alone = s.dark() && !s.androidOff && s.vehicle != null && connected
                && Boolean.FALSE.equals(VehicleScreen.ignitionLow(ignition));
        if (alone == poweredAloneNoted) {
            return;
        }
        poweredAloneNoted = alone;
        if (alone) {
            BlackBox.noteImportant("Car powered (ign=" + VehicleScreen.ignitionText(ignition)
                    + ") without human presence evidence (no door/touch/seat): kept dark, holding restore");
        } else if (s.dark()) {
            BlackBox.noteImportant("Powered-without-presence period ended, still dark (ign="
                    + VehicleScreen.ignitionText(ignition) + ")");
        }
    }

    private static void noteRemoteMove(RemoteMove.Change change, long now) {
        if (change == RemoteMove.Change.STARTED) {
            BlackBox.noteImportant("Remote move (inferred): dark, no presence, gear=" + REMOTE.gear()
                    + ", driver seat empty (keeping dark/parked; sentry=" + REMOTE.sentryAtStart() + ")");
        } else if (change == RemoteMove.Change.ENDED) {
            RemoteMove.End end = REMOTE.end();
            long lag = REMOTE.quietLagMs(now);
            BlackBox.noteImportant("Remote move (inferred) ended ("
                    + (end == RemoteMove.End.PERSON ? "human presence detected" : end == RemoteMove.End.SLEEP ? "head unit sleeping"
                    : "gear P & ign<=ACC for " + RemoteMove.QUIET_MS / 1000 + "s")
                    + "): duration " + REMOTE.durationMs(now) / 1000 + "s; gear D=" + REMOTE.drive()
                    + " R=" + REMOTE.reverse() + " N=" + REMOTE.neutral()
                    + "; ign on=" + REMOTE.powerOn() + " off=" + REMOTE.powerOff()
                    + "; sentry " + REMOTE.sentryAtStart() + "->" + REMOTE.sentryNow()
                    + (lag > 0 ? "; settled " + lag / 1000 + "s ago" : ""));
        }
    }

    private static boolean seatTaken(Readings r) {
        return Boolean.TRUE.equals(r.bool(Signal.SEAT_DRIVER));
    }

    private static final Signal[] SIDE_DOORS = {Signal.DOOR_DRIVER, Signal.DOOR_PASSENGER, Signal.DOOR_REAR_LEFT,
            Signal.DOOR_REAR_RIGHT};

    private static boolean doorOpen(Readings r) {
        return openDoors(r) != null;
    }

    private static String openDoors(Readings r) {
        StringBuilder which = new StringBuilder();
        for (Signal door : SIDE_DOORS) {
            if (Boolean.TRUE.equals(r.bool(door))) {
                which.append(which.length() == 0 ? "" : "+").append(door.name().toLowerCase(Locale.US));
            }
        }
        return which.length() == 0 ? null : which.toString();
    }

    private static void scheduleLostCheck(ScreenTransitions.State s, long now) {
        MAIN.removeCallbacks(UNKNOWN_CHECK);
        if (s.unknownSinceMs > 0) {
            MAIN.postDelayed(UNKNOWN_CHECK,
                    Math.max(0L, Math.max(s.unknownSinceMs, EVIDENCE.touchAtMs()) + ScreenTransitions.LOST_MAX_MS - now));
        }
    }

    public static void touched(android.view.MotionEvent event, String how) {
        if (event != null && event.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
            userActed(how);
        }
    }

    public static void keyed(android.view.KeyEvent event, String how) {
        if (event != null && event.getAction() == android.view.KeyEvent.ACTION_DOWN) {
            userActed(how);
        }
    }

    public static void userActed(String how) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            MAIN.post(() -> userActed(how));
            return;
        }
        if (!installed) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        EVIDENCE.touched(now);
        ScreenTransitions.State s = facts.state;
        if (s.vehicle == null) {
            return;
        }
        if (!s.dark()) {
            scheduleLostCheck(s, now);
            return;
        }
        touchHow = how;
        if (s.androidOff) {
            refresh();
            return;
        }
        if (settle == Settle.NONE) {
            vehicleChanged(Telemetry.get().readings());
        }
    }

    private static boolean interactive(Context context) {
        PowerManager power = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        return power == null || power.isInteractive();
    }
}
