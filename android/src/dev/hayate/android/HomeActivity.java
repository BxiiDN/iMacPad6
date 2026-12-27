package dev.hayate.android;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.File;
import java.util.List;

/**
 * The home screen: the Mac to go on with as a large card, the others under it two abreast. One Mac runs at a time (in the
 * ":vm" process).
 */
public final class HomeActivity extends Activity {
    private Ui.Page page;
    private LinearLayout list;
    private TextView newMac;
    private View settings;
    private File installing;
    /** Nothing would show: Android's own GPU driver is too old and no other is installed (found in the background). */
    private boolean needsDriver;
    /** What each Mac's disk says of macOS's first setup (MacSetup's states), by folder; read in the background. */
    private final java.util.Map<String, Integer> setups = new java.util.HashMap<>();
    /** The palette this screen was built with: a theme change (Settings, or Android's) rebuilds it. */
    private boolean builtDark;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (!Pad6.is()) {
            page = new Ui.Page(this, getString(R.string.app_name), null, Ui.NAV_HOME);
            builtDark = Ui.dark;
            page.hideRail();
            page.column.addView(Ui.text(this, getString(R.string.pad6_only, android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL), 15, Ui.TEXT));
            return;
        }
        page = new Ui.Page(this, getString(R.string.home_section_macs), null, Ui.NAV_HOME);
        builtDark = Ui.dark;

