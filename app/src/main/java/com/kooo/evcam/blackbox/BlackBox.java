/*
 * Zeekr Shortcut - https://github.com/dts88/zeekr-shortcut-car
 * Copyright (C) 2026 dts88
 * SPDX-License-Identifier: GPL-3.0-only
 * Additional terms under GPL-3.0 section 7 apply to dts88's code; see NOTICE.md.
 */

package com.kooo.evcam.blackbox;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;

import com.kooo.evcam.AppLog;
import com.kooo.evcam.StorageHelper;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public final class BlackBox {

    private static final String TAG = "BlackBox";
    private static final String DIR = "blackbox";
    private static final String FILE = "events.log";
    private static final String OLD_FILE = "events.1.log";
    static final String USB_FILE = "blackbox.log";
    private static final String USB_OLD_FILE = "blackbox.1.log";
    private static final long USB_FILE_LIMIT_BYTES = 2L * 1024L * 1024L;

    private static final long FILE_LIMIT_BYTES = 512L * 1024L;

    private static final long COUNT_FLUSH_MS = 5 * 60 * 1000L;

    private static final int PENDING_LIMIT = 200;

    private static final Object LOCK = new Object();
    private static final HandlerThread THREAD = new HandlerThread("blackbox");
    private static final Handler BOX;
    private static final HandlerThread USB_THREAD = new HandlerThread("blackbox-usb");
    private static final Handler USB;

    static {
        THREAD.start();
        BOX = new Handler(THREAD.getLooper());
        USB_THREAD.start();
        USB = new Handler(USB_THREAD.getLooper());
    }

    private static int usbMissed;
    private static boolean usbFailing;
    private static final List<String> PENDING = new ArrayList<>();
    private static final Map<String, int[]> COUNTS = new LinkedHashMap<>();

    private static volatile Context appContext;
    private static volatile boolean started;
    private static long lastCountFlushMs;
    private static long startedAtMs;
    private static volatile boolean starterNoted;
    private static volatile boolean rebootedSinceLastRun;

    private BlackBox() {
    }

    public static void attach(Context context, String starter) {
        if (context == null) {
            return;
        }
        boolean first;
        synchronized (LOCK) {
            first = !started;
            if (first) {
                started = true;
            }
            if (appContext == null) {
                appContext = context.getApplicationContext();
            }
        }
        if (!first) {
            noteStarterIfInformative(starter);
            return;
        }
        startedAtMs = SystemClock.elapsedRealtime();
        noteImportant("==== Process started, starter: " + starter + " ====");
        noteBootIfNew(appContext, starter);
        final Context app = appContext;
        BOX.post(() -> {
            noteVersionIfNew(app);
            noteImportant("Switches: " + describeSwitches(app));
            appendPreviousExits();
        });
    }

    private static void noteStarterIfInformative(String starter) {
        if (starterNoted || starter == null) {
            return;
        }
        boolean informative = starter.equals("WorkManager")
                || starter.equals("WakeAlarm")
                || starter.equals("PersistedJob")
                || starter.equals("BtWake")
                || starter.startsWith("BootReceiver")
                || starter.startsWith("Activity:");
        if (!informative) {
            return;
        }
        starterNoted = true;
        noteImportant("Launched by: " + starter + " (+"
                + (SystemClock.elapsedRealtime() - startedAtMs) + " ms after process start)");
    }

    public static boolean rebootedSinceLastRun() {
        return rebootedSinceLastRun;
    }

    public static String describeSwitches(Context context) {
        if (context == null) {
            return "(no context)";
        }
        try {
            com.kooo.evcam.AppConfig c = new com.kooo.evcam.AppConfig(context);
            return "autoStartOnBoot=" + onOff(c.isAutoStartOnBoot())
                    + " autoRecord=" + onOff(c.isAutoStartRecording())
                    + " screenOffWakeRec=" + onOff(c.isScreenOffRecordingEnabled())
                    + (c.isScreenOffRecordingStoredOn() && !c.isScreenOffRecordingEnabled()
                            ? "(stored_on_dev_locked)" : "")
                    + (c.isScreenOffRecordingEnabled() ? "(max_" + c.getScreenOffWakeMinutes() + "m)" : "")
                    + " screenOffKeepRec=" + onOff(c.isScreenOffKeepRecording())
                    + " superMirror=" + onOff(c.isRearViewEnabled())
                    + " mirrorBtnMode=" + onOff(c.isRearViewButtonMode())
                    + " sideView=" + onOff(c.isSideViewEnabled())
                    + " floatingBtn=" + onOff(c.isRecordingFloatingEnabled())
                    + " sentryAlerts=" + sentryAlerts(context);
        } catch (Throwable t) {
            return "(failed to read switches: " + t + ")";
        }
    }

    private static String onOff(boolean on) {
        return on ? "ON" : "OFF";
    }

    private static String sentryAlerts(Context context) {
        com.kooo.evcam.alarm.AlertStore alerts = com.kooo.evcam.alarm.AlertStore.of(context);
        if (!alerts.isOn()) {
            return "OFF";
        }
        return alerts.service() + (alerts.picture() ? "(photo)" : "") + (alerts.ready() ? "" : "(unconfigured)");
    }

    public static String afterScreenOff() {
        long ms = com.kooo.evcam.screen.ScreenState.darkForMs();
        if (ms < 0) {
            return "";
        }
        long off = com.kooo.evcam.screen.ScreenState.androidOffForMs();
        return ", screenOff +" + ms + "ms" + (off < 0 ? "" : ", androidOff +" + off + "ms");
    }

    public static boolean isAttached() {
        return appContext != null;
    }

    // ================================================================= Note

    public static void note(String event) {
        write(event, false);
    }

    public static void noteImportant(String event) {
        write(event, true);
    }

    public static void count(String kind) {
        boolean firstTime;
        synchronized (LOCK) {
            int[] slot = COUNTS.get(kind);
            if (slot == null) {
                slot = new int[]{0};
                COUNTS.put(kind, slot);
                firstTime = true;
            } else {
                firstTime = false;
            }
            slot[0]++;
        }
        if (firstTime) {
            note("First seen: " + kind);
        }
        flushCountsIfDue();
    }

    public static void flushCountsIfDue() {
        long now = SystemClock.elapsedRealtime();
        StringBuilder line = null;
        synchronized (LOCK) {
            if (COUNTS.isEmpty() || now - lastCountFlushMs < COUNT_FLUSH_MS) {
                return;
            }
            lastCountFlushMs = now;
            line = new StringBuilder("Event counts:");
            for (Map.Entry<String, int[]> entry : COUNTS.entrySet()) {
                line.append(' ').append(shortAction(entry.getKey()))
                        .append('=').append(entry.getValue()[0]);
            }
            COUNTS.clear();
        }
        note(line.toString());
    }

    private static void write(String event, boolean sync) {
        final String line = stamp() + "  " + event;
        BOX.post(() -> writeNow(line, sync));
    }

    public static void flush(long timeoutMs) {
        Looper here = Looper.myLooper();
        if (here == THREAD.getLooper() || here == USB_THREAD.getLooper()) {
            return;
        }
        long deadline = SystemClock.uptimeMillis() + timeoutMs;
        drain(BOX, deadline);
        drain(USB, deadline);
    }

    private static void drain(Handler handler, long deadline) {
        long left = deadline - SystemClock.uptimeMillis();
        if (left <= 0) {
            return;
        }
        CountDownLatch done = new CountDownLatch(1);
        handler.post(done::countDown);
        try {
            done.await(left, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void writeNow(String line, boolean sync) {
        Context context = appContext;
        if (context == null) {
            synchronized (LOCK) {
                if (PENDING.size() < PENDING_LIMIT) {
                    PENDING.add(line);
                }
            }
            return;
        }
        List<String> batch = null;
        synchronized (LOCK) {
            if (!PENDING.isEmpty()) {
                batch = new ArrayList<>(PENDING);
                PENDING.clear();
            }
        }
        try {
            File file = fileIn(context);
            rotateIfBig(file, OLD_FILE, FILE_LIMIT_BYTES);
            synchronized (LOCK) {
                try (FileOutputStream out = new FileOutputStream(file, true);
                     Writer writer = new OutputStreamWriter(out, StandardCharsets.UTF_8)) {
                    if (batch != null) {
                        for (String pending : batch) {
                            writer.write(pending);
                            writer.write('\n');
                        }
                    }
                    writer.write(line);
                    writer.write('\n');
                    writer.flush();
                    if (sync) {
                        out.getFD().sync();
                    }
                }
            }
        } catch (Throwable t) {
            AppLog.w(TAG, "Failed writing BlackBox: " + t);
        }
        List<String> lines = batch != null ? batch : new ArrayList<>(1);
        lines.add(line);
        USB.post(() -> writeUsb(lines, sync));
    }

    private static void writeUsb(List<String> lines, boolean sync) {
        Context context = appContext;
        File dir = context == null ? null : StorageHelper.usbLogDir(context);
        if (dir == null) {
            usbMissed += lines.size();
            return;
        }
        try {
            File file = new File(dir, USB_FILE);
            rotateIfBig(file, USB_OLD_FILE, USB_FILE_LIMIT_BYTES);
            try (FileOutputStream out = new FileOutputStream(file, true);
                 Writer writer = new OutputStreamWriter(out, StandardCharsets.UTF_8)) {
                if (usbMissed > 0) {
                    writer.write(stamp() + "  (USB log resumed here: missed " + usbMissed
                            + " line(s) while USB was absent or unwritable; private log has them)\n");
                }
                for (String each : lines) {
                    writer.write(each);
                    writer.write('\n');
                }
                writer.flush();
                if (sync) {
                    out.getFD().sync();
                }
            }
            usbMissed = 0;
            usbFailing = false;
        } catch (Throwable t) {
            usbMissed += lines.size();
            if (!usbFailing) {
                usbFailing = true;
                AppLog.w(TAG, "Failed writing USB BlackBox: " + t);
            }
        }
    }

    private static File fileIn(Context context) {
        File dir = new File(context.getFilesDir(), DIR);
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return new File(dir, FILE);
    }

    private static void rotateIfBig(File file, String oldName, long limitBytes) {
        try {
            if (file.length() < limitBytes) {
                return;
            }
            File old = new File(file.getParentFile(), oldName);
            if (old.exists() && !old.delete()) {
                return;
            }
            if (!file.renameTo(old)) {
                AppLog.w(TAG, "BlackBox rotation failed, continuing with original file");
            }
        } catch (Throwable t) {
            AppLog.w(TAG, "BlackBox rotation error: " + t);
        }
    }

    // ================================================================= Previous exits

    private static void appendPreviousExits() {
        Context context = appContext;
        if (context == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return;
        }
        try {
            ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) {
                return;
            }
            List<ApplicationExitInfo> exits =
                    am.getHistoricalProcessExitReasons(context.getPackageName(), 0, 5);
            if (exits == null || exits.isEmpty()) {
                note("(system has no recorded previous process exits)");
                return;
            }
            noteNewestAnrTrace(context, exits);
            SharedPreferences seen = context.getSharedPreferences(SEEN_PREFS, Context.MODE_PRIVATE);
            long lastSeen = seen.getLong(KEY_LAST_EXIT, 0L);
            long newest = lastSeen;
            for (ApplicationExitInfo exit : exits) {
                if (exit.getTimestamp() <= lastSeen) {
                    continue;
                }
                newest = Math.max(newest, exit.getTimestamp());
                note("Previous exit: " + wallClock(exit.getTimestamp())
                        + " pid=" + exit.getPid()
                        + " reason=" + reasonName(exit.getReason())
                        + " status=" + exit.getStatus()
                        + " importance=" + exit.getImportance()
                        + (exit.getDescription() != null ? " (" + exit.getDescription() + ")" : ""));
            }
            if (newest > lastSeen) {
                seen.edit().putLong(KEY_LAST_EXIT, newest).apply();
            }
        } catch (Throwable t) {
            AppLog.w(TAG, "Failed reading historical exit reasons: " + t);
        }
    }

    private static final String KEY_BOOT_WALL = "boot_wall_ms";
    private static final String KEY_BOOT_ELAPSED = "boot_elapsed_ms";
    private static final long SAME_BOOT_SLACK_MS = 5 * 60 * 1000L;

    private static void noteBootIfNew(Context context, String starter) {
        try {
            long elapsed = SystemClock.elapsedRealtime();
            long bootWall = System.currentTimeMillis() - elapsed;
            SharedPreferences seen = context.getSharedPreferences(SEEN_PREFS, Context.MODE_PRIVATE);
            long lastWall = seen.getLong(KEY_BOOT_WALL, 0L);
            long lastElapsed = seen.getLong(KEY_BOOT_ELAPSED, 0L);
            boolean first = lastWall == 0L;
            boolean rebooted = !first && (elapsed < lastElapsed
                    || Math.abs(bootWall - lastWall) > SAME_BOOT_SLACK_MS);
            seen.edit().putLong(KEY_BOOT_WALL, bootWall).putLong(KEY_BOOT_ELAPSED, elapsed).apply();
            if (first) {
                noteImportant("Head unit booted at " + wallClock(bootWall) + " (first record)");
            } else if (rebooted) {
                rebootedSinceLastRun = true;
                noteImportant("Head unit REBOOTED: current boot " + wallClock(bootWall)
                        + " (prev boot " + wallClock(lastWall) + "), first app run "
                        + (elapsed / 60000) + " min after boot, starter=" + starter);
            }
        } catch (Throwable t) {
            AppLog.w(TAG, "noteBootIfNew: " + t);
        }
    }

    private static void noteVersionIfNew(Context context) {
        try {
            android.content.pm.PackageInfo info = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0);
            String now = info.versionName;
            SharedPreferences seen = context.getSharedPreferences(SEEN_PREFS, Context.MODE_PRIVATE);
            String last = seen.getString(KEY_LAST_VERSION, null);
            if (now != null && !now.equals(last)) {
                seen.edit().putString(KEY_LAST_VERSION, now).apply();
                noteImportant(last == null ? "Version " + now + " (first record)"
                        : "Version changed: " + last + " -> " + now
                                + " (adjacent SIGNALED exit is expected from upgrade)");
            }
            noteFirstRunOfInstall(seen, info.lastUpdateTime);
        } catch (Throwable t) {
            AppLog.w(TAG, "noteVersionIfNew: " + t);
        }
    }

    private static void noteFirstRunOfInstall(SharedPreferences seen, long installedAt) {
        if (installedAt <= 0 || seen.getLong(KEY_LAST_INSTALL, 0L) == installedAt) {
            return;
        }
        seen.edit().putLong(KEY_LAST_INSTALL, installedAt).apply();
        long startedWall = System.currentTimeMillis() - (SystemClock.elapsedRealtime() - startedAtMs);
        noteImportant("First run of install +" + String.format(Locale.US, "%.1f", (startedWall - installedAt) / 1000f)
                + "s after install (installed " + wallClock(installedAt) + ")");
    }

    private static final String KEY_LAST_VERSION = "last_version";
    private static final String KEY_LAST_INSTALL = "last_install_ts";
    private static final String SEEN_PREFS = "blackbox_seen";
    private static final String KEY_LAST_ANR = "last_anr_ts";
    private static final String KEY_LAST_EXIT = "last_exit_ts";
    private static final int ANR_FRAMES = 25;

    private static void noteNewestAnrTrace(Context context, List<ApplicationExitInfo> exits) {
        ApplicationExitInfo anr = null;
        for (ApplicationExitInfo exit : exits) {
            if (exit.getReason() == ApplicationExitInfo.REASON_ANR) {
                anr = exit;
                break;
            }
        }
        if (anr == null) {
            return;
        }
        SharedPreferences seen = context.getSharedPreferences(SEEN_PREFS, Context.MODE_PRIVATE);
        if (seen.getLong(KEY_LAST_ANR, 0L) >= anr.getTimestamp()) {
            return;
        }
        seen.edit().putLong(KEY_LAST_ANR, anr.getTimestamp()).apply();

        List<String> frames = mainThreadOf(anr);
        noteImportant("ANR trace: " + wallClock(anr.getTimestamp()) + " pid=" + anr.getPid()
                + (frames.isEmpty() ? ", no main thread trace available" : ", main thread:"));
        for (String frame : frames) {
            note("ANR main | " + frame);
        }
    }

    private static List<String> mainThreadOf(ApplicationExitInfo anr) {
        List<String> out = new ArrayList<>();
        try (InputStream in = anr.getTraceInputStream()) {
            if (in == null) {
                return out;
            }
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            boolean inMain = false;
            String line;
            while ((line = reader.readLine()) != null) {
                if (!inMain) {
                    if (line.startsWith("\"main\"")) {
                        inMain = true;
                        out.add(line.trim());
                    }
                    continue;
                }
                if (line.trim().isEmpty()) {
                    break;
                }
                out.add(line.trim());
                if (out.size() >= ANR_FRAMES) {
                    break;
                }
            }
        } catch (Throwable t) {
            AppLog.w(TAG, "Failed reading ANR trace: " + t);
        }
        return out;
    }

    private static String reasonName(int reason) {
        switch (reason) {
            case ApplicationExitInfo.REASON_ANR: return "ANR";
            case ApplicationExitInfo.REASON_CRASH: return "CRASH";
            case ApplicationExitInfo.REASON_CRASH_NATIVE: return "CRASH_NATIVE";
            case ApplicationExitInfo.REASON_DEPENDENCY_DIED: return "DEPENDENCY_DIED";
            case ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE: return "EXCESSIVE_RESOURCE_USAGE";
            case ApplicationExitInfo.REASON_EXIT_SELF: return "EXIT_SELF(System.exit)";
            case ApplicationExitInfo.REASON_INITIALIZATION_FAILURE: return "INITIALIZATION_FAILURE";
            case ApplicationExitInfo.REASON_LOW_MEMORY: return "LOW_MEMORY";
            case ApplicationExitInfo.REASON_OTHER: return "OTHER";
            case ApplicationExitInfo.REASON_PERMISSION_CHANGE: return "PERMISSION_CHANGE";
            case ApplicationExitInfo.REASON_SIGNALED: return "SIGNALED";
            case ApplicationExitInfo.REASON_USER_REQUESTED: return "USER_REQUESTED";
            case ApplicationExitInfo.REASON_USER_STOPPED: return "USER_STOPPED";
            case ApplicationExitInfo.REASON_UNKNOWN: return "UNKNOWN";
            default: return "reason=" + reason;
        }
    }

    // ================================================================= Export

    public static String export(Context context, int maxChars) {
        if (context == null) {
            return "(no context)\n";
        }
        flush(500);
        StringBuilder sb = new StringBuilder();
        try {
            File dir = new File(context.getFilesDir(), DIR);
            File file = new File(dir, FILE);
            File old = new File(dir, OLD_FILE);
            if (!file.isFile() && !old.isFile()) {
                return "No entries yet.\n";
            }
            String text = tail(joined(readIfThere(old), readIfThere(file)), maxChars);
            sb.append(text);
            if (!text.endsWith("\n")) {
                sb.append('\n');
            }
        } catch (IOException e) {
            sb.append("!! Read failed: ").append(e).append('\n');
        }
        return sb.toString();
    }

    public static String exportUsbBefore(Context context, String shown, int maxChars) {
        File dir = context == null ? null : StorageHelper.usbLogDir(context);
        if (dir == null) {
            return "(none: storage is not USB, or USB drive is not mounted)\n";
        }
        try {
            String usb = joined(readIfThere(new File(dir, USB_OLD_FILE)), readIfThere(new File(dir, USB_FILE)));
            if (usb.isEmpty()) {
                return "(none on USB yet)\n";
            }
            String older = olderPart(usb, shown);
            if (older == null) {
                return "(could not align with private log; showing tail of USB log)\n" + tail(usb, maxChars);
            }
            if (older.isEmpty()) {
                return "(no earlier entries on USB)\n";
            }
            return tail(older, maxChars);
        } catch (IOException e) {
            return "!! Read failed: " + e + "\n";
        }
    }

    static String olderPart(String usb, String shown) {
        String first = firstRecord(shown);
        if (first == null || usb == null) {
            return null;
        }
        if (usb.startsWith(first + "\n")) {
            return "";
        }
        int at = usb.indexOf("\n" + first + "\n");
        return at < 0 ? null : usb.substring(0, at + 1);
    }

    static String firstRecord(String shown) {
        if (shown == null) {
            return null;
        }
        for (String line : shown.split("\n")) {
            if (!line.isEmpty() && !line.startsWith("…")) {
                return line;
            }
        }
        return null;
    }

    private static String readIfThere(File file) throws IOException {
        return file.isFile()
                ? new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8) : "";
    }

    static String joined(String older, String current) {
        if (older == null || older.isEmpty()) {
            return current == null ? "" : current;
        }
        return (older.endsWith("\n") ? older : older + "\n") + (current == null ? "" : current);
    }

    // ================================================================= Misc

    private static String stamp() {
        long up = SystemClock.uptimeMillis();
        long slept = SystemClock.elapsedRealtime() - up;
        return new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(new Date())
                + "  up=" + (up / 1000) + "s"
                + "  slept=" + (slept / 1000) + "s"
                + "  pid=" + Process.myPid();
    }

    private static String wallClock(long millis) {
        return new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(new Date(millis));
    }

    static String tail(String text, int maxChars) {
        if (text == null) {
            return "";
        }
        if (maxChars <= 0 || text.length() <= maxChars) {
            return text;
        }
        int from = text.length() - maxChars;
        int cut = text.indexOf('\n', from);
        String kept = cut < 0 ? text.substring(from) : text.substring(cut + 1);
        return "… (earlier entries in file)\n" + kept;
    }

    /** 广播 action 太长，记短名就够认。 */
    public static String shortAction(String action) {
        if (action == null) {
            return "null";
        }
        int dot = action.lastIndexOf('.');
        return dot >= 0 && dot < action.length() - 1 ? action.substring(dot + 1) : action;
    }
}
