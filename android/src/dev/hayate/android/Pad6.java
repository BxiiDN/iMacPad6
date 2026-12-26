package dev.hayate.android;

import android.app.Activity;
import android.os.Build;
import android.view.Display;
import android.view.WindowManager;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * The one device iMacPad6 is for: the Xiaomi Pad 6 ("pipa"). Snapdragon 870 (one Cortex-A77 at 3.2 GHz and three at
 * 2.4 GHz, cpu4-7; four Cortex-A55 at 1.8 GHz, cpu0-3), Adreno 650, 6 or 8 GB of memory, 2880 x 1800 at up to 144 Hz.
 * The defaults and limits here are for that hardware, and nothing is tested anywhere else: other devices get a notice.
 */
final class Pad6 {
    /** The Cortex-A77 cores: the most CPU cores a Mac gets, and where they run. */
    static final int BIG_CORES = 4;
    /** The panel, landscape, in millimetres (11 inches, 16:10): what macOS computes HiDPI from. */
    static final int WIDTH_MM = 237, HEIGHT_MM = 148;
    /** The engine's HV_AFFINITY for "every core but the slowest kind" (hamachi-engine, android/host/adpf.c). */
    private static final int AFFINITY_BIG = 5;
    /** What the Mac draws at (devices/pvg_lite.c offers macOS a 60 Hz display). */
    private static final float MAC_HZ = 60f;

    private static Boolean is;

    private Pad6() {}

    /** Whether this is a Xiaomi Pad 6, with Xiaomi's Android or another one. */
    static synchronized boolean is() {
        if (is == null) is = named(Build.DEVICE) || named(Build.PRODUCT) || named(Build.BOARD) || model(Build.MODEL)
            // A generic system image names itself in Build; the vendor partition still says what it runs on.
            || named(prop("ro.product.vendor.device")) || named(prop("ro.product.odm.device")) || model(prop("ro.product.vendor.model"));
        return is;
    }

    /** Where the Mac's CPUs run, for the engine's environment and as its live knob. */
    static int affinity(boolean bigCores) {
        return bigCores ? AFFINITY_BIG : 0;
    }

    /** "pipa", "pipa_global", "lineage_pipa". */
    private static boolean named(String s) {
        if (s == null) return false;
        for (String w : s.toLowerCase(Locale.US).split("[^a-z0-9]+")) if (w.equals("pipa")) return true;
        return false;
    }

    /** 23043RP34C (China), G (global), I (India). */
    private static boolean model(String s) {
        return s != null && s.toUpperCase(Locale.US).startsWith("23043RP34");
    }

    private static String prop(String name) {
        try {
            Process p = new ProcessBuilder("/system/bin/getprop", name).start();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String l = r.readLine();
                return l == null ? "" : l.trim();
            } finally {
                p.destroy();
            }
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * The panel at 60 Hz while the Mac's screen is in front. macOS draws 60 pictures a second, which a 144 Hz panel can
     * only show unevenly (2 or 3 refreshes each), and composing the other refreshes takes GPU time and heat from the Mac.
     */
    static void panelAtMacRate(Activity a) {
        Display d = a.getDisplay();
        if (d == null) return;
        Display.Mode now = d.getMode(), best = null;
        for (Display.Mode m : d.getSupportedModes())
            if (m.getPhysicalWidth() == now.getPhysicalWidth() && m.getPhysicalHeight() == now.getPhysicalHeight()
                && Math.abs(m.getRefreshRate() - MAC_HZ) < 1f) best = m;
        if (best == null) return;
        WindowManager.LayoutParams p = a.getWindow().getAttributes();
        p.preferredDisplayModeId = best.getModeId();
        a.getWindow().setAttributes(p);
    }
}
