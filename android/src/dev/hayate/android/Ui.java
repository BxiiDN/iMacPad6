package dev.hayate.android;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Insets;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ImageSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

/**
 * iMacPad6's look, from its icon: a night blue page, violet for the one main action, and a layout for the Pad 6 lying on
 * its side: a rail on the left, and two columns of cards. Held upright (or in a narrow window) it is one column.
 */
final class Ui {
    // The palette: dark or light, chosen by applyTheme before a screen is built.
    static int PAGE, SURFACE, CARD, CARD_ALT, CARD_PRESSED, BORDER, HAIRLINE;
    /** A chosen option among several (segments, chips): not the violet of the main action. */
    static int SELECTED;
    static int TEXT, DIM, FAINT;
    static int PRIMARY_BG, PRIMARY_FG;
    static int ACCENT, GOOD, WARN, BAD, BAD_SOFT;
    /** Ripples on cards and pages (RIPPLE_LIGHT) and on the main action (RIPPLE_DARK). */
    static int RIPPLE_LIGHT, RIPPLE_DARK = 0x26000000;
    /** Switch and slider tracks when off, and a switch's thumb when off. */
    static int TRACK, THUMB_OFF;
    static int ZONE_GREEN, ZONE_YELLOW, ZONE_RED;
    static boolean dark = true;

    static final int THEME_SYSTEM = 0, THEME_DARK = 1, THEME_LIGHT = 2;

    static {
        palette(true);
    }

    private static void palette(boolean d) {
        dark = d;
        if (d) {
            PAGE = 0xff0b0d1e; SURFACE = 0xff151932; CARD_ALT = 0xff1f2445; CARD_PRESSED = 0xff282e56;
            BORDER = 0xff2c3360; HAIRLINE = 0xff222849; SELECTED = 0xff3b3f86;
            TEXT = 0xfff4f4fb; DIM = 0xffa7acce; FAINT = 0xff7f86ae;
            PRIMARY_BG = 0xff6d5bff; PRIMARY_FG = 0xffffffff;
            ACCENT = 0xffa99eff; GOOD = 0xff4fd18b; WARN = 0xffffb35c; BAD = 0xffff6b7d; BAD_SOFT = 0xff3a1a33;
            RIPPLE_LIGHT = 0x22ffffff; TRACK = 0xff2d3462; THUMB_OFF = 0xffb9bdd6;
        } else {
            PAGE = 0xfff3f3fb; SURFACE = 0xffffffff; CARD_ALT = 0xffeaeaf6; CARD_PRESSED = 0xffdedef0;
            BORDER = 0xffd6d7ea; HAIRLINE = 0xffe7e7f3; SELECTED = 0xffdbd6ff;
            TEXT = 0xff15162b; DIM = 0xff595c7b; FAINT = 0xff767a99;
            PRIMARY_BG = 0xff5b47eb; PRIMARY_FG = 0xffffffff;
            ACCENT = 0xff4a38cf; GOOD = 0xff1a8a4e; WARN = 0xffa86400; BAD = 0xffd12f4a; BAD_SOFT = 0xfffce5ea;
            RIPPLE_LIGHT = 0x1a000000; TRACK = 0xffd2d3e8; THUMB_OFF = 0xffffffff;
        }
        CARD = SURFACE;
        ZONE_GREEN = GOOD;
        ZONE_YELLOW = WARN;
        ZONE_RED = BAD;
    }

    /** The theme the user chose (Settings, from Home): system, dark or light. */
    static int themeChoice(Context c) {
        return c.getSharedPreferences("app", Context.MODE_PRIVATE).getInt("theme", THEME_SYSTEM);
    }

    static void setThemeChoice(Context c, int t) {
        c.getSharedPreferences("app", Context.MODE_PRIVATE).edit().putInt("theme", t).apply();
    }

    /** The dark palette, for the session screen whatever the theme. */
    static void sessionTheme() {
        palette(true);
    }

    /** Sets the palette for a screen about to be built: the user's choice, or Android's dark mode. */
    static void applyTheme(Context c) {
        int t = themeChoice(c);
        boolean d = t == THEME_DARK || t == THEME_SYSTEM
            && (c.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                != android.content.res.Configuration.UI_MODE_NIGHT_NO;
        palette(d);
    }

    /** Corner radii (dp): cards, buttons and tiles, small controls; PILL makes a capsule. */
    static final float R_CARD = 24, R_BUTTON = 16, R_SMALL = 12, PILL = 999;

    private static final Object CARD_TAG = new Object();

    private static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);

    private Ui() {}