        newMac = Ui.pill(this, "", false, v -> newMac());
        page.actions.addView(newMac);
        // Where there is no rail (held upright), Settings is here.
        android.widget.FrameLayout gear = new android.widget.FrameLayout(this);
        gear.setBackground(Ui.rippleRound(Ui.CARD_ALT, Ui.RIPPLE_LIGHT, Ui.PILL));
        gear.setContentDescription(getString(R.string.settings_title));
        gear.addView(Ui.icon(this, R.drawable.ic_settings, 20, Ui.TEXT),
            new android.widget.FrameLayout.LayoutParams(Ui.dp(this, 20), Ui.dp(this, 20), Gravity.CENTER));
        gear.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(Ui.dp(this, 42), Ui.dp(this, 42));
        gp.leftMargin = Ui.dp(this, 10);
        page.actions.addView(gear, gp);
        settings = gear;

        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, Ui.dp(this, 10), 0, 0);
        page.column.addView(list);
        page.onArrange = this::refresh;
        if ((getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) debugOpen(getIntent());
    }

    @Override
    protected void onNewIntent(Intent in) {
        super.onNewIntent(in);
        if (list != null && (getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            debugOpen(in);
            if (in.getStringExtra("debug_open") != null && in.getStringExtra("debug_open").startsWith("theme=")) recreate();
        }
    }

    /** Debug builds only, for screenshots from adb (no taps there):
        am start -n app.imacpad6.pipa/dev.hayate.android.HomeActivity --es debug_open new|settings|app_settings|gpu|about|theme=0..2|diagnose|install=BUILD [--es name N --es env "K=V;K=V"] */
    private void debugOpen(Intent in) {
        String what = in != null ? in.getStringExtra("debug_open") : null;
        if (what == null) return;
        List<Machines.Mac> macs = Machines.all(this);
        if (what.equals("new")) startActivity(new Intent(this, NewMacActivity.class));
        else if (what.equals("gpu") && !macs.isEmpty())
            startActivity(new Intent(this, GpuDriversActivity.class).putExtra("dir", macs.get(0).dir.getAbsolutePath()));
        else if (what.equals("app_settings")) startActivity(new Intent(this, SettingsActivity.class));
        else if (what.equals("about")) startActivity(new Intent(this, AboutActivity.class));
        else if (what.equals("diagnose")) startActivity(new Intent(this, AboutActivity.class).putExtra("debug_diagnose", true));
        else if (what.startsWith("install="))
            startActivity(new Intent(this, NewMacActivity.class).putExtra("debug_install", what.substring(8))
                .putExtra("name", in.getStringExtra("name")).putExtra("env", in.getStringExtra("env")));
        else if (what.startsWith("theme=")) Ui.setThemeChoice(this, Integer.parseInt(what.substring(6)));
        else if (what.equals("settings") && !macs.isEmpty())
            startActivity(new Intent(this, MacSettingsActivity.class).putExtra("dir", macs.get(0).dir.getAbsolutePath()));
    }

    @Override
    protected void onResume() {
        super.onResume();
        Ui.applyTheme(this);
        if (Ui.dark != builtDark) {
            recreate();
            return;
        }
        Ui.styleWindow(this, Ui.PAGE);
        if (list == null) return; // another device, which only gets the notice
        needsDriver = needsDriver && GpuDrivers.listInstalled(this).isEmpty(); // back from the drivers, maybe with one
        refresh();
        lookAtSetups();
        if (!needsDriver) new Thread(() -> {
            if (!GpuDrivers.needsDriver(getApplicationContext())) return;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || needsDriver) return;
                needsDriver = true;
                refresh();
            });
        }, "imacpad6-gpu-detect").start();
    }

    /** Which Macs still wait for macOS's first setup. Only those that are off: a running one's disk is its own. */
    private void lookAtSetups() {
        File running = Machines.running(this), busy = Machines.installing(this);
        List<Machines.Mac> macs = Machines.all(this);
        macs.removeIf(m -> runs(m, running) || runs(m, busy) || m.suspended() || m.problem(this) != null);
        android.content.Context app = getApplicationContext();
        new Thread(() -> {
            java.util.Map<String, Integer> found = new java.util.HashMap<>();
            for (Machines.Mac m : macs) found.put(m.dir.getAbsolutePath(), MacSetup.state(app, m.dir));
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || found.equals(setups)) return;
                setups.clear();
                setups.putAll(found);
                refresh();
            });
        }, "imacpad6-setups").start();
    }

    private void newMac() {
        if (Machines.installing(this) == null && Machines.running(this) == null) Machines.endIdleVm(this);
        startActivity(new Intent(this, NewMacActivity.class));
    }

    private void refresh() {
        list.removeAllViews();
        settings.setVisibility(page.rail ? View.GONE : View.VISIBLE);
        installing = Machines.installing(this);
        List<Machines.Mac> macs = Machines.all(this);
        if (installing != null) macs.removeIf(m -> m.dir.getAbsolutePath().equals(installing.getAbsolutePath()));
        File running = Machines.running(this);

        boolean open = installing != null || running == null;
        newMac.setText(getString(installing != null ? R.string.home_installing_open : R.string.home_new_mac));
        Ui.setLeadingIcon(this, newMac, installing != null ? R.drawable.ic_download : R.drawable.ic_add, 16, Ui.TEXT, 8);
        newMac.setEnabled(open);
        newMac.setAlpha(open ? 1f : 0.4f);
        newMac.setVisibility(macs.isEmpty() && installing == null ? View.GONE : View.VISIBLE); // then the card has the button

        if (installing == null && Machines.installStoppedFile(this).exists()) {
            list.addView(installStoppedNote());
            Ui.spacer(list, 16);
        }
        if (installing == null && running == null && !Machines.vmAlive(this) && Machines.runningFile(this).exists()) {
            list.addView(sessionStoppedNote());
            Ui.spacer(list, 16);
        }
        if (needsDriver) {
            LinearLayout w = GpuDrivers.warningCard(this, GpuDrivers.tooOldMessage(this));
            Ui.spacer(w, 14);
            w.addView(Ui.pill(this, R.drawable.ic_gpu, getString(R.string.vk_old_choose), true,
                v -> startActivity(new Intent(this, GpuDriversActivity.class))), wrap());
            list.addView(w);
            Ui.spacer(list, 16);
        }
        if (macs.isEmpty()) {
            if (installing == null) list.addView(empty());
            return;
        }

        Machines.Mac first = macs.get(0);
        for (Machines.Mac m : macs) if (m.suspended()) {
            first = m;
            break;
        }
        for (Machines.Mac m : macs) if (runs(m, running)) first = m;
        list.addView(hero(first, runs(first, running), running));
        macs.remove(first);

        int across = page.contentWidth() >= Ui.dp(this, 700) ? 2 : 1;
        for (int i = 0; i < macs.size(); i += across) {
            LinearLayout pair = new LinearLayout(this);
            for (int k = 0; k < across; k++) {
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1);
                if (k > 0) p.leftMargin = Ui.dp(this, 16);
                Machines.Mac m = i + k < macs.size() ? macs.get(i + k) : null;
                pair.addView(m != null ? small(m, runs(m, running), running) : new android.widget.Space(this), p);
            }
            Ui.spacer(list, 16);
            list.addView(pair);
        }
    }

    private static boolean runs(Machines.Mac m, File running) {
        return running != null && running.getAbsolutePath().equals(m.dir.getAbsolutePath());
    }

    private static LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    /** A card with a picture in a tablet's frame at the left, or over the words where there is no room beside them. */
    private LinearLayout pictured(int major, LinearLayout words) {
        LinearLayout c = new LinearLayout(this);
        c.setBackground(Ui.round(Ui.SURFACE, 28));
        int pad = Ui.dp(this, 24);
        c.setPadding(pad, pad, pad, pad);
        boolean beside = page.contentWidth() >= Ui.dp(this, 700);
        c.setOrientation(beside ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        c.setGravity(Gravity.CENTER_VERTICAL);
        int w = beside ? 0 : ViewGroup.LayoutParams.MATCH_PARENT;
        c.addView(Ui.framed(this, new SeriesArt(this, major, true)), new LinearLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT, beside ? 1 : 0));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT, beside ? 1 : 0);
        if (beside) p.leftMargin = Ui.dp(this, 28);
        else p.topMargin = Ui.dp(this, 22);
        c.addView(words, p);
        return c;
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    /** Before the first Mac. */
    private View empty() {
        LinearLayout w = column();
        TextView t = Ui.text(this, getString(R.string.home_first_title), 26, Ui.TEXT);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setLetterSpacing(-0.015f);
        w.addView(t);
        TextView b = Ui.text(this, getString(R.string.home_first_body), 14.5f, Ui.DIM);
        b.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 22));
        w.addView(b);
        w.addView(Ui.button(this, R.drawable.ic_add, getString(R.string.home_new_mac), needsDriver ? Ui.CARD_ALT : Ui.PRIMARY_BG, v -> newMac()), wrap());
        return pictured(27, w);
    }

    /** The last install's process ended mid-way (a crash): what happened, and its log to share. */
    private View installStoppedNote() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(Ui.dp(this, 18), Ui.dp(this, 16), Ui.dp(this, 18), Ui.dp(this, 16));
        c.setBackground(Ui.outline(Ui.SURFACE, (Ui.BAD & 0x00ffffff) | 0x66000000, 1.5f, Ui.R_CARD));
        TextView t = Ui.text(this, getString(R.string.home_install_stopped), 16, Ui.BAD);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        c.addView(t);
        String why = "";
        try {
            why = new String(java.nio.file.Files.readAllBytes(Machines.installStoppedFile(this).toPath()), java.nio.charset.StandardCharsets.UTF_8).trim();
        } catch (Exception ignored) {
        }
        TextView b = Ui.text(this, (why.isEmpty() ? "" : why + "\n") + getString(R.string.home_install_stopped_body), 13.5f, Ui.DIM);
        b.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 12));
        c.addView(b);
        c.addView(Ui.button(this, R.drawable.ic_share, getString(R.string.logs_share_install), Ui.CARD_ALT,
            v -> LogShare.share(this, "install.log")),
            new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        Ui.spacer(c, 8);
        c.addView(Ui.button(this, R.drawable.ic_check, getString(R.string.home_install_stopped_dismiss), Ui.CARD_ALT, v -> {
            Machines.installStoppedFile(this).delete();
            refresh();
        }), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return c;
    }

    /** The last session's process ended without the Mac being shut down or stopped: Android's reason, and the logs to share. */
    private View sessionStoppedNote() {
        LinearLayout c = column();
        c.setPadding(Ui.dp(this, 20), Ui.dp(this, 18), Ui.dp(this, 20), Ui.dp(this, 18));
        c.setBackground(Ui.outline(Ui.SURFACE, (Ui.WARN & 0x00ffffff) | 0x66000000, 1.5f, Ui.R_CARD));
        TextView t = Ui.text(this, getString(R.string.home_session_stopped), 17, Ui.WARN);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        c.addView(t);
        String why = ExitInfo.lastSince(this, Machines.runningFile(this).lastModified());
        TextView b = Ui.text(this, (why != null ? why + "\n" : "") + getString(R.string.home_session_stopped_body), 14, Ui.TEXT);
        b.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 14));
        c.addView(b);
        LinearLayout row = new LinearLayout(this);
        row.addView(Ui.pill(this, R.drawable.ic_share, getString(R.string.logs_share), true,
            v -> LogShare.share(this, "hayate-err.log", "hayate-serial.log", MacSetup.LOG)), wrap());
        LinearLayout.LayoutParams p = wrap();
        p.leftMargin = Ui.dp(this, 10);
        row.addView(Ui.pill(this, getString(R.string.home_install_stopped_dismiss), false, v -> {
            Machines.runningFile(this).delete();
            refresh();
        }), p);
        c.addView(row);
        return c;
    }

    /** Running or suspended, as a chip; null for neither. */
    private TextView state(Machines.Mac m, boolean isRunning) {
        if (isRunning) return Ui.statusTag(this, getString(R.string.home_running_badge), Ui.GOOD);
        return m.suspended() ? Ui.statusTag(this, getString(R.string.home_suspended_badge), Ui.ACCENT) : null;
    }

    private View hero(Machines.Mac m, boolean isRunning, File running) {
        LinearLayout w = column();
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = Ui.text(this, m.name, 28, Ui.TEXT);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setLetterSpacing(-0.015f);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        head.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView state = state(m, isRunning);
        if (state != null) head.addView(state);
        w.addView(head);
        String os = m.osName();
        w.addView(Ui.text(this, os != null ? os : "macOS", 15, Ui.DIM));
        Ui.spacer(w, 18);

        int[] px = Machines.screenSize(m.screen);
        GpuDrivers.InstalledDriver driver = GpuDrivers.findInstalled(this, m.gpuDriverId);
        LinearLayout[] facts = {
            Ui.fact(this, getString(R.string.fact_memory), Ui.gb(m.ramMb)),
            Ui.fact(this, getString(R.string.fact_cpu), getString(R.string.settings_cpus_value, m.cpus)),
            Ui.fact(this, getString(R.string.fact_screen), px[0] + " × " + px[1]),
            Ui.fact(this, getString(R.string.settings_section_gpu), driver != null ? driver.name : getString(R.string.settings_gpu_system_default)),
        };
        for (int i = 0; i < facts.length; i += 2) {
            LinearLayout pair = new LinearLayout(this);
            for (int k = 0; k < 2; k++) {
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1);
                if (k > 0) p.leftMargin = Ui.dp(this, 8);
                pair.addView(facts[i + k], p);
            }
            if (i > 0) Ui.spacer(w, 8);
            w.addView(pair);
        }
        disk(w, m, 18);
        notes(w, m, isRunning, running);
        w.addView(buttons(m, isRunning, running, true));
        return pictured(Catalog.majorOf(os), w);
    }

    private View small(Machines.Mac m, boolean isRunning, File running) {
        LinearLayout c = column();
        int pad = Ui.dp(this, 20);
        c.setPadding(pad, pad, pad, pad);
        c.setBackground(Ui.round(Ui.SURFACE, Ui.R_CARD));
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        SeriesArt icon = new SeriesArt(this, Catalog.majorOf(m.osName()), false);
        icon.setBackground(Ui.round(Ui.CARD_ALT, 14));
        icon.setClipToOutline(true);
        head.addView(icon, new LinearLayout.LayoutParams(Ui.dp(this, 52), Ui.dp(this, 52)));
        LinearLayout names = column();
        names.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 8), 0);
        TextView name = Ui.text(this, m.name, 18, Ui.TEXT);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        names.addView(name);
        names.addView(Ui.text(this, m.osName() != null ? m.osName() : "macOS", 13, Ui.DIM));
        head.addView(names, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView state = state(m, isRunning);
        if (state != null) head.addView(state);
        c.addView(head);
        Ui.spacer(c, 14);
        c.addView(Ui.tnum(Ui.text(this, m.summary(this), 13, Ui.DIM)));
        disk(c, m, 12);
        notes(c, m, isRunning, running);
        c.addView(new android.widget.Space(this), new LinearLayout.LayoutParams(1, 0, 1)); // the buttons of two cards side by side line up
        c.addView(buttons(m, isRunning, running, false));
        return c;
    }

    private void disk(LinearLayout c, Machines.Mac m, int gap) {
        long used = m.bytesUsed(), size = m.diskBytes();
        if (size <= 0) return;
        Ui.spacer(c, gap);
        ProgressBar bar = Ui.bar(this);
        bar.setProgress((int) Math.min(1000, used * 1000 / size));
        c.addView(bar);
        TextView t = Ui.tnum(Ui.text(this, getString(R.string.home_disk_usage, Ui.bytes(used), Ui.bytes(size)), 12.5f, Ui.DIM));
        t.setPadding(0, Ui.dp(this, 6), 0, 0);
        c.addView(t);
    }

    /** Why it cannot start, or what to know before it does. */
    private void notes(LinearLayout c, Machines.Mac m, boolean isRunning, File running) {
        String problem = m.problem(this), say = null;
        int color = Ui.DIM;
        if (problem != null) {
            say = getString(R.string.home_cannot_start, problem);
            color = Ui.BAD;
        } else if (running != null && !isRunning) {
            say = getString(R.string.home_another_running);
        } else if (!isRunning && m.suspended()) {
            Machines.Suspended s = Machines.Suspended.read(m);
            if (s == null || s.appUpdated != Machines.appUpdated(this)) {
                say = getString(R.string.home_suspended_updated);
                color = Ui.WARN;
            }
        }
        if (say != null) {
            Ui.spacer(c, 10);
            c.addView(Ui.text(this, say, 13, color));
        }
        Integer setup = setups.get(m.dir.getAbsolutePath());
        if (setup == null || isRunning || problem != null || m.suspended()) return;
        if (setup == MacSetup.NEEDED || setup == MacSetup.LOCKED || setup == MacSetup.WAITING) {
            Ui.spacer(c, 12);
            c.addView(Ui.text(this, getString(setup == MacSetup.NEEDED ? R.string.home_setup_needed
                : setup == MacSetup.LOCKED ? R.string.home_setup_locked : R.string.home_setup_waiting), 13, setup == MacSetup.WAITING ? Ui.GOOD : Ui.TEXT));
        }
        if (setup == MacSetup.NEEDED || setup == MacSetup.LOCKED) {
            Ui.spacer(c, 10);
            c.addView(Ui.pill(this, R.drawable.ic_check, getString(R.string.home_setup_go), false,
                v -> startActivity(new Intent(this, SetupActivity.class).putExtra("dir", m.dir.getAbsolutePath()))), wrap());
        }
    }

    private View buttons(Machines.Mac m, boolean isRunning, File running, boolean large) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, large ? 22 : 16), 0, 0);
        String label = getString(isRunning ? R.string.home_open : m.suspended() ? R.string.home_resume : R.string.home_start);
        View.OnClickListener start = v -> startActivity(new Intent(this, MainActivity.class).putExtra("dir", m.dir.getAbsolutePath()));
        View.OnClickListener change = v -> startActivity(new Intent(this, MacSettingsActivity.class)
            .putExtra("dir", m.dir.getAbsolutePath()).putExtra("running", isRunning));
        String settingsLabel = getString(R.string.home_settings);
        TextView go = large ? Ui.button(this, R.drawable.ic_play, label, Ui.PRIMARY_BG, start) : Ui.pill(this, R.drawable.ic_play, label, true, start);
        TextView set = large ? Ui.button(this, R.drawable.ic_settings, settingsLabel, Ui.CARD_ALT, change)
            : Ui.pill(this, R.drawable.ic_settings, settingsLabel, false, change);
        if (large) set.setTextColor(Ui.TEXT);
        boolean can = m.problem(this) == null && installing == null && (running == null || isRunning);
        go.setEnabled(can);
        go.setAlpha(can ? 1f : 0.4f);
        row.addView(go, large ? new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1) : wrap());
        LinearLayout.LayoutParams sp = wrap();
        sp.leftMargin = Ui.dp(this, 10);
        row.addView(set, sp);
        return row;
    }
}
