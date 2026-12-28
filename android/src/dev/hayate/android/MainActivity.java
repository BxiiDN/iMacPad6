package dev.hayate.android;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Insets;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.SurfaceHolder;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;

/**
 * A running Mac: its display kept at its screen's shape in the middle of the window (and
 * dynamically resized to follow rotation, folding/unfolding, or multi-window resizing when
 * adaptive display is enabled), touch and keys going to it ({@link MacView}), a boot panel until
 * macOS draws, and a floating obsidian control dock in the bottom-right corner.
 *
 * <p>This activity runs in its own process (":vm"), one Mac per process, kept in the foreground by
 * {@link MacService}; Back goes home and leaves the Mac running.
 */
public final class MainActivity extends Activity implements SurfaceHolder.Callback {
    private static final int REQ_AUDIO = 3001;
    /** macOS's menu bar, and its Dock at the usual size with its margin, in points. */
    private static final int MENU_BAR = 32, DOCK = 88;

    private int macW = 1920, macH = 1080;
    /** The soft keyboard's height now, and the height the display was fitted above (0: the whole window). */
    private int imeBottom;
    /** The cutout's edges, the performance overlay's corner (AppSettings.HUD_*), whether the Mac has wanted the microphone. */
    private Insets cutout = Insets.NONE;
    private int hudPlace;
    private boolean micSeen;
    private final java.util.List<View> floating = new java.util.ArrayList<>();

    private FrameLayout root;
    private MacView display;
    private ImageView bootImage;
    private android.graphics.Bitmap bootBmp;
    private java.nio.ByteBuffer bootBuf;
    private final int[] bootDims = new int[2];
    private KeyBar keyBar;
    private LinearLayout controlDock;
    private PerfHud hud;
    private LinearLayout bootPanel;
    private TextView bootTitle, bootLog;
    private ProgressBar bootSpinner;
    private ScrollView bootLogScroll;
    private TextView bootHomeBtn;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Machines.Mac mac;
    private long startedAt;
    private boolean ended, shuttingDown, showLog;
    /** The Mac's screen in millimetres as started or resized last, its cores and memory: a suspended Mac needs the same again. */
    /* What this process's Mac runs with (one Mac a process). Static: Android can make the activity again while the Mac runs
       (another language, font size or a swipe from Recents), and Suspend writes these down for the resume. */
    private static int macWMm, macHMm, macCpus, macRamMb;
    private static File runDir;
    /** Over everything while the Mac is being suspended. */
    private LinearLayout suspendPanel;
    private TextView suspendTitle;
    private long suspendingSince;
    private boolean resumeSeen;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (!Pad6.is()) {
            finish();
            return;
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        // The whole screen, camera cutout included: by default a landscape window with its bars
        // hidden leaves the cutout's edge black, and the Mac's screen size came from the full bounds.
        WindowManager.LayoutParams wl = getWindow().getAttributes();
        wl.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        getWindow().setAttributes(wl);
        Pad6.panelAtMacRate(this);
        Ui.sessionTheme(); // over the Mac's screen, the controls stay dark in either theme
        Ui.styleWindow(this, 0xff000000);

        root = new FrameLayout(this) {
            @Override
            protected void onLayout(boolean changed, int l, int t, int r, int b) {
                super.onLayout(changed, l, t, r, b);
                int w = r - l, h = b - t;
                fit(w, h);
                placeHud();
            }
        };
        root.setBackgroundColor(0xff000000);
        display = new MacView(this);
        display.getHolder().addCallback(this);
        display.onKeyboard = () -> display.toggleKeyboard();
        root.addView(display, new FrameLayout.LayoutParams(macW, macH, Gravity.CENTER));

        bootImage = new ImageView(this);
        bootImage.setBackgroundColor(0xff000000);
        bootImage.setScaleType(ImageView.ScaleType.FIT_CENTER);
        bootImage.setVisibility(View.GONE);
        root.addView(bootImage, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        bootPanel = new LinearLayout(this);
        bootPanel.setOrientation(LinearLayout.VERTICAL);
        bootPanel.setGravity(Gravity.CENTER_HORIZONTAL);
        bootPanel.setPadding(Ui.dp(this, 24), Ui.dp(this, 24), Ui.dp(this, 24), Ui.dp(this, 24));
        bootTitle = Ui.tnum(Ui.text(this, "", 19, Ui.TEXT));
        bootTitle.setTypeface(Typeface.DEFAULT_BOLD);
        bootTitle.setGravity(Gravity.CENTER);
        bootPanel.addView(bootTitle);

        bootSpinner = new ProgressBar(this);
        bootSpinner.setIndeterminateTintList(ColorStateList.valueOf(Ui.PRIMARY_BG));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(Ui.dp(this, 32), Ui.dp(this, 32));
        sp.topMargin = Ui.dp(this, 16);
        sp.bottomMargin = Ui.dp(this, 14);
        bootPanel.addView(bootSpinner, sp);

        TextView logToggle = Ui.pill(this, getString(R.string.boot_show_log), false, null);
        logToggle.setTextSize(13);
        logToggle.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 8));
        logToggle.setOnClickListener(v -> {
            showLog = !showLog;
            logToggle.setText(showLog ? R.string.boot_hide_log : R.string.boot_show_log);
            bootLogScroll.setVisibility(showLog ? View.VISIBLE : View.GONE);
        });
        bootPanel.addView(logToggle, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        bootLogScroll = new ScrollView(this);
        bootLogScroll.setBackgroundColor(0xeb141418);
        bootLogScroll.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
        bootLogScroll.setVisibility(View.GONE);
        bootLog = Ui.text(this, "", 10.5f, 0xffc6d0e0);
        bootLog.setTypeface(Typeface.MONOSPACE);
        bootLog.setLineSpacing(0, 1.15f);
        bootLogScroll.addView(bootLog, new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 220));
        blp.topMargin = Ui.dp(this, 14);
        bootPanel.addView(bootLogScroll, blp);

