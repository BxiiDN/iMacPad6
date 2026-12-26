package dev.hayate.android;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * iPadOS, as an experiment: Apple's iPadOS images hold no virtual machine's boot chain or kernel (macOS's do), so it cannot
 * be a machine of its own here. What there is instead is the iPad in Xcode's Simulator, inside a Mac. This page looks at
 * whether the tablet and a Mac have room for that, makes a Mac that does, and has the steps with their commands.
 */
public final class IpadActivity extends Activity {
    /** Xcode 27 wants macOS 26.6 (developer.apple.com/support/xcode). */
    private static final int OS_MAJOR = 26, OS_MINOR = 6;
    /** The Mac's disk for macOS, Xcode and the iOS platform; and the tablet's free storage for them, with and without macOS in place (estimates). */
    static final int DISK_GB = 96;
    private static final long ROOM_NEW = 60L << 30, ROOM_MORE = 35L << 30;

    static final String SETUP = "sudo xcode-select -s /Applications/Xcode.app && sudo xcodebuild -license accept && sudo xcodebuild -runFirstLaunch";
    static final String PLATFORM = "xcodebuild -downloadPlatform iOS";
    /** The iPad mini where there is one (the fewest pixels): last in a plain sort, after iPad, iPad Air and iPad Pro. */
    static final String BOOT = "xcrun simctl boot $(xcrun simctl list devices available | grep iPad | LC_ALL=C sort | tail -1 | grep -oE '[0-9A-F-]{36}'); open -a Simulator";

    private LinearLayout checks;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Ui.Page page = new Ui.Page(this, getString(R.string.ipad_title), getString(R.string.ipad_subtitle), Ui.NAV_IPAD).twoColumns();
        LinearLayout col = page.column;

        col.addView(Ui.heading(this, getString(R.string.ipad_section_what)));
        LinearLayout what = Ui.card(this);
        TextView w = Ui.text(this, getString(R.string.ipad_what), 14, Ui.TEXT);
        w.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 6));
        what.addView(w);
        TextView untested = Ui.text(this, getString(R.string.ipad_untested), 13.5f, Ui.WARN);
        untested.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 14));
        what.addView(untested);
        col.addView(what);

        col.addView(Ui.heading(this, getString(R.string.ipad_section_check)));
        checks = new LinearLayout(this);
        checks.setOrientation(LinearLayout.VERTICAL);
        col.addView(checks);

        col = page.side;
        col.addView(Ui.heading(this, getString(R.string.ipad_section_steps)));
        LinearLayout steps = Ui.card(this);
        step(steps, 1, R.string.ipad_step_mac, R.string.ipad_step_mac_note, null);
        step(steps, 2, R.string.ipad_step_xcode, R.string.ipad_step_xcode_note, null);
        step(steps, 3, R.string.ipad_step_setup, R.string.ipad_step_setup_note, SETUP);
        step(steps, 4, R.string.ipad_step_platform, R.string.ipad_step_platform_note, PLATFORM);
        step(steps, 5, R.string.ipad_step_boot, R.string.ipad_step_boot_note, BOOT);
        col.addView(steps);
        TextView how = Ui.text(this, getString(R.string.ipad_typing_note, getString(R.string.menu_type_copied)), 13, Ui.DIM);
        how.setPadding(Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6), 0);
        col.addView(how);
    }

    @Override
    protected void onResume() {
        super.onResume();
        check();
    }

    private void step(LinearLayout card, int n, int title, int note, String command) {
        LinearLayout s = new LinearLayout(this);
        s.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 14));
        TextView num = Ui.tnum(Ui.text(this, String.valueOf(n), 13, Ui.TEXT));
        num.setTypeface(Ui.medium());
        num.setGravity(Gravity.CENTER);
        num.setBackground(Ui.round(Ui.SELECTED, Ui.PILL));
        s.addView(num, new LinearLayout.LayoutParams(Ui.dp(this, 26), Ui.dp(this, 26)));
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setPadding(Ui.dp(this, 14), Ui.dp(this, 2), 0, 0);
        TextView t = Ui.text(this, getString(title), 15, Ui.TEXT);
        t.setTypeface(Ui.medium());
        words.addView(t);
        words.addView(Ui.text(this, getString(note), 13, Ui.DIM));
        if (command != null) {
            TextView c = Ui.text(this, command, 12, Ui.TEXT);
            c.setTypeface(Typeface.MONOSPACE);
            c.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
            c.setBackground(Ui.round(Ui.CARD_ALT, Ui.R_SMALL));
            Ui.spacer(words, 10);
            words.addView(c, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            Ui.spacer(words, 10);
            TextView copy = Ui.pill(this, getString(R.string.ipad_copy), false, v -> {
                getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("iMacPad6", command));
                Toast.makeText(this, R.string.ipad_copied, Toast.LENGTH_SHORT).show();
            });
            copy.setContentDescription(getString(R.string.ipad_copy) + ": " + getString(title));
            words.addView(copy, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        s.addView(words, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Ui.addRow(card, s);
    }

    /** Whether Xcode 27 runs on this macOS, by its name ("macOS Tahoe 26.6.2"). */
    static boolean newEnough(String os) {
        if (os == null) return false;
        Matcher m = Pattern.compile("(\\d+)(?:\\.(\\d+))?(?:\\.\\d+)*\\s*$").matcher(os.trim());
        if (!m.find()) return false;
        int major = Integer.parseInt(m.group(1)), minor = m.group(2) != null ? Integer.parseInt(m.group(2)) : 0;
        return major > OS_MAJOR || major == OS_MAJOR && minor >= OS_MINOR;
    }

    private void check() {
        checks.removeAllViews();
        File installing = Machines.installing(this), running = Machines.running(this);
        Machines.Mac fit = null, almost = null;
        for (Machines.Mac m : Machines.all(this)) {
            if (installing != null && m.dir.getAbsolutePath().equals(installing.getAbsolutePath())) continue;
            if (m.problem(this) != null) continue;
            boolean fits = newEnough(m.osName()) && m.diskBytes() >= (long) DISK_GB << 30;
            // The one that runs already, when several would do.
            if (fits && (fit == null || same(running, m))) fit = m;
            if (!fits && almost == null) almost = m;
        }

        LinearLayout card = Ui.card(this);
        int gb = Machines.nominalRamGb(this);
        line(card, gb >= 8, getString(R.string.ipad_check_memory, gb), getString(gb >= 8 ? R.string.ipad_check_memory_ok : R.string.ipad_check_memory_low));
        long free = getFilesDir().getUsableSpace(), need = fit != null ? ROOM_MORE : ROOM_NEW;
        line(card, free >= need, getString(R.string.ipad_check_storage, Ui.bytes(free)), getString(R.string.ipad_check_storage_note, Ui.bytes(need)));
        if (fit != null) line(card, true, getString(R.string.ipad_check_mac, fit.name), fit.osName() + " · " + Ui.bytes(fit.diskBytes()));
        else line(card, false, getString(R.string.ipad_check_no_mac), almost == null ? getString(R.string.ipad_check_mac_need, DISK_GB)
            : getString(R.string.ipad_check_mac_unfit, almost.name, DISK_GB));
        checks.addView(card);
        Ui.spacer(checks, 14);

        Machines.Mac mac = fit;
        boolean can = installing == null && (running == null || mac != null && same(running, mac));
        TextView go = mac != null
            ? Ui.button(this, R.drawable.ic_play, getString(R.string.ipad_open_mac, mac.name), Ui.PRIMARY_BG,
                v -> startActivity(new Intent(this, MainActivity.class).putExtra("dir", mac.dir.getAbsolutePath())))
            : Ui.button(this, R.drawable.ic_add, getString(R.string.ipad_make_mac), Ui.PRIMARY_BG, v -> {
                Machines.endIdleVm(this);
                startActivity(new Intent(this, NewMacActivity.class).putExtra(NewMacActivity.FOR_IPAD, true));
            });
        go.setEnabled(can);
        go.setAlpha(can ? 1f : 0.4f);
        checks.addView(go, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        if (!can) {
            TextView why = Ui.text(this, getString(installing != null ? R.string.ipad_wait_install : R.string.home_another_running), 13, Ui.DIM);
            why.setPadding(Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6), 0);
            checks.addView(why);
        }
    }

    private static boolean same(File running, Machines.Mac m) {
        return running != null && running.getAbsolutePath().equals(m.dir.getAbsolutePath());
    }

    private void line(LinearLayout card, boolean ok, String title, String note) {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 12));
        l.addView(Ui.icon(this, ok ? R.drawable.ic_check : R.drawable.ic_warning, 20, ok ? Ui.GOOD : Ui.WARN));
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setPadding(Ui.dp(this, 14), 0, 0, 0);
        TextView t = Ui.tnum(Ui.text(this, title, 15, Ui.TEXT));
        t.setTypeface(Ui.medium());
        words.addView(t);
        words.addView(Ui.tnum(Ui.text(this, note, 13, Ui.DIM)));
        l.addView(words, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Ui.addRow(card, l);
    }
}
