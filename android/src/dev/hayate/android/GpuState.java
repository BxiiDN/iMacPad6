package dev.hayate.android;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the GPU really does for the Mac that runs (or ran last), from what the engine wrote to its log: the driver it
 * draws with, and whether it had to leave something out. Read when asked, off the main thread.
 */
final class GpuState {
    static final String LOG = "hayate-err.log", LOG_BEFORE = "hayate-err-before.log";
    /** More of a log than any session needs: past this, the rest is not read. */
    private static final long MAX_CHARS = 32L << 20;
    /** crates/hayate-pvg/src/lib.rs, hv_pvg_metal_create. */
    private static final Pattern DRAWS = Pattern.compile("pvg-vk: drawing on (.+) \\(driver: .*, api (\\d+\\.\\d+)\\)");

    /** The Vulkan device that draws ("Turnip Adreno (TM) 650"), or null: none yet, or none at all. */
    String device, vulkan;
    /** No Vulkan device could be used: the Mac's screen stays black. */
    boolean off;
    /** The chosen driver did not load; the tablet's own was tried. */
    boolean fellBack;
    /** Draws left out because the driver was still making their pipeline, or failed to: a layer may miss its picture. */
    boolean leftOut;

    static GpuState read(Context c) {
        return read(new File(c.getFilesDir(), LOG));
    }

    static GpuState read(File log) {
        GpuState s = new GpuState();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(log), StandardCharsets.UTF_8))) {
            long read = 0;
            for (String l; read < MAX_CHARS && (l = r.readLine()) != null; read += l.length() + 1) s.line(l);
        } catch (IOException ignored) { // no log: nothing known
        }
        return s;
    }

    private void line(String l) {
        if (l.contains("pvg-vk: ")) {
            Matcher m = DRAWS.matcher(l);
            if (m.find()) {
                device = m.group(1);
                vulkan = m.group(2);
                off = false;
            } else if (l.contains("pvg-vk: no Vulkan device")) off = true;
            else if (l.contains("pvg-vk: custom Vulkan driver failed")) fellBack = true;
        } else if (l.contains("[metal2vulkan-degrade-draw-dropped-") || l.contains("[metal2vulkan-degrade-dispatch-dropped-")) {
            leftOut = true;
        }
    }

    /** The session menu's words for it, or null while nothing is known. */
    String words(Context c) {
        if (off) return c.getString(R.string.gpu_state_off);
        if (device == null) return null;
        String w = c.getString(R.string.gpu_state_on, device, vulkan);
        if (fellBack) w += "\n" + c.getString(R.string.gpu_state_fell_back);
        if (leftOut) w += "\n" + c.getString(R.string.gpu_state_left_out);
        return w;
    }

    boolean good() {
        return device != null && !off && !fellBack && !leftOut;
    }

    /** Before a start, which begins the log anew: the last session's is kept beside it, for LogShare. */
    static void keepLast(Context c) {
        File log = new File(c.getFilesDir(), LOG);
        if (log.length() == 0) return;
        try {
            Files.move(log.toPath(), new File(c.getFilesDir(), LOG_BEFORE).toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ignored) { // only a log
        }
    }
}