        FrameLayout.LayoutParams bpp = new FrameLayout.LayoutParams(
            Math.min(Ui.dp(this, 560), getResources().getDisplayMetrics().widthPixels),
            ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        root.addView(bootPanel, bpp);

        keyBar = new KeyBar(this);
        keyBar.setVisibility(View.GONE);
        keyBar.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> updateFloatingOffsets());
        root.addView(keyBar, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));

        hud = new PerfHud(this);
        hud.setVisibility(View.GONE);
        FrameLayout.LayoutParams hudLp = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
        root.addView(hud, hudLp);

        controlDock = buildControlDock();
        FrameLayout.LayoutParams dockLp = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.END);
        int margin = Ui.dp(this, 14);
        dockLp.setMargins(margin, margin, margin, margin);
        root.addView(controlDock, dockLp);

        floating.add(keyBar);
        floating.add(controlDock);
        keyBar.wake = this::wakeControls;
        main.postDelayed(dimControls, 3000);

        // The soft keyboard goes over the display, which keeps its size (resizing it as the keyboard
        // comes and goes was slow); the key bar and the control dock ride above the keyboard.
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        getWindow().setDecorFitsSystemWindows(false);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int ime = insets.isVisible(WindowInsets.Type.ime()) ? insets.getInsets(WindowInsets.Type.ime()).bottom : 0;
            if (ime != imeBottom) {
                imeBottom = ime;
                if (sessionMenu != null && sessionMenu.showing()) sessionMenu.hide();
                wakeControls();
                updateFloatingOffsets();
                root.post(this::panAboveKeyboard);
            }
            Insets cut = insets.getInsets(WindowInsets.Type.displayCutout());
            cutout = cut;
            placeHud();
            FrameLayout.LayoutParams dp = (FrameLayout.LayoutParams) controlDock.getLayoutParams();
            int rightMargin = Ui.dp(this, 14) + cut.right;
            int bottomMargin = Ui.dp(this, 14) + cut.bottom;
            if (dp.rightMargin != rightMargin || dp.bottomMargin != bottomMargin) {
                dp.rightMargin = rightMargin;
                dp.bottomMargin = bottomMargin;
                controlDock.setLayoutParams(dp);
            }
            return insets;
        });
        setContentView(root);
        display.requestFocus();
        hideBars();
        start();
    }

    /** Flat sharp translucent floating dock for keyboard & session menu icons. */
    private LinearLayout buildControlDock() {
        LinearLayout dock = new LinearLayout(this) {
            @Override
            public boolean dispatchTouchEvent(android.view.MotionEvent e) {
                wakeControls();
                return super.dispatchTouchEvent(e);
            }
        };
        dock.setOrientation(LinearLayout.HORIZONTAL);
        dock.setGravity(Gravity.CENTER_VERTICAL);
        dock.setBackground(Ui.round((Ui.SURFACE & 0x00ffffff) | 0xb3000000, Ui.PILL));
        dock.setPadding(Ui.dp(this, 6), 0, Ui.dp(this, 6), 0);
        dock.setFocusable(false);

        dock.addView(dockButton(R.drawable.ic_keyboard, getString(R.string.menu_keyboard), v -> display.toggleKeyboard()));

        View div = new View(this);
        div.setBackgroundColor(Ui.BORDER);
        dock.addView(div, new LinearLayout.LayoutParams(1, Ui.dp(this, 20)));

        dock.addView(dockButton(R.drawable.ic_menu, getString(R.string.menu_button), v -> menu()));

        // Prevent Android's right-edge back gesture from hijacking taps on the control dock.
        dock.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r > l && b > t) {
                v.setSystemGestureExclusionRects(Collections.singletonList(new Rect(0, 0, r - l, b - t)));
            }
        });
        return dock;
    }

    /** The dock and key bar fade to half after a few seconds untouched, so the Mac shows through. */
    private final Runnable dimControls = () -> {
        controlDock.animate().alpha(0.45f).setDuration(400).start();
        keyBar.animate().alpha(0.75f).setDuration(400).start();
    };

    private void wakeControls() {
        controlDock.animate().cancel();
        keyBar.animate().cancel();
        controlDock.setAlpha(1f);
        keyBar.setAlpha(1f);
        main.removeCallbacks(dimControls);
        main.postDelayed(dimControls, 3000);
    }

    private FrameLayout dockButton(int iconRes, String desc, View.OnClickListener click) {
        FrameLayout btn = new FrameLayout(this);
        int w = Ui.dp(this, 42), h = Ui.dp(this, 38);
        btn.setLayoutParams(new LinearLayout.LayoutParams(w, h));
        btn.setBackground(Ui.pressable(this));
        btn.setContentDescription(desc);
        btn.setFocusable(false);
        ImageView iv = Ui.icon(this, iconRes, 18, Ui.TEXT);
        btn.addView(iv, new FrameLayout.LayoutParams(Ui.dp(this, 18), Ui.dp(this, 18), Gravity.CENTER));
        btn.setOnClickListener(click);
        return btn;
    }

    /** Once something on the Mac starts to record (not before: most never do). */
    private void requestMicPermissionIfNeeded() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            android.content.SharedPreferences p = getSharedPreferences("session", MODE_PRIVATE);
            if (!p.getBoolean("askedMic", false)) {
                p.edit().putBoolean("askedMic", true).apply();
                requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, REQ_AUDIO);
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request == REQ_AUDIO && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) Native.micAllowed();
    }

    private void resizeGuestTo(int w, int h, int wMm, int hMm) {
        w = Math.max(320, Math.min(4096, w & ~63)); // a multiple of 64: see Machines.SCREENS
        h = Math.max(240, Math.min(4096, h & ~7));
        macW = w;
        macH = h;
        macWMm = wMm;
        macHMm = hMm;
        display.macW = w;
        display.macH = h;
        try {
            Files.write(new File(getFilesDir(), "screen").toPath(), (macW + "x" + macH).getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
        Native.resizeDisplay(w, h, wMm, hMm);
        root.requestLayout();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        hideBars();
        if (root != null) root.requestLayout();
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (Native.running()) {
            Native.trimMemory(level);
        }
    }

    /**
     * With the soft keyboard open, the whole Mac screen shrinks (a view transform: its surface keeps
     * its size, so nothing is reallocated) to fit, width and height, in what the keyboard and the key
     * bar leave, at the top; with the keyboard closed, back to full size.
     */
    private void panAboveKeyboard() {
        float scale = 1, shift = 0;
        int w = display.getWidth(), h = display.getHeight();
        if (imeBottom > 0 && w > 0 && h > 0) {
            int bar = keyBar.getVisibility() == View.VISIBLE ? keyBar.getHeight() : 0;
            int availH = root.getHeight() - imeBottom - bar, availW = root.getWidth();
            scale = Math.max(0.2f, Math.min(1f, Math.min((float) availH / h, (float) availW / w)));
            shift = -display.getTop();
        }
        display.setPivotX(w / 2f);
        display.setPivotY(0);
        display.animate().scaleX(scale).scaleY(scale).translationY(shift).setDuration(180).start();
    }

    /** The display in the Mac's screen's shape, as large as it fits above the key bar. */
    private void fit(int w, int h) {
        if (keyBar != null && keyBar.getVisibility() == View.VISIBLE) h -= keyBar.getHeight();
        int dw = w, dh = (int) ((long) w * macH / macW);
        if (dh > h) {
            dh = h;
            dw = (int) ((long) h * macW / macH);
        }
        // Within 3% of the space's shape (rounding of the Mac's screen size): fill it, no thin bars.
        if (w - dw <= w * 3 / 100 && h - dh <= h * 3 / 100) {
            dw = w;
            dh = h;
        }
        FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) display.getLayoutParams();
        int gravity = keyBar != null && keyBar.getVisibility() == View.VISIBLE ? Gravity.TOP | Gravity.CENTER_HORIZONTAL : Gravity.CENTER;
        if (p.width != dw || p.height != dh || p.gravity != gravity) {
            p.width = dw;
            p.height = dh;
            p.gravity = gravity;
            display.setLayoutParams(p);
        }
    }

    private void hideBars() {
        WindowInsetsController c = getWindow().getInsetsController();
        if (c != null) {
            c.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
            c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        }
    }

    /**
     * Where the Mac's CPUs run, again: Android moves an app that leaves the screen to its background cores, and the
     * kernel (4.19 here) forgets the cores a thread asked for when it does.
     */
    private static void placeCpus(boolean big) {
        Native.knob("HV_AFFINITY", Pad6.affinity(big));
    }

    private File machineDir() {
        if (runDir != null && Native.state() != Native.NOT_STARTED) return runDir; // a notification's intent names no Mac
        String extra = getIntent().getStringExtra("dir");
        if (extra != null) return new File(extra);
        java.util.List<Machines.Mac> all = Machines.all(this);
        return all.isEmpty() ? new File(getFilesDir(), "machines/Mac") : all.get(0).dir;
    }

    /** Starts the Mac with its settings (the extras override them). */
    private void start() {
        mac = Machines.load(this, machineDir());
        int[] screen = Machines.screenSize(mac.screen);
        Intent in = getIntent();
        display.mode = in.getIntExtra("touch", mac.touch);
        display.reverseScroll = mac.reverseScroll;
        display.speed = mac.trackpadPercent / 100f;
        if (startedAt == 0) startedAt = System.currentTimeMillis();
        if (Native.state() != Native.NOT_STARTED) {
            // This process already runs the Mac (the activity was made again): its screen is the one it started with.
            readScreen();
            showState();
            return;
        }
        String problem = mac.problem(this);
        if (problem != null) {
            stopped(getString(R.string.home_cannot_start, problem));
            return;
        }
        try {
            DiskGrow.recover(mac.dir); // a write to its disk that was cut short
        } catch (java.io.IOException e) {
            stopped(getString(R.string.home_cannot_start, String.valueOf(e.getMessage())));
            return;
        }
        int ram = in.getIntExtra("ram", mac.ramMb);
        macCpus = mac.cpus;
        Machines.Suspended was = Machines.Suspended.read(mac);
        if (was != null) {
            screen = new int[] {was.width, was.height, was.widthMm, was.heightMm};
            macCpus = was.cpus;
            ram = was.ramMb;
        }
        if (in.hasExtra("width")) // tests: a state kept elsewhere, of this size
            screen = new int[] {in.getIntExtra("width", 0), in.getIntExtra("height", 0), 0, 0};
        macRamMb = ram;
        macW = screen[0];
        macH = screen[1];
        macWMm = screen[2];
        macHMm = screen[3];
        display.macW = macW;
        display.macH = macH;
        root.requestLayout();
        String args = in.getStringExtra("bootArgs");
        String gpu = in.getStringExtra("gpu");
        String gpuLib = gpu == null ? new File(getApplicationInfo().nativeLibraryDir, "libreims_vgpu.so").getAbsolutePath() : ("none".equals(gpu) ? "" : gpu);
        try {
            Files.write(Machines.runningFile(this).toPath(), mac.dir.getAbsolutePath().getBytes(StandardCharsets.UTF_8));
            Files.write(new File(getFilesDir(), "screen").toPath(), (macW + "x" + macH).getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
        runDir = mac.dir;
        MacService.start(this, mac.name);
        Native.setEnv("HAYATE_CPUS=" + macCpus);
        Native.setEnv("HV_CURSOR_SCALE=" + mac.cursorScale);
        Native.setEnv("HV_AFFINITY=" + Pad6.affinity(mac.bigCores));
        Native.setEnv("HV_PVG_VBLANK=" + (mac.refreshEvents ? 1 : 0));
        Native.setEnv(Machines.ramFileEnv(this, mac.storageMemory, ram));
        // Apply selected custom Vulkan driver (e.g. Mesa Turnip via libadrenotools), if configured.
        String drvEnv = GpuDrivers.envForDriver(this, mac.gpuDriverId);
        if (drvEnv != null) Native.setEnv(drvEnv);
        String env = in.getStringExtra("env");
        if (env != null) Native.setEnv(env);
        GpuState.keepLast(this);
        // A setup only macOS itself can write (MacSetup): this start is its single-user mode, and the engine types it in.
        File script = new File(mac.dir, MacSetup.SCRIPT_FILE);
        setup = was == null && args == null && script.exists() ? SETUP_RUNS : SETUP_NONE;
        if (setup == SETUP_RUNS) Native.setEnv("HV_SETUP_SCRIPT=" + script.getAbsolutePath());
        int rc = Native.start(mac.dir.getAbsolutePath(), ram, args != null ? args : mac.bootArgs() + (setup == SETUP_RUNS ? " -s" : ""), gpuLib, screen[0], screen[1], screen[2], screen[3]);
        // Read by now. It has the password, and no start tries the same twice.
        if (setup == SETUP_RUNS) script.delete();
        if (rc == -2) {
            stopped(getString(R.string.boot_missing_files, mac.dir.getAbsolutePath()));
            return;
        }
        showState();
    }

    /** The screen size this process's Mac currently uses. */
    private void readScreen() {
        try {
            String[] s = new String(Files.readAllBytes(new File(getFilesDir(), "screen").toPath()), StandardCharsets.UTF_8).trim().split("x");
            macW = Integer.parseInt(s[0]);
            macH = Integer.parseInt(s[1]);
        } catch (Exception ignored) {
        }
        display.macW = macW;
        display.macH = macH;
        root.requestLayout();
    }

    /** The boot panel until macOS draws, the state twice a second. */
    private void showState() {
        if (ended) return;
        int s = Native.state();
        long secs = (System.currentTimeMillis() - startedAt) / 1000;
        long gpuFrames = 0;
        switch (s) {
            case Native.RESUMING:
                bootPanel.setVisibility(View.VISIBLE);
                bootTitle.setText(getString(R.string.boot_resuming, mac.name));
                break;
            case Native.SUSPENDING:
                if (suspendingSince == 0) showSuspending(); // the activity was made again meanwhile
                suspendTitle.setText(getString(R.string.boot_suspending, mac.name, (System.currentTimeMillis() - suspendingSince) / 1000));
                break;
            case Native.SUSPENDED:
                ended = true;
                Machines.runningFile(this).delete();
                ExitInfo.mark(this, "the Mac was suspended");
                goHome(true);
                return;
            case Native.RUNNING:
                if (setup != SETUP_NONE) {
                    showSetup();
                    break;
                }
                if (suspendingSince != 0) suspendFailed();
                if (!resumeSeen) afterResume();
                gpuFrames = Native.gpuFrames();
                if (!micSeen && Native.micWanted()) {
                    micSeen = true;
                    requestMicPermissionIfNeeded();
                }
                // One that goes on shows its last picture at once; macOS may draw nothing new for a while.
                if (gpuFrames > 0 || Native.resumed() == 1) {
                    if (bootImage.getVisibility() != View.GONE) {
                        bootImage.setVisibility(View.GONE);
                        bootImage.setImageDrawable(null);
                    }
                    if (bootBmp != null) {
                        bootBmp.recycle();
                        bootBmp = null;
                    }
                    bootBuf = null;
                    bootPanel.setVisibility(View.GONE);
                } else {
                    boolean hasBoot = Native.bootFrame(bootDims, null);
                    if (hasBoot && bootDims[0] > 0 && bootDims[1] > 0) {
                        int need = bootDims[0] * bootDims[1] * 4;
                        if (bootBuf == null || bootBuf.capacity() < need) {
                            bootBuf = java.nio.ByteBuffer.allocateDirect(need);
                        }
                        if (bootBmp == null || bootBmp.getWidth() != bootDims[0] || bootBmp.getHeight() != bootDims[1]) {
                            if (bootBmp != null) bootBmp.recycle();
                            bootBmp = android.graphics.Bitmap.createBitmap(bootDims[0], bootDims[1], android.graphics.Bitmap.Config.ARGB_8888);
                        }
                        if (Native.bootFrame(bootDims, bootBuf)) {
                            bootBuf.rewind();
                            bootBmp.copyPixelsFromBuffer(bootBuf);
                            bootImage.setImageBitmap(bootBmp);
                            bootImage.setVisibility(View.VISIBLE);
                            bootImage.invalidate();
                            if (!showLog) bootPanel.setVisibility(View.GONE);
                        }
                    } else {
                        bootPanel.setVisibility(View.VISIBLE);
                    }
                    if (bootPanel.getVisibility() == View.VISIBLE || showLog) {
                        bootPanel.setVisibility(View.VISIBLE);
                        bootTitle.setText(getString(R.string.boot_starting, mac.name, secs));
                        if (showLog) {
                            bootLog.setText(Native.console(40));
                            bootLogScroll.post(() -> bootLogScroll.fullScroll(View.FOCUS_DOWN));
                        }
                    }
                }
                break;
            case Native.RESET:
                if (setup != SETUP_NONE) endSetup();
                else restart();
                return;
            case Native.SHUT_DOWN:
                stopped(getString(R.string.boot_shut_down, mac.name));
                return;
            case Native.STOPPED:
                stopped(getString(R.string.boot_engine_stopped, Native.console(8)));
                return;
            default:
                break;
        }
        main.removeCallbacks(tick);
        main.postDelayed(tick, gpuFrames > 0 ? 500 : 150);
    }

    private final Runnable tick = this::showState;

    // ---- The start that only does macOS's first setup ----

    private static final int SETUP_NONE = 0, SETUP_RUNS = 1, SETUP_SAID = 2;
    /** This process's Mac, so also what an activity made again finds. */
    private static volatile int setup = SETUP_NONE;
    private static String setupStatus = "", setupResult;
    private static long setupSince;
    /** With no word for this long, macOS will not say any more (its start takes a minute or two); then after its last word, to restart. */
    private static final long SETUP_WAIT = 10 * 60_000, SETUP_RESTART = 45_000;

    /** What the engine says of it, noted. */
    private String readSetup() {
        String s = Native.setupStatus();
        if (setupSince == 0) setupSince = System.currentTimeMillis();
        if (!s.equals(setupStatus)) {
            setupStatus = s;
            setupSince = System.currentTimeMillis();
            MacSetup.log(this, "single-user mode: " + s, null);
        }
        if (setup == SETUP_RUNS && s.startsWith("result ")) {
            setup = SETUP_SAID;
            setupResult = s.substring(7).trim();
        }
        return s;
    }

    private void showSetup() {
        String s = readSetup();
        long now = System.currentTimeMillis();
        bootPanel.setVisibility(View.VISIBLE);
        bootTitle.setText(getString(setup == SETUP_SAID ? R.string.boot_setup_end : s.isEmpty() || s.equals("boot") ? R.string.boot_setup_start : R.string.boot_setup_write,
            (now - startedAt) / 1000));
        if (showLog) {
            bootLog.setText(Native.console(40));
            bootLogScroll.post(() -> bootLogScroll.fullScroll(View.FOCUS_DOWN));
        }
        // macOS started as usual (the words did not reach its kernel): so be it.
        if (setup == SETUP_RUNS && Native.gpuFrames() > 120 && s.equals("boot")) {
            MacSetup.log(this, "single-user mode: macOS started as usual", null);
            setup = SETUP_NONE;
            android.widget.Toast.makeText(this, R.string.boot_setup_not, android.widget.Toast.LENGTH_LONG).show();
        } else if (now - setupSince > (setup == SETUP_SAID ? SETUP_RESTART : SETUP_WAIT)) endSetup();
    }

    /** The single-user Mac restarts, or says no more: on to the usual start, or why there was no setup. */
    private void endSetup() {
        readSetup();
        if (setup == SETUP_RUNS) MacSetup.log(this, "single-user mode: ended without a result", null);
        String r = setup == SETUP_SAID ? setupResult : "";
        if (r.equals(MacSetup.OK) || r.equals(MacSetup.HAD)) {
            MacSetup.markDone(mac.dir);
            restart();
            return;
        }
        stopped(getString(r.equals(MacSetup.EARLY) ? R.string.boot_setup_early : r.equals(MacSetup.TAKEN_NAME) ? R.string.setup_taken
            : r.equals(MacSetup.NO_DATA) ? R.string.boot_setup_no_data : R.string.boot_setup_failed));
    }

    /** Once the Mac runs: whether it went on where it was suspended; what was said of that state is used up with it. */
    private void afterResume() {
        resumeSeen = true;
        int r = Native.resumed();
        if (r == 0) return;
        if (!mac.suspended()) new File(mac.dir, Machines.STATE_INFO).delete();
        if (r == 2) android.widget.Toast.makeText(this, R.string.resume_refused, android.widget.Toast.LENGTH_LONG).show();
    }

    /** The menu's Suspend: the whole Mac into a file beside its disk, then home; the next start goes on from it. */
    private void suspend() {
        if (ended || mac == null || !Native.running() || suspendingSince != 0 || setup != SETUP_NONE) return;
        long need = Machines.suspendBytes(macRamMb);
        if (mac.dir.getUsableSpace() < need) {
            android.widget.Toast.makeText(this, getString(R.string.suspend_no_space, Ui.bytes(need)), android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        Machines.Suspended s = new Machines.Suspended();
        s.width = macW;
        s.height = macH;
        s.widthMm = macWMm;
        s.heightMm = macHMm;
        s.cpus = macCpus;
        s.ramMb = macRamMb;
        s.appUpdated = Machines.appUpdated(this);
        try {
            s.write(mac.dir);
        } catch (Exception e) {
            android.widget.Toast.makeText(this, R.string.suspend_failed, android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        if (display.keyboardShown()) display.toggleKeyboard();
        showSuspending();
        if (Native.suspend()) showState();
        else suspendFailed();
    }

    /** Over everything, touches too: the Mac stands still while it is saved. */
    private void showSuspending() {
        suspendingSince = System.currentTimeMillis();
        if (suspendPanel == null) {
            suspendPanel = new LinearLayout(this);
            suspendPanel.setOrientation(LinearLayout.VERTICAL);
            suspendPanel.setGravity(Gravity.CENTER);
            suspendPanel.setBackgroundColor(0xcc000000);
            suspendPanel.setClickable(true);
            suspendTitle = Ui.tnum(Ui.text(this, "", 19, Ui.TEXT));
            suspendTitle.setTypeface(Typeface.DEFAULT_BOLD);
            suspendTitle.setGravity(Gravity.CENTER);
            suspendPanel.addView(suspendTitle);
            ProgressBar spin = new ProgressBar(this);
            spin.setIndeterminateTintList(ColorStateList.valueOf(Ui.PRIMARY_BG));
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(Ui.dp(this, 32), Ui.dp(this, 32));
            sp.topMargin = Ui.dp(this, 16);
            suspendPanel.addView(spin, sp);
        }
        suspendTitle.setText(getString(R.string.boot_suspending, mac.name, 0L));
        root.addView(suspendPanel, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    /** It could not be saved (no room, mostly) and runs on. */
    private void suspendFailed() {
        suspendingSince = 0;
        root.removeView(suspendPanel);
        new File(mac.dir, Machines.STATE_INFO).delete();
        android.widget.Toast.makeText(this, R.string.suspend_failed, android.widget.Toast.LENGTH_LONG).show();
    }

    /** Why the Mac is off, once it is. */
    private String stoppedFor;

    /** The Mac is off: say why, and offer the home screen, which ends this process (one Mac each). */
    private void stopped(String why) {
        if (ended) return;
        ended = true;
        stoppedFor = why;
        Machines.runningFile(this).delete();
        bootPanel.setVisibility(View.VISIBLE);
        bootTitle.setText(why);
        bootSpinner.setVisibility(View.GONE);
        if (bootHomeBtn == null) {
            bootHomeBtn = Ui.pill(this, R.drawable.ic_home, getString(R.string.boot_go_home), true, v -> goHome(true));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Ui.dp(this, 16);
            lp.bottomMargin = Ui.dp(this, 12);
            bootPanel.addView(bootHomeBtn, 2, lp);
        }
    }

    /**
     * The guest reset the machine (macOS restarting, or iBoot applying an update): the engine holds
     * one machine per process, so the Mac starts again in a new process.
     */
    private void restart() {
        if (ended) return;
        ended = true;
        android.content.SharedPreferences p = getSharedPreferences("session", MODE_PRIVATE);
        long now = System.currentTimeMillis();
        int resets = now - p.getLong("lastReset", 0) < 60_000 ? p.getInt("resets", 0) + 1 : 1;
        p.edit().putLong("lastReset", now).putInt("resets", resets).commit();
        if (resets > 5) {
            ended = false;
            stopped(getString(R.string.boot_restart_loop, resets - 1));
            return;
        }
        bootTitle.setText(R.string.boot_restarting);
        Intent again = new Intent(getIntent()).setClass(this, MainActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(again);
        ExitInfo.mark(this, "macOS restarted");
        Runtime.getRuntime().exit(0);
    }

    /** The home screen; with {@code end}, this session's process too (its Mac is off). */
    private void goHome(boolean end) {
        startActivity(new Intent(this, HomeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        if (end) {
            ExitInfo.mark(this, "back to Home; the Mac was off already" + (stoppedFor != null ? " (" + stoppedFor + ")" : ""));
            finishAndRemoveTask();
            stopService(new Intent(this, MacService.class)); /* else Android starts it again, in a process with no Mac */
            android.os.Process.killProcess(android.os.Process.myPid());
        }
    }

    @Override
    public void onBackPressed() {
        if (suspendingSince != 0 && !ended) return;
        if (sessionMenu != null && sessionMenu.showing()) {
            sessionMenu.hide();
            return;
        }
        if (keyBar.getVisibility() == View.VISIBLE) {
            setKeyBar(false);
            return;
        }
        goHome(ended); // a running Mac keeps running; Home's "Open" comes back to it
    }

    private void updateFloatingOffsets() {
        keyBar.setTranslationY(-imeBottom);
        int kbH = keyBar.getVisibility() == View.VISIBLE ? keyBar.getHeight() : 0;
        controlDock.setTranslationY(-(imeBottom + kbH));
    }

    private void setKeyBar(boolean on) {
        keyBar.setVisibility(on ? View.VISIBLE : View.GONE);
        wakeControls();
        root.requestLayout();
        root.post(this::updateFloatingOffsets);
    }

    private SessionMenu sessionMenu;

    private void menu() {
        if (sessionMenu == null) sessionMenu = new SessionMenu(this, root);
        if (sessionMenu.showing()) {
            sessionMenu.hide();
            return;
        }
        String name = mac != null ? mac.name : "Mac";
        wakeControls();
        int above = imeBottom + (keyBar.getVisibility() == View.VISIBLE ? keyBar.getHeight() : 0);
        sessionMenu.show(name, startedAt, !ended && Native.running(), display.mode, above, new SessionMenu.Actions() {
            @Override
            public void keyboard() {
                display.toggleKeyboard();
            }

            @Override
            public void keyBar() {
                setKeyBar(keyBar.getVisibility() != View.VISIBLE);
            }

            @Override
            public void touchMode() {
                if (display.mode == Machines.TOUCH_DIRECT) display.mode = Machines.TOUCH_NATIVE;
                else if (display.mode == Machines.TOUCH_NATIVE) display.mode = Machines.TOUCH_TRACKPAD;
                else display.mode = Machines.TOUCH_DIRECT;
                if (mac != null) {
                    mac.touch = display.mode;
                    Machines.Mac now = Machines.load(MainActivity.this, mac.dir); // the settings screen may have changed the rest since the start
                    now.touch = display.mode;
                    Machines.save(MainActivity.this, now);
                }
                android.widget.Toast.makeText(MainActivity.this,
                    Machines.touchLabelRes(display.mode),
                    android.widget.Toast.LENGTH_SHORT).show();
            }

            @Override
            public void settings() {
                if (mac != null) startActivity(new Intent(MainActivity.this, MacSettingsActivity.class)
                    .putExtra("dir", mac.dir.getAbsolutePath()).putExtra("running", !ended));
            }

            @Override
            public void home() {
                goHome(ended);
            }

            @Override
            public void typeCopied() {
                MainActivity.this.typeCopied();
            }

            @Override
            public void wifi() {
                try {
                    startActivity(new Intent(android.provider.Settings.Panel.ACTION_WIFI));
                } catch (android.content.ActivityNotFoundException e) {
                    startActivity(new Intent(android.provider.Settings.ACTION_WIFI_SETTINGS));
                }
            }

            @Override
            public void appleAccount() {
                Ui.dialog(MainActivity.this, getString(R.string.menu_apple_account),
                    getString(R.string.apple_account_message, getString(R.string.menu_type_copied)),
                    getString(R.string.apple_account_copy), Ui.ACCENT, () -> {
                        getSystemService(android.content.ClipboardManager.class)
                            .setPrimaryClip(android.content.ClipData.newPlainText("iMacPad6", "https://www.icloud.com"));
                        android.widget.Toast.makeText(MainActivity.this, R.string.ipad_copied, android.widget.Toast.LENGTH_SHORT).show();
                    },
                    getString(R.string.dialog_cancel));
            }

            @Override
            public void suspend() {
                MainActivity.this.suspend();
            }

            @Override
            public void shutDown() {
                shuttingDown = true;
                Native.powerButton();
            }

            @Override
            public void forceStop() {
                Ui.dialog(MainActivity.this,
                    getString(R.string.dialog_force_stop_title, name),
                    getString(R.string.dialog_force_stop_message),
                    getString(R.string.menu_force_stop), Ui.BAD, () -> {
                        Machines.runningFile(MainActivity.this).delete();
                        ExitInfo.mark(MainActivity.this, "Force Stop was chosen");
                        ended = true;
                        goHome(true);
                    },
                    getString(R.string.dialog_cancel));
            }
        });
    }

    /** One key at a time: the Mac's keyboard keeps few keys, and drops the oldest when it cannot follow. */
    private static final int TYPE_MS = 25, TYPE_MAX = 2000;
    private String typing;
    private int typed;
    private final Runnable typeNext = new Runnable() {
        @Override
        public void run() {
            if (typing == null) return;
            if (typed >= typing.length() || !Native.running()) {
                stopTyping();
                return;
            }
            Keys.type(typing.charAt(typed++));
            main.postDelayed(this, TYPE_MS);
        }
    };

    private void stopTyping() {
        typing = null;
        main.removeCallbacks(typeNext);
    }

    /** Types the text copied on the tablet into the Mac, without its last line end: Return is the user's to press. */
    private void typeCopied() {
        stopTyping();
        android.content.ClipData clip = getSystemService(android.content.ClipboardManager.class).getPrimaryClip();
        CharSequence copied = clip != null && clip.getItemCount() > 0 ? clip.getItemAt(0).coerceToText(this) : null;
        String text = copied != null ? copied.toString().replace("\r\n", "\n").replaceAll("\\s+$", "") : "";
        String say = null;
        StringBuilder can = new StringBuilder();
        for (int i = 0; i < text.length(); i++) if (Keys.has(text.charAt(i))) can.append(text.charAt(i));
        if (text.isEmpty()) say = getString(R.string.type_nothing);
        else if (text.length() > TYPE_MAX) say = getString(R.string.type_too_long, TYPE_MAX);
        else if (can.length() < text.length()) say = getString(R.string.type_skipped, text.length() - can.length());
        if (say != null) android.widget.Toast.makeText(this, say, android.widget.Toast.LENGTH_LONG).show();
        if (text.length() > TYPE_MAX || can.length() == 0) return;
        Keys.sticky.clear(); // a held Command would make the first letter a shortcut
        if (Keys.stickyChanged != null) Keys.stickyChanged.run();
        typing = can.toString();
        typed = 0;
        typeNext.run();
    }

    @Override
    protected void onNewIntent(Intent in) {
        super.onNewIntent(in);
        if ("dev.hayate.android.POWER".equals(in.getAction())) Native.powerButton();
        if ("dev.hayate.android.RESIZE".equals(in.getAction())) {
            int w = in.getIntExtra("width", 0);
            int h = in.getIntExtra("height", 0);
            int wMm = in.getIntExtra("widthMm", 0);
            int hMm = in.getIntExtra("heightMm", 0);
            if (w >= 320 && h >= 240) resizeGuestTo(w, h, wMm, hMm);
        }
        if ("dev.hayate.android.KEY".equals(in.getAction())) {
            int code = in.getIntExtra("code", 0);
            if (code > 0) {
                if (in.hasExtra("down")) {
                    Native.key(code, in.getBooleanExtra("down", true));
                } else {
                    Keys.chord(code);
                }
            }
            String knob = in.getStringExtra("knob");
            if (knob != null && knob.indexOf('=') > 0) {
                try {
                    int r = Native.knob(knob.substring(0, knob.indexOf('=')), Integer.parseInt(knob.substring(knob.indexOf('=') + 1).trim()));
                    android.util.Log.i("iMacPad6", "knob " + knob + (r != 0 ? " set" : " unknown"));
                } catch (NumberFormatException ignored) {
                }
            }
            if (in.hasExtra("px")) display.pointerAt(in.getIntExtra("px", 0), in.getIntExtra("py", 0));
            // At the pointer: --ez click true, --ez button true|false (held, for a drag), --ei wheel n.
            if (in.getBooleanExtra("click", false)) {
                display.postDelayed(() -> Native.mouseButton(0, true), 60);
                display.postDelayed(() -> Native.mouseButton(0, false), 140);
            }
            if (in.hasExtra("button")) Native.mouseButton(0, in.getBooleanExtra("button", false));
            if (in.hasExtra("wheel")) Native.wheel(in.getIntExtra("wheel", 0), 0);
            if (in.getBooleanExtra("menu", false)) menu();
            if (in.getBooleanExtra("settings", false)) startActivity(new Intent(this, SettingsActivity.class));
            if (in.getBooleanExtra("suspend", false)) suspend();
            if (in.hasExtra("ime")) {
                if (in.getBooleanExtra("ime", true) != display.keyboardShown()) display.toggleKeyboard();
            }
            String text = in.getStringExtra("text");
            if (text != null) for (int i = 0; i < text.length(); i++) Keys.type(text.charAt(i));
            String keys = in.getStringExtra("keys");
            if (keys != null) {
                for (String chord : keys.split(",")) {
                    String[] parts = chord.trim().split("[+]");
                    int[] codes = new int[parts.length];
                    try {
                        for (int i = 0; i < parts.length; i++) codes[i] = Integer.parseInt(parts[i].trim());
                    } catch (NumberFormatException e) {
                        continue;
                    }
                    Keys.chord(codes);
                }
            }
        }
    }

    @Override
    public void surfaceCreated(SurfaceHolder h) {
        Native.setSurface(h.getSurface());
    }

    @Override
    public void surfaceChanged(SurfaceHolder h, int format, int w, int hgt) {
        Native.setSurface(h.getSurface());
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder h) {
        Native.setSurface(null);
    }

    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) hideBars();
    }

    /** Shows or hides the performance overlay as Settings says (read again on each return). */
    private void applyHud() {
        String version = "";
        try {
            version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception ignored) {
        }
        hud.configure(AppSettings.hud(this), AppSettings.hudItems(this), AppSettings.hudOpacity(this), version);
        hudPlace = AppSettings.hudPlace(this);
        placeHud();
    }

    /** The overlay in its corner of the Mac's screen: below the menu bar, or above the Dock (and the control dock). */
    private void placeHud() {
        if (hud == null || controlDock == null || root.getHeight() == 0) return;
        boolean bottom = hudPlace == AppSettings.HUD_BOTTOM_LEFT || hudPlace == AppSettings.HUD_BOTTOM_RIGHT;
        boolean right = hudPlace == AppSettings.HUD_TOP_RIGHT || hudPlace == AppSettings.HUD_BOTTOM_RIGHT;
        FrameLayout.LayoutParams on = (FrameLayout.LayoutParams) display.getLayoutParams(), p = (FrameLayout.LayoutParams) hud.getLayoutParams();
        int gap = Ui.dp(this, 8), side = Math.max(0, (root.getWidth() - on.width) / 2);
        int over = on.gravity == Gravity.CENTER ? Math.max(0, (root.getHeight() - on.height) / 2) : 0;
        int under = Math.max(0, root.getHeight() - over - on.height);
        float point = (float) on.height / macH * (macWMm > 0 ? 2 : 1); // of macOS: two pixels on a sharp (HiDPI) screen
        int left = Math.max(side, cutout.left) + gap, end = Math.max(side, cutout.right) + gap;
        int top = Math.max(over + Math.round(MENU_BAR * point), cutout.top) + gap;
        int low = Math.max(under + Math.round(DOCK * point), cutout.bottom) + gap;
        if (right) low = Math.max(low, controlDock.getHeight() + Ui.dp(this, 14) + cutout.bottom + gap);
        int gravity = (bottom ? Gravity.BOTTOM : Gravity.TOP) | (right ? Gravity.RIGHT : Gravity.LEFT);
        int[] m = {right ? 0 : left, bottom ? 0 : top, right ? end : 0, bottom ? low : 0};
        if (p.gravity == gravity && p.leftMargin == m[0] && p.topMargin == m[1] && p.rightMargin == m[2] && p.bottomMargin == m[3]) return;
        p.gravity = gravity;
        p.setMargins(m[0], m[1], m[2], m[3]);
        root.post(() -> hud.setLayoutParams(p));
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopTyping();
        hud.configure(false, 0, 0, null);
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyHud();
        if (mac != null) {
            // Settings may have changed while away (input and the CPUs' cores apply at once).
            Machines.Mac now = Machines.load(this, mac.dir);
            display.reverseScroll = now.reverseScroll;
            display.speed = now.trackpadPercent / 100f;
            display.mode = now.touch;
            mac.name = now.name;
            mac.screen = now.screen;
            mac.gpuDriverId = now.gpuDriverId;
            mac.bigCores = now.bigCores;
            if (now.refreshEvents != mac.refreshEvents) {
                mac.refreshEvents = now.refreshEvents;
                if (Native.running()) Native.knob("HV_PVG_VBLANK", mac.refreshEvents ? 1 : 0);
            }
            if (Native.running()) {
                placeCpus(mac.bigCores);
                display.postDelayed(() -> { // Android may move the app back to the foreground's cores only after this
                    if (!ended && Native.running()) placeCpus(mac.bigCores);
                }, 2000);
            }
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        return macKey(e) || super.dispatchKeyEvent(e);
    }

    /** A key for the Mac, if it is one it has (Back and the volume keys stay Android's): true when it went there. */
    static boolean macKey(KeyEvent e) {
        int kc = e.getKeyCode();
        if (kc == KeyEvent.KEYCODE_BACK || kc == KeyEvent.KEYCODE_VOLUME_UP || kc == KeyEvent.KEYCODE_VOLUME_DOWN) return false;
        int code = Keys.code(e);
        if (code == 0 || !Native.running()) return false;
        if (setup != SETUP_NONE) return true; // it would go into the shell's lines
        Keys.endShiftRun();
        if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) Native.key(code, true);
        else if (e.getAction() == KeyEvent.ACTION_UP) Native.key(code, false);
        return true;
    }
}