    static int dp(Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    static Typeface medium() {
        return MEDIUM;
    }

    /** System bars in the page's colour, with dark icons on a light page and light icons on a dark one. */
    static void styleWindow(Activity a, int barColor) {
        Window w = a.getWindow();
        w.setStatusBarColor(barColor);
        w.setNavigationBarColor(barColor);
        w.getDecorView();
        WindowInsetsController c = w.getInsetsController();
        if (c != null) {
            int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            boolean lightBar = Color.luminance(barColor) > 0.5f;
            c.setSystemBarsAppearance(lightBar ? light : 0, light);
        }
    }

    /** Pixels for dp without a Context (drawables made in static helpers). */
    static float px(float dp) {
        return dp * Resources.getSystem().getDisplayMetrics().density;
    }

    static GradientDrawable round(int color, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(px(radiusDp));
        return d;
    }

    static GradientDrawable outline(int fill, int stroke, float strokeDp, float radiusDp) {
        GradientDrawable d = round(fill, radiusDp);
        d.setStroke(Math.max(1, Math.round(px(strokeDp))), stroke);
        return d;
    }

    /** A filled shape (rounded, R_BUTTON) for chips, badges and selections. */
    static Drawable flat(int color) {
        return round(color, R_SMALL);
    }

    /** A pressable filled shape, rounded (R_BUTTON); with no fill, a plain rectangle (rows inside cards). */
    static Drawable rippleFlat(int fill, int rippleColor) {
        return fill != 0 ? rippleRound(fill, rippleColor, R_BUTTON)
            : new RippleDrawable(ColorStateList.valueOf(rippleColor), null, new ColorDrawable(0xffffffff));
    }

    static Drawable rippleRound(int fill, int rippleColor, float radiusDp) {
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), round(fill, radiusDp), round(0xffffffff, radiusDp));
    }

    /** A selected tile: the fill with a violet ring. */
    static Drawable selected(int fill) {
        return outline(fill, PRIMARY_BG, 2, R_BUTTON);
    }

    static Drawable bottomAccent(Context c, int bg, int accentColor, int thicknessDp) {
        return selected(bg);
    }

    static Drawable bottomHairline(int bg, int lineColor) {
        LayerDrawable ld = new LayerDrawable(new Drawable[] {
            new ColorDrawable(lineColor),
            new ColorDrawable(bg)
        });
        ld.setLayerInset(1, 0, 0, 0, 1);
        return ld;
    }

    static Drawable topHairline(int bg, int lineColor) {
        LayerDrawable ld = new LayerDrawable(new Drawable[] {
            new ColorDrawable(lineColor),
            new ColorDrawable(bg)
        });
        ld.setLayerInset(1, 0, 1, 0, 0);
        return ld;
    }

    static Drawable pressable(Context c) {
        return rippleFlat(0, RIPPLE_LIGHT);
    }

    static View divider(Context c) {
        View line = new View(c);
        line.setBackgroundColor(HAIRLINE);
        line.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
        return line;
    }

    static ImageView icon(Context c, int resId, int sizeDp, int tint) {
        ImageView iv = new ImageView(c);
        iv.setImageResource(resId);
        if (tint != 0) iv.setColorFilter(tint);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int px = dp(c, sizeDp);
        iv.setLayoutParams(new LinearLayout.LayoutParams(px, px));
        return iv;
    }

    /** A small status chip: the colour's text on a faint wash of it. */
    static TextView statusTag(Context c, String label, int color) {
        TextView t = text(c, label, 12, color);
        t.setTypeface(MEDIUM);
        t.setLineSpacing(0, 1f);
        t.setPadding(dp(c, 9), dp(c, 3), dp(c, 9), dp(c, 4));
        t.setBackground(round((color & 0x00ffffff) | 0x24000000, PILL));
        return t;
    }

    static TextView tnum(TextView tv) {
        tv.setFontFeatureSettings("tnum");
        return tv;
    }

    /** Where a page is in the rail; NAV_NONE: a page of its own, with a back button and no rail. */
    static final int NAV_NONE = 0, NAV_HOME = 1, NAV_SETTINGS = 2, NAV_ABOUT = 3, NAV_IPAD = 4;

    /**
     * A screen: the rail (top-level pages, when there is room), a title bar with a place for actions, and a scrolling body of
     * one column or, after {@link #twoColumns}, two side by side ("side" goes under "column" when the window is narrow).
     */
    static final class Page {
        /** From these widths on (dp): the rail beside the page, and two columns in it. */
        private static final int RAIL_FROM = 1000, TWO_FROM = 760, RAIL_WIDTH = 232;
        final ScrollView scroll;
        final LinearLayout column, side;
        /** At the right end of the title bar. */
        final LinearLayout actions;
        final TextView titleView;
        final TextView subtitleView;
        /** Whether the rail shows. */
        boolean rail;
        /** Run after the page took another width (turned, or in a window of another size). */
        Runnable onArrange;
        private final Activity a;
        private final LinearLayout body, bar, main;
        private final FrameLayout back;
        private final View railView;
        private boolean two, plain;
        private int bodyWidth;

        Page(Activity a, String title, String subtitle, int nav) {
            this.a = a;
            applyTheme(a);
            LinearLayout outer = new LinearLayout(a);
            outer.setBackgroundColor(PAGE);
            railView = nav != NAV_NONE ? rail(a, nav) : null;
            if (railView != null) outer.addView(railView, new LinearLayout.LayoutParams(dp(a, RAIL_WIDTH), ViewGroup.LayoutParams.MATCH_PARENT));

            main = new LinearLayout(a);
            main.setOrientation(LinearLayout.VERTICAL);
            outer.addView(main, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));

            bar = new LinearLayout(a);
            bar.setGravity(Gravity.CENTER_VERTICAL);
            bar.setMinimumHeight(dp(a, 76));
            back = new FrameLayout(a);
            back.setBackground(rippleRound(SURFACE, RIPPLE_LIGHT, PILL));
            back.setContentDescription(a.getString(R.string.nav_back));
            back.addView(icon(a, R.drawable.ic_back, 20, TEXT), new FrameLayout.LayoutParams(dp(a, 20), dp(a, 20), Gravity.CENTER));
            back.setOnClickListener(v -> a.onBackPressed());
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(dp(a, 44), dp(a, 44));
            bp.rightMargin = dp(a, 14);
            bar.addView(back, bp);
            LinearLayout titles = new LinearLayout(a);
            titles.setOrientation(LinearLayout.VERTICAL);
            titleView = text(a, title, 24, TEXT);
            titleView.setTypeface(Typeface.DEFAULT_BOLD);
            titleView.setLetterSpacing(-0.015f);
            titleView.setSingleLine(true);
            titleView.setEllipsize(TextUtils.TruncateAt.END);
            titles.addView(titleView);
            subtitleView = text(a, subtitle, 13, DIM);
            subtitleView.setSingleLine(true);
            subtitleView.setEllipsize(TextUtils.TruncateAt.END);
            if (subtitle == null) subtitleView.setVisibility(View.GONE);
            titles.addView(subtitleView);
            bar.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            actions = new LinearLayout(a);
            actions.setGravity(Gravity.CENTER_VERTICAL);
            bar.addView(actions);
            main.addView(bar);

            scroll = new ScrollView(a);
            scroll.setFillViewport(true);
            scroll.setClipToPadding(false);
            body = new LinearLayout(a);
            column = new LinearLayout(a);
            column.setOrientation(LinearLayout.VERTICAL);
            side = new LinearLayout(a);
            side.setOrientation(LinearLayout.VERTICAL);
            side.setVisibility(View.GONE);
            body.addView(column);
            body.addView(side);
            scroll.addView(body);
            main.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

            outer.setOnApplyWindowInsetsListener((v, insets) -> {
                Insets s = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                Insets ime = insets.getInsets(WindowInsets.Type.ime());
                v.setPadding(s.left, s.top, s.right, 0);
                scroll.setPadding(0, 0, 0, Math.max(s.bottom, ime.bottom));
                if (railView != null) railView.setPadding(railView.getPaddingLeft(), railView.getPaddingTop(), railView.getPaddingRight(), dp(a, 20) + s.bottom);
                return insets;
            });
            // The window's size before the first layout, so that nothing jumps; then whatever it really gets.
            arrange(a.getWindowManager().getCurrentWindowMetrics().getBounds().width());
            outer.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                int w = r - l - v.getPaddingLeft() - v.getPaddingRight();
                if (w != bodyWidth) v.post(() -> arrange(w));
            });
            a.setContentView(outer);
            styleWindow(a, PAGE);
        }

        /** Two columns, when the window has room for them. */
        Page twoColumns() {
            two = true;
            side.setVisibility(View.VISIBLE);
            int w = bodyWidth;
            bodyWidth = 0;
            arrange(w);
            return this;
        }

        private void arrange(int window) {
            if (window <= 0 || window == bodyWidth) return;
            bodyWidth = window;
            rail = railView != null && !plain && window >= dp(a, RAIL_FROM);
            if (railView != null) railView.setVisibility(rail ? View.VISIBLE : View.GONE);
            // Home has nowhere to go back to; the rail replaces the button on the others.
            back.setVisibility(rail || railView != null && railView.getTag().equals(NAV_HOME) ? View.GONE : View.VISIBLE);

            int w = window - (rail ? dp(a, RAIL_WIDTH) : 0), margin = dp(a, w >= dp(a, TWO_FROM) ? 28 : 20);
            boolean beside = two && w >= dp(a, TWO_FROM);
            int in = Math.max(margin, (w - dp(a, two || rail ? 1160 : 720)) / 2);
            bar.setPadding(in, dp(a, 10), in, dp(a, 6));
            body.setPadding(in, 0, in, dp(a, 32));
            body.setOrientation(beside ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
            int each = beside ? 0 : ViewGroup.LayoutParams.MATCH_PARENT;
            column.setLayoutParams(new LinearLayout.LayoutParams(each, ViewGroup.LayoutParams.WRAP_CONTENT, beside ? 1 : 0));
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(each, ViewGroup.LayoutParams.WRAP_CONTENT, beside ? 1 : 0);
            if (beside) sp.leftMargin = dp(a, 24);
            side.setLayoutParams(sp);
            if (onArrange != null) onArrange.run();
        }

        /** For the notice on other devices: nothing to go to. */
        void hideRail() {
            plain = true;
            int w = bodyWidth;
            bodyWidth = 0;
            arrange(w);
        }

        /** The width cards get (px), for those that change their shape with it. */
        int contentWidth() {
            return bodyWidth - (rail ? dp(a, RAIL_WIDTH) : 0) - body.getPaddingLeft() - body.getPaddingRight();
        }
    }

    /** The rail: the app, its top-level pages, and what the tablet has free. */
    private static View rail(Activity a, int here) {
        LinearLayout r = new LinearLayout(a);
        r.setTag(here);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setBackgroundColor(SURFACE);
        r.setPadding(dp(a, 14), dp(a, 18), dp(a, 14), dp(a, 20));

        LinearLayout brand = new LinearLayout(a);
        brand.setGravity(Gravity.CENTER_VERTICAL);
        brand.setPadding(dp(a, 6), 0, 0, dp(a, 22));
        ImageView logo = new ImageView(a);
        logo.setImageResource(R.mipmap.ic_launcher);
        brand.addView(logo, new LinearLayout.LayoutParams(dp(a, 40), dp(a, 40)));
        TextView name = text(a, a.getString(R.string.app_name), 18, TEXT);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setLetterSpacing(-0.01f);
        name.setPadding(dp(a, 12), 0, 0, 0);
        brand.addView(name);
        r.addView(brand);

        railItem(a, r, here, NAV_HOME, R.drawable.ic_display, R.string.home_section_macs, HomeActivity.class);
        railItem(a, r, here, NAV_IPAD, R.drawable.ic_ipad, R.string.ipad_nav, IpadActivity.class);
        railItem(a, r, here, NAV_SETTINGS, R.drawable.ic_settings, R.string.settings_title, SettingsActivity.class);
        railItem(a, r, here, NAV_ABOUT, R.drawable.ic_info, R.string.settings_section_about, AboutActivity.class);

        r.addView(new View(a), new LinearLayout.LayoutParams(1, 0, 1));
        android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
        TextView storage = railFact(a, r, R.string.rail_storage_free), memory = railFact(a, r, R.string.rail_memory_free);
        Runnable read = () -> {
            a.getSystemService(android.app.ActivityManager.class).getMemoryInfo(mi);
            storage.setText(bytes(a.getFilesDir().getUsableSpace()));
            memory.setText(bytes(mi.availMem));
        };
        read.run();
        // Read again on coming back to the page: a Mac may have run since.
        r.getViewTreeObserver().addOnWindowFocusChangeListener(focus -> {
            if (focus) read.run();
        });
        return r;
    }

    private static void railItem(Activity a, LinearLayout rail, int here, int to, int iconRes, int label, Class<? extends Activity> screen) {
        boolean on = here == to;
        LinearLayout i = new LinearLayout(a);
        i.setGravity(Gravity.CENTER_VERTICAL);
        i.setPadding(dp(a, 14), 0, dp(a, 14), 0);
        i.setBackground(on ? round(SELECTED, R_BUTTON) : rippleRound(SURFACE, RIPPLE_LIGHT, R_BUTTON));
        i.setSelected(on);
        ImageView iv = icon(a, iconRes, 20, on ? TEXT : DIM);
        i.addView(iv);
        TextView t = text(a, a.getString(label), 15, on ? TEXT : DIM);
        t.setTypeface(MEDIUM);
        t.setSingleLine(true);
        t.setPadding(dp(a, 14), 0, 0, 0);
        i.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (to == NAV_IPAD) i.addView(statusTag(a, a.getString(R.string.ipad_tag), WARN));
        if (!on) i.setOnClickListener(v -> {
            // Home is a single task: starting it closes what is over it. The others replace each other over Home.
            a.startActivity(new android.content.Intent(a, screen));
            if (here != NAV_HOME && to != NAV_HOME) a.finish();
            a.overridePendingTransition(0, 0);
        });
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(a, 50));
        p.bottomMargin = dp(a, 6);
        rail.addView(i, p);
    }

    private static TextView railFact(Activity a, LinearLayout rail, int label) {
        LinearLayout f = new LinearLayout(a);
        f.setPadding(dp(a, 8), dp(a, 5), dp(a, 8), 0);
        f.addView(text(a, a.getString(label), 12, FAINT), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView v = tnum(text(a, "", 12, DIM));
        f.addView(v);
        rail.addView(f);
        return v;
    }

    /** A view in a tablet's frame, as the icon draws one. */
    static FrameLayout framed(Context c, View screen) {
        FrameLayout f = new FrameLayout(c);
        int edge = dp(c, 7);
        f.setPadding(edge, edge, edge, edge);
        f.setBackground(round(dark ? 0xffe9eaf6 : 0xff23264a, 20));
        screen.setBackground(round(CARD_ALT, 14));
        screen.setClipToOutline(true);
        f.addView(screen, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return f;
    }

    /** A small label over a value, for a Mac's figures. */
    static LinearLayout fact(Context c, String label, String value) {
        LinearLayout f = new LinearLayout(c);
        f.setOrientation(LinearLayout.VERTICAL);
        f.setPadding(dp(c, 14), dp(c, 10), dp(c, 14), dp(c, 11));
        f.setBackground(round(CARD_ALT, R_BUTTON));
        f.addView(text(c, label, 12, DIM));
        TextView v = tnum(text(c, value, 15, TEXT));
        v.setTypeface(MEDIUM);
        v.setMaxLines(2);
        v.setEllipsize(TextUtils.TruncateAt.END);
        f.addView(v);
        return f;
    }

    static TextView text(Context c, String s, float sp, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    /** A section's label, over its card. */
    static TextView heading(Context c, String s) {
        TextView t = text(c, s, 15, TEXT);
        t.setTypeface(MEDIUM);
        t.setPadding(dp(c, 6), dp(c, 18), dp(c, 6), dp(c, 10));
        return t;
    }

    /** A rounded group of rows (addRow), with inset dividers between them. */
    static LinearLayout card(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(round(SURFACE, R_CARD));
        l.setClipToOutline(true);
        l.setPadding(dp(c, 18), dp(c, 4), dp(c, 18), dp(c, 4));
        l.setTag(CARD_TAG);
        return l;
    }

    /** A row into a section; in a card it reaches the card's edges (its press ripple too), its content inset. */
    static void addRow(LinearLayout section, View row) {
        Context c = section.getContext();
        if (section.getChildCount() > 0) {
            section.addView(divider(c));
        }
        if (section.getTag() != CARD_TAG) {
            section.addView(row);
            return;
        }
        int in = dp(c, 18);
        row.setPadding(row.getPaddingLeft() + in, row.getPaddingTop(), row.getPaddingRight() + in, row.getPaddingBottom());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = -in;
        lp.rightMargin = -in;
        section.addView(row, lp);
    }

    static LinearLayout row(Context c, String title, String value, int titleColor, View.OnClickListener click) {
        return iconRow(c, 0, title, value, titleColor, false, click);
    }

    static LinearLayout iconRow(Context c, int iconRes, String title, String value, int titleColor, boolean chevron,
                                View.OnClickListener click) {
        LinearLayout r = new LinearLayout(c);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(c, 14), 0, dp(c, 14));
        r.setMinimumHeight(dp(c, 48));
        if (iconRes != 0) {
            ImageView iv = icon(c, iconRes, 18, titleColor);
            LinearLayout.LayoutParams ip = (LinearLayout.LayoutParams) iv.getLayoutParams();
            ip.rightMargin = dp(c, 12);
            r.addView(iv, ip);
        }
        TextView t = text(c, title, 15, titleColor);
        t.setTypeface(MEDIUM);
        r.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (value != null) {
            TextView val = text(c, value, 14, DIM);
            val.setTag("row_value");
            val.setMaxLines(1);
            val.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            vp.leftMargin = dp(c, 10);
            r.addView(val, vp);
        }
        if (chevron) {
            ImageView chev = icon(c, R.drawable.ic_chevron_right, 16, FAINT);
            LinearLayout.LayoutParams cp = (LinearLayout.LayoutParams) chev.getLayoutParams();
            cp.leftMargin = dp(c, 6);
            r.addView(chev, cp);
        }
        if (click != null) {
            r.setOnClickListener(click);
            r.setBackground(pressable(c));
        }
        return r;
    }

    static void styleSwitch(Switch s, Context c) {
        StateListDrawable track = new StateListDrawable();
        GradientDrawable on = round(PRIMARY_BG, PILL), off = round(TRACK, PILL);
        on.setSize(dp(c, 44), dp(c, 26));
        off.setSize(dp(c, 44), dp(c, 26));
        track.addState(new int[] {android.R.attr.state_checked}, on);
        track.addState(new int[] {}, off);

        GradientDrawable thumbOn = new GradientDrawable(), thumbOff = new GradientDrawable();
        thumbOn.setShape(GradientDrawable.OVAL);
        thumbOn.setColor(0xffffffff);
        thumbOn.setSize(dp(c, 20), dp(c, 20));
        thumbOff.setShape(GradientDrawable.OVAL);
        thumbOff.setColor(THUMB_OFF);
        thumbOff.setSize(dp(c, 20), dp(c, 20));
        int ins = dp(c, 3);
        StateListDrawable thumb = new StateListDrawable();
        thumb.addState(new int[] {android.R.attr.state_checked}, inset(thumbOn, ins));
        thumb.addState(new int[] {}, inset(thumbOff, ins));

        s.setTrackDrawable(track);
        s.setThumbDrawable(thumb);
        s.setSwitchMinWidth(dp(c, 44));
    }

    /** With room around it. (A Switch shrinks its track to what an InsetDrawable holds, so the thumb would fill it.) */
    private static Drawable inset(Drawable d, int by) {
        LayerDrawable l = new LayerDrawable(new Drawable[] {d});
        l.setLayerInset(0, by, by, by, by);
        return l;
    }

    /** A flat toggle row (optional concise note). */
    static Switch toggleRow(LinearLayout section, String title, String note, boolean on) {
        Context c = section.getContext();
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(c, 12), 0, dp(c, 12));
        Switch s = new Switch(c);
        s.setText(title);
        s.setTextSize(15);
        s.setTypeface(MEDIUM);
        s.setTextColor(TEXT);
        s.setChecked(on);
        s.setMinHeight(dp(c, 32));
        styleSwitch(s, c);
        box.addView(s, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        if (note != null && !note.isEmpty()) {
            TextView n = text(c, note, 12.5f, DIM);
            n.setPadding(0, dp(c, 3), dp(c, 48), 0);
            box.addView(n);
        }
        addRow(section, box);
        return s;
    }

    static void styleSeekBar(SeekBar bar, Context c, int accentColor) {
        int h = dp(c, 5);
        GradientDrawable bg = round(TRACK, PILL);
        ClipDrawable clip = new ClipDrawable(round(accentColor, PILL), Gravity.START, ClipDrawable.HORIZONTAL);
        LayerDrawable ld = new LayerDrawable(new Drawable[] {bg, clip});
        ld.setId(0, android.R.id.background);
        ld.setId(1, android.R.id.progress);
        ld.setLayerHeight(0, h);
        ld.setLayerGravity(0, Gravity.CENTER_VERTICAL);
        ld.setLayerHeight(1, h);
        ld.setLayerGravity(1, Gravity.CENTER_VERTICAL);
        bar.setProgressDrawable(ld);
        bar.setThumb(makeThumb(c, accentColor));
        bar.setThumbOffset(dp(c, 11));
        bar.setSplitTrack(false);
        bar.setPadding(dp(c, 11), dp(c, 12), dp(c, 11), dp(c, 10));
    }

    /** A round slider thumb: white with a ring of the colour. */
    private static Drawable makeThumb(Context c, int color) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(0xffffffff);
        d.setStroke(dp(c, 4), color);
        d.setSize(dp(c, 22), dp(c, 22));
        return d;
    }

    interface IntText {
        String of(int v);
    }

    interface IntSink {
        void take(int v);
    }

    /** A flat slider row with tabular readout. */
    static LinearLayout sliderRow(LinearLayout section, String title, int min, int max, int step, int value,
                                  IntText show, IntSink sink) {
        Context c = section.getContext();
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(c, 13), 0, dp(c, 8));
        LinearLayout head = new LinearLayout(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView ttl = text(c, title, 15, TEXT);
        ttl.setTypeface(MEDIUM);
        head.addView(ttl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView v = tnum(text(c, show.of(value), 14, TEXT));
        v.setTypeface(MEDIUM);
        head.addView(v);
        box.addView(head);

        SeekBar bar = new SeekBar(c);
        styleSeekBar(bar, c, PRIMARY_BG);
        int steps = Math.max(0, (max - min) / step);
        bar.setMax(Math.max(1, steps));
        bar.setEnabled(steps > 0);
        bar.setProgress(steps > 0 ? Math.max(0, Math.min(steps, (value - min) / step)) : 0);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int p, boolean user) {
                if (steps <= 0) return;
                int x = min + p * step;
                v.setText(show.of(x));
                sink.take(x);
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) {}

            @Override
            public void onStopTrackingTouch(SeekBar s) {}
        });
        box.addView(bar);
        addRow(section, box);
        return box;
    }

    static int zoneColor(int zone) {
        return zone == Machines.ZONE_SAFE ? ZONE_GREEN : zone == Machines.ZONE_CAUTION ? ZONE_YELLOW : ZONE_RED;
    }

    static String gb(int mb) {
        return mb % 1024 == 0 ? mb / 1024 + " GB" : String.format(java.util.Locale.US, "%.1f GB", mb / 1024.0);
    }

    /**
     * Minimal zone-coloured memory slider: crisp 3-zone flat track and value coloured by zone
     * ("4 GB / 12 GB"), with no wordy legend or explanatory paragraphs.
     */
    static void memoryRow(LinearLayout section, String title, int value, IntSink sink) {
        Context c = section.getContext();
        final int min = Machines.MIN_RAM_MB, max = Machines.maxRamMb(c), step = 512;
        final int safe = Machines.safeRamMb(c), caution = Machines.cautionRamMb(c);
        final int nominalGb = Machines.nominalRamGb(c);
        final int steps = Math.max(0, (max - min) / step);

        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(c, 13), 0, dp(c, 10));

        LinearLayout head = new LinearLayout(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView ttl = text(c, title, 15, TEXT);
        ttl.setTypeface(MEDIUM);
        head.addView(ttl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        TextView v = tnum(text(c, gb(value), 14, TEXT));
        v.setTypeface(Typeface.DEFAULT_BOLD);
        head.addView(v);
        TextView cap = tnum(text(c, " / " + nominalGb + " GB", 12.5f, FAINT));
        head.addView(cap);
        box.addView(head);

        if (steps == 0) {
            v.setText(gb(min));
            v.setTextColor(ZONE_GREEN);
            addRow(section, box);
            return;
        }

        SeekBar bar = new SeekBar(c);
        float span = Math.max(1, max - min);
        float fSafe = Math.max(0f, Math.min(1f, (safe - min) / span));
        float fCaution = Math.max(fSafe, Math.min(1f, (caution - min) / span));
        bar.setProgressDrawable(new Drawable() {
            final Paint p = new Paint();

            @Override
            public void draw(Canvas cv) {
                Rect b = getBounds();
                float h = dp(c, 5), y = b.centerY() - h / 2, w = b.width(), x0 = b.left;
                float gap = dp(c, 3);
                float[] ends = {fSafe, fCaution, 1f};
                int[] cols = {ZONE_GREEN, ZONE_YELLOW, ZONE_RED};
                float from = 0;
                for (int i = 0; i < 3; i++) {
                    if (ends[i] <= from) continue;
                    float l = x0 + from * w + (from > 0 ? gap * 0.5f : 0f);
                    float r = x0 + ends[i] * w - (ends[i] < 1f ? gap * 0.5f : 0f);
                    if (r > l) {
                        p.setColor((cols[i] & 0x00ffffff) | 0xb0000000);
                        p.setAntiAlias(true);
                        cv.drawRoundRect(l, y, r, y + h, h / 2, h / 2, p);
                    }
                    from = ends[i];
                }
            }

            @Override
            public void setAlpha(int a) {}

            @Override
            public void setColorFilter(ColorFilter f) {}

            @Override
            public int getOpacity() {
                return PixelFormat.TRANSLUCENT;
            }
        });
        bar.setThumbOffset(dp(c, 11));
        bar.setSplitTrack(false);
        bar.setPadding(dp(c, 11), dp(c, 12), dp(c, 11), dp(c, 10));
        bar.setMax(steps);
        bar.setProgress(Math.max(0, Math.min(steps, (value - min) / step)));

        Runnable paint = () -> {
            int x = min + bar.getProgress() * step;
            int col = zoneColor(Machines.ramZone(c, x));
            v.setText(gb(x));
            v.setTextColor(col);
            bar.setThumb(makeThumb(c, col));
        };
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int p, boolean user) {
                paint.run();
                sink.take(min + p * step);
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) {}

            @Override
            public void onStopTrackingTouch(SeekBar s) {}
        });
        paint.run();
        box.addView(bar);
        addRow(section, box);
    }

    /** Flat sharp segmented control row, optionally returning a header readout TextView. */
    static TextView choiceRow(LinearLayout section, String title, String rightText, String[] labels, int selected, IntSink sink) {
        Context c = section.getContext();
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(c, 13), 0, dp(c, 14));

        LinearLayout head = new LinearLayout(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView ttl = text(c, title, 15, TEXT);
        ttl.setTypeface(MEDIUM);
        head.addView(ttl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView rightView = null;
        if (rightText != null) {
            rightView = tnum(text(c, rightText, 13, DIM));
            head.addView(rightView);
        }
        box.addView(head);

        LinearLayout seg = new LinearLayout(c);
        seg.setBackground(round(CARD_ALT, R_BUTTON));
        seg.setPadding(dp(c, 3), dp(c, 3), dp(c, 3), dp(c, 3));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sp.topMargin = dp(c, 10);

        TextView[] items = new TextView[labels.length];
        Runnable[] paintSeg = new Runnable[1];
        final int[] cur = {Math.max(0, Math.min(labels.length - 1, selected))};
        paintSeg[0] = () -> {
            for (int j = 0; j < items.length; j++) {
                boolean on = j == cur[0];
                items[j].setBackground(on ? round(SELECTED, R_SMALL) : rippleRound(CARD_ALT, RIPPLE_LIGHT, R_SMALL));
                items[j].setTextColor(on ? TEXT : DIM);
                items[j].setTypeface(on ? MEDIUM : Typeface.DEFAULT);
            }
        };
        for (int i = 0; i < labels.length; i++) {
            TextView t = text(c, labels[i], 13, DIM);
            t.setGravity(Gravity.CENTER);
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.END);
            t.setPadding(dp(c, 6), dp(c, 9), dp(c, 6), dp(c, 9));
            final int k = i;
            t.setOnClickListener(v -> {
                cur[0] = k;
                paintSeg[0].run();
                sink.take(k);
            });
            items[i] = t;
            seg.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        }
        paintSeg[0].run();
        box.addView(seg, sp);
        addRow(section, box);
        return rightView;
    }

    static LinearLayout choiceRow(LinearLayout section, String title, String[] labels, int selected, IntSink sink) {
        choiceRow(section, title, null, labels, selected, sink);
        return section;
    }

    static EditText field(Context c, String value, String hint) {
        EditText e = new EditText(c);
        e.setText(value);
        e.setHint(hint);
        e.setSingleLine();
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        e.setTextColor(TEXT);
        e.setHintTextColor(FAINT);
        e.setTextSize(15);
        e.setTypeface(MEDIUM);
        e.setBackground(null);
        e.setPadding(0, dp(c, 14), 0, dp(c, 14));
        return e;
    }

    /** A full-width flat sharp action button. */
    static TextView button(Context c, String s, int color, View.OnClickListener click) {
        return button(c, 0, s, color, click);
    }

    /** Text on a fill: the main action's own, dark on a light fill, white on a dark or strong one. */
    static int onColor(int fill) {
        if (fill == PRIMARY_BG) return PRIMARY_FG;
        return Color.luminance(fill) > 0.5f ? 0xff171a26 : 0xffffffff;
    }

    static TextView button(Context c, int iconRes, String s, int color, View.OnClickListener click) {
        int fg = onColor(color);
        int rip = color == PRIMARY_BG || Color.luminance(color) > 0.5f ? RIPPLE_DARK : 0x22ffffff;
        TextView b = text(c, s, 14.5f, fg);
        b.setTypeface(MEDIUM);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(c, 24), dp(c, 15), dp(c, 24), dp(c, 15));
        b.setBackground(rippleRound(color, rip, PILL));
        if (iconRes != 0) setCenteredIconText(c, b, iconRes, s, 17, fg);
        b.setOnClickListener(click);
        return b;
    }

    static void setCenteredIconText(Context c, TextView tv, int iconRes, String label, int sizeDp, int tint) {
        Drawable d = c.getDrawable(iconRes);
        if (d == null) {
            tv.setText(label);
            return;
        }
        d = d.mutate();
        d.setTint(tint);
        int sz = dp(c, sizeDp);
        d.setBounds(0, 0, sz, sz);
        SpannableStringBuilder sb = new SpannableStringBuilder("   ");
        sb.setSpan(new ImageSpan(d, ImageSpan.ALIGN_CENTER), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.append(label);
        tv.setText(sb);
    }

    /** A compact flat sharp action button (zero rounded corners, zero border). */
    static TextView pill(Context c, String s, boolean primary, View.OnClickListener click) {
        return pill(c, 0, s, primary, click);
    }

    static TextView pill(Context c, int iconRes, String s, boolean primary, View.OnClickListener click) {
        int fg = primary ? PRIMARY_FG : TEXT;
        int bg = primary ? PRIMARY_BG : SURFACE;
        int rip = primary ? RIPPLE_DARK : RIPPLE_LIGHT;
        TextView b = text(c, s, 13.5f, fg);
        b.setTypeface(MEDIUM);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(c, iconRes != 0 ? 14 : 18), dp(c, 10), dp(c, 18), dp(c, 10));
        b.setBackground(rippleRound(primary ? bg : CARD_ALT, rip, PILL));
        if (iconRes != 0) setLeadingIcon(c, b, iconRes, 15, fg, 7);
        b.setOnClickListener(click);
        return b;
    }

    static void setLeadingIcon(Context c, TextView tv, int iconRes, int sizeDp, int tint, int padDp) {
        Drawable d = c.getDrawable(iconRes);
        if (d == null) return;
        d = d.mutate();
        d.setTint(tint);
        int sz = dp(c, sizeDp);
        d.setBounds(0, 0, sz, sz);
        tv.setCompoundDrawablesRelative(d, null, null, null);
        tv.setCompoundDrawablePadding(dp(c, padDp));
    }

    /** A rounded 5dp progress bar. */
    static ProgressBar bar(Context c) {
        ProgressBar p = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        p.setMax(1000);
        ClipDrawable clip = new ClipDrawable(round(PRIMARY_BG, PILL), Gravity.START, ClipDrawable.HORIZONTAL);
        LayerDrawable ld = new LayerDrawable(new Drawable[] {round(TRACK, PILL), clip});
        ld.setId(0, android.R.id.background);
        ld.setId(1, android.R.id.progress);
        p.setProgressDrawable(ld);
        p.setIndeterminateTintList(ColorStateList.valueOf(PRIMARY_BG));
        int h = dp(c, 5);
        p.setMinimumHeight(h);
        p.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h));
        return p;
    }

    /**
     * Bespoke dark-safe flat sharp dialog so alerts and confirmations never flash white in Light Mode.
     */
    static Dialog dialog(Activity a, String title, String message,
                         String positiveLabel, int positiveColor, Runnable onPositive,
                         String negativeLabel) {
        Dialog d = new Dialog(a);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(round(CARD_ALT, 24));
        box.setPadding(dp(a, 24), dp(a, 22), dp(a, 24), dp(a, 18));

        if (title != null && !title.isEmpty()) {
            TextView t = text(a, title, 17, TEXT);
            t.setTypeface(Typeface.DEFAULT_BOLD);
            box.addView(t);
        }
        if (message != null && !message.isEmpty()) {
            TextView m = text(a, message, 14, DIM);
            m.setPadding(0, title != null ? dp(a, 10) : 0, 0, 0);
            box.addView(m);
        }

        LinearLayout actions = new LinearLayout(a);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        actions.setPadding(0, dp(a, 20), 0, 0);

        if (negativeLabel != null && !negativeLabel.isEmpty()) {
            TextView neg = text(a, negativeLabel, 14, DIM);
            neg.setTypeface(MEDIUM);
            neg.setPadding(dp(a, 14), dp(a, 10), dp(a, 14), dp(a, 10));
            neg.setBackground(rippleRound(CARD_ALT, RIPPLE_LIGHT, PILL));
            neg.setOnClickListener(v -> d.dismiss());
            actions.addView(neg);
        }

        if (positiveLabel != null && !positiveLabel.isEmpty()) {
            int col = positiveColor == ACCENT || positiveColor == 0 ? PRIMARY_BG : positiveColor;
            boolean lightBg = col == PRIMARY_BG || Color.luminance(col) > 0.5f;
            TextView pos = text(a, positiveLabel, 14, onColor(col));
            pos.setTypeface(MEDIUM);
            pos.setPadding(dp(a, 16), dp(a, 10), dp(a, 16), dp(a, 10));
            pos.setBackground(rippleRound(col, lightBg ? RIPPLE_DARK : RIPPLE_LIGHT, PILL));
            pos.setOnClickListener(v -> {
                d.dismiss();
                if (onPositive != null) onPositive.run();
            });
            LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            pp.leftMargin = dp(a, 8);
            actions.addView(pos, pp);
        }
        box.addView(actions);

        FrameLayout wrap = new FrameLayout(a);
        int pad = dp(a, 24);
        wrap.setPadding(pad, pad, pad, pad);
        wrap.addView(box, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        d.setContentView(wrap);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(android.R.color.transparent);
            int width = Math.min(dp(a, 460), a.getResources().getDisplayMetrics().widthPixels);
            w.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        d.show();
        return d;
    }

    /** "12.3 GB", "870 MB". */
    static String bytes(long b) {
        if (b >= 1L << 30) return String.format(java.util.Locale.US, "%.1f GB", b / (double) (1L << 30));
        if (b >= 1L << 20) return String.format(java.util.Locale.US, "%.0f MB", b / (double) (1L << 20));
        return (b >> 10) + " KB";
    }

    static void spacer(LinearLayout l, int dp) {
        View v = new View(l.getContext());
        l.addView(v, new LinearLayout.LayoutParams(1, dp(l.getContext(), dp)));
    }
}
