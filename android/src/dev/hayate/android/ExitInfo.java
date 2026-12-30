package dev.hayate.android;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Why the Macs' process (":vm") last ended, as Android recorded it: a crash leaves a line in the log, but
 *  Android stopping it for memory (lmkd) leaves nothing there, so the logs alone can say nothing at all. */
final class ExitInfo {
    /** What the app itself ended its Macs' process for: Android records the same signal 9 for that as for its own kills. */
    private static final String ENDS = "vm-ends";

    private ExitInfo() {}

    /** Right before the app ends the Macs' process itself. */
    static synchronized void mark(Context c, String why) {
        File f = new File(c.getFilesDir(), ENDS);
        try (FileOutputStream o = new FileOutputStream(f, f.length() < 8192)) {
            o.write((System.currentTimeMillis() + " " + why.replace('\n', ' ') + "\n").getBytes(StandardCharsets.UTF_8));
            o.getFD().sync();
        } catch (IOException ignored) {
        }
    }

    /** When this version was installed: the one before may not have noted its own ends. */
    private static long updated(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).lastUpdateTime;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return 0;
        }
    }

    /** Why the app ended the process that ended at that time, or null: it was not the app. */
    private static String marked(Context c, long at) {
        String why = null;
        try {
            for (String l : new String(Files.readAllBytes(new File(c.getFilesDir(), ENDS).toPath()), StandardCharsets.UTF_8).split("\n")) {
                int k = l.indexOf(' ');
                if (why == null && k > 0 && Math.abs(Long.parseLong(l.substring(0, k)) - at) < 4000) why = l.substring(k + 1);
            }
        } catch (IOException | NumberFormatException ignored) {
        }
        return why;
    }

    /** The ":vm" process's last few ends, newest first, one line each ("" when Android has none). */
    static String recent(Context c, int max) {
        StringBuilder s = new StringBuilder();
        for (ApplicationExitInfo e : vmExits(c, max)) {
            s.append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date(e.getTimestamp())))
                .append("  ").append(reasonName(e.getReason()));
            if (e.getReason() == ApplicationExitInfo.REASON_SIGNALED || e.getReason() == ApplicationExitInfo.REASON_CRASH_NATIVE)
                s.append(" (signal ").append(e.getStatus()).append(')');
            else if (e.getReason() == ApplicationExitInfo.REASON_EXIT_SELF) s.append(" (status ").append(e.getStatus()).append(')');
            s.append(", ").append(e.getPss() >> 10).append(" MB PSS, ").append(e.getRss() >> 10).append(" MB RSS");
            s.append(", importance ").append(e.getImportance());
            String own = marked(c, e.getTimestamp());
            s.append(own != null ? ", by the app itself: " + own : e.getReason() == ApplicationExitInfo.REASON_SIGNALED && e.getTimestamp() >= updated(c) ? ", not by the app itself" : "");
            if (e.getDescription() != null && !e.getDescription().isEmpty()) s.append(", ").append(e.getDescription());
            s.append('\n');
        }
        if (s.length() > 0 && !ActivityManager.isLowMemoryKillReportSupported())
            s.append("(This Android does not say when it kills for memory: that is signal 9 here too. It may be the kernel's own killer, Simple LMK, which does not look at how much is free.)\n");
        return s.toString();
    }

    /** Whether something else than the app killed the ":vm" process after `since` (ms), the last time it ended. */
    static boolean killedSince(Context c, long since) {
        List<ApplicationExitInfo> l = vmExits(c, 1);
        if (l.isEmpty() || l.get(0).getTimestamp() < since) return false;
        ApplicationExitInfo e = l.get(0);
        String d = e.getDescription();
        return e.getReason() == ApplicationExitInfo.REASON_LOW_MEMORY
            || d != null && d.contains("MemoryLimiter") // Android 17's limit for one app
            || e.getReason() == ApplicationExitInfo.REASON_SIGNALED && e.getStatus() == 9 && marked(c, e.getTimestamp()) == null;
    }

    /** The last end of the ":vm" process after `since` (ms), in the user's words, or null. */
    static String lastSince(Context c, long since) {
        List<ApplicationExitInfo> l = vmExits(c, 1);
        if (l.isEmpty() || l.get(0).getTimestamp() < since) return null;
        ApplicationExitInfo e = l.get(0);
        int r = e.getReason();
        if (r == ApplicationExitInfo.REASON_LOW_MEMORY)
            return c.getString(R.string.exit_low_memory, e.getPss() >> 10);
        if (r == ApplicationExitInfo.REASON_SIGNALED && e.getStatus() == 9) return c.getString(R.string.exit_killed);
        if (r == ApplicationExitInfo.REASON_CRASH_NATIVE || r == ApplicationExitInfo.REASON_SIGNALED)
            return c.getString(R.string.exit_crashed, e.getStatus());
        if (r == ApplicationExitInfo.REASON_CRASH || r == ApplicationExitInfo.REASON_ANR)
            return c.getString(R.string.exit_crashed_app);
        return reasonName(r);
    }

    private static List<ApplicationExitInfo> vmExits(Context c, int max) {
        try {
            ActivityManager am = c.getSystemService(ActivityManager.class);
            List<ApplicationExitInfo> all = am.getHistoricalProcessExitReasons(c.getPackageName(), 0, 16);
            all.removeIf(e -> e.getProcessName() == null || !e.getProcessName().endsWith(":vm"));
            return all.size() > max ? all.subList(0, max) : all;
        } catch (Exception e) {
            return java.util.Collections.emptyList();
        }
    }

    private static String reasonName(int r) {
        switch (r) {
            case ApplicationExitInfo.REASON_EXIT_SELF: return "exited";
            case ApplicationExitInfo.REASON_SIGNALED: return "killed by a signal";
            case ApplicationExitInfo.REASON_LOW_MEMORY: return "stopped by Android for memory (low memory killer)";
            case ApplicationExitInfo.REASON_CRASH: return "crashed (Java)";
            case ApplicationExitInfo.REASON_CRASH_NATIVE: return "crashed (native)";
            case ApplicationExitInfo.REASON_ANR: return "not responding (ANR)";
            case ApplicationExitInfo.REASON_INITIALIZATION_FAILURE: return "failed to start";
            case ApplicationExitInfo.REASON_PERMISSION_CHANGE: return "stopped for a permission change";
            case ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE: return "stopped for excessive resource use";
            case ApplicationExitInfo.REASON_USER_REQUESTED: return "stopped by the user";
            case ApplicationExitInfo.REASON_USER_STOPPED: return "stopped by the user (app stopped)";
            case ApplicationExitInfo.REASON_DEPENDENCY_DIED: return "stopped as something it depends on ended";
            case ApplicationExitInfo.REASON_OTHER: return "stopped by Android (other)";
            case ApplicationExitInfo.REASON_FREEZER: return "stopped while frozen";
            default: return "ended (reason " + r + ")";
        }
    }
}
