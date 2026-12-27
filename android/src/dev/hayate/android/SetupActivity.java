package dev.hayate.android;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Locale;

/** macOS's first setup before the Mac starts: the account, the language and the time zone, put on its disk (MacSetup). */
public final class SetupActivity extends Activity {
    private Machines.Mac mac;
    private Ui.Page page;
    private final MacSetup.Answers answers = new MacSetup.Answers();
    private EditText fullName, account, password, again;
    /** The account name follows the full name until it is typed itself. */
    private boolean accountTyped, filling;
    private TextView error, go;
    private boolean working;
    /** Its disk is encrypted: macOS itself writes the setup, in a start of its own. */
    private boolean locked;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        String dir = getIntent().getStringExtra("dir");
        if (dir == null) {
            finish();
            return;
        }
        mac = Machines.load(this, new File(dir));
        page = new Ui.Page(this, getString(R.string.setup_title), mac.name, Ui.NAV_NONE).twoColumns();
        look();
    }

    @Override
    protected void onResume() {
        super.onResume();
        Ui.styleWindow(this, Ui.PAGE);
    }

    /** What the disk says decides what this page is. */
    private void look() {
        clear();
        String wait = blocked();
        if (wait != null) {
            say(getString(R.string.setup_not_now), wait, Ui.WARN);
            return;
        }
        if (mac.suspended()) {
            say(getString(R.string.setup_suspended), getString(R.string.setup_suspended_body), Ui.WARN);
            page.column.addView(Ui.button(this, R.drawable.ic_suspend, getString(R.string.settings_discard_suspended), Ui.BAD_SOFT, v ->
                Ui.dialog(this, getString(R.string.dialog_discard_suspended_title), getString(R.string.dialog_discard_suspended_message),
                    getString(R.string.dialog_discard), Ui.BAD, () -> {
                        Machines.discardSuspended(mac.dir);
                        look();
                    }, getString(R.string.dialog_cancel))), wide());
            return;
        }
        say(getString(R.string.setup_looking), null, Ui.DIM);
        run(() -> MacSetup.state(getApplicationContext(), mac.dir), state -> {
            clear();
            locked = state == MacSetup.LOCKED;
            if (state == MacSetup.NEEDED || locked) form();
            else if (state == MacSetup.WAITING) ready();
            else if (state == MacSetup.DONE) say(getString(R.string.setup_done_before), getString(R.string.setup_done_before_body), Ui.GOOD);
            else cannot(getString(R.string.setup_unreadable));
        });
    }

    private void clear() {
        page.column.removeAllViews();
        page.side.removeAllViews();
        error = null;
    }

    /** Why the disk must be left alone now, or null. */
    private String blocked() {
        File running = Machines.running(this), installing = Machines.installing(this);
        if (running != null && running.getAbsolutePath().equals(mac.dir.getAbsolutePath())) return getString(R.string.setup_shut_down);
        if (installing != null && installing.getAbsolutePath().equals(mac.dir.getAbsolutePath())) return getString(R.string.ipad_wait_install);
        if (mac.problem(this) != null) return getString(R.string.home_cannot_start, mac.problem(this));
        return null;
    }

    private interface Work<T> {
        T run() throws IOException;
    }

    private interface Then<T> {
        void run(T t);
    }

    private <T> void run(Work<T> work, Then<T> then) {
        // A Mac that has stopped leaves its process: nothing may have the disk open while it is written.
        if (Machines.running(this) == null && Machines.installing(this) == null) Machines.endIdleVm(this);
        new Thread(() -> {
            T t = null;
            try {
                t = work.run();
            } catch (IOException | RuntimeException e) {
                IOException why = e instanceof IOException ? (IOException) e : new IOException(e);
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) failed(why);
                });
                return;
            }
            T got = t;
            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed()) then.run(got);
            });
        }, "imacpad6-setup").start();
    }

    private void say(String title, String body, int color) {
        LinearLayout c = Ui.card(this);
        TextView t = Ui.text(this, title, 17, color);
        t.setTypeface(Ui.medium());
        t.setPadding(0, Ui.dp(this, 16), 0, body == null ? Ui.dp(this, 16) : 0);
        c.addView(t);
        if (body != null) {
            TextView b = Ui.text(this, body, 14, Ui.TEXT);
            b.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 16));
            c.addView(b);
        }
        Ui.spacer(page.column, 14);
        page.column.addView(c);
        Ui.spacer(page.column, 14);
    }

    private static LinearLayout.LayoutParams wide() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private TextView startButton(int color) {
        return Ui.button(this, R.drawable.ic_play, getString(R.string.home_start), color, v -> {
            startActivity(new Intent(this, MainActivity.class).putExtra("dir", mac.dir.getAbsolutePath()));
            finish();
        });
    }

    // ---- The form ----

    private EditText field(LinearLayout card, int label, String value, int type, int max) {
        EditText e = Ui.field(this, value, getString(label));
        e.setInputType(InputType.TYPE_CLASS_TEXT | type);
        e.setTypeface(Ui.medium()); // a password's type sets its own
        e.setFilters(new InputFilter[] {new InputFilter.LengthFilter(max)});
        e.setContentDescription(getString(label));
        // Its label stays when something is typed.
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        TextView t = Ui.text(this, getString(label), 12.5f, Ui.DIM);
        t.setPadding(0, Ui.dp(this, 12), 0, 0);
        l.addView(t);
        e.setHint(null);
        e.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 12));
        l.addView(e, wide());
        Ui.addRow(card, l);
        return e;
    }

    private void form() {
        LinearLayout col = page.column;
        col.addView(Ui.heading(this, getString(R.string.setup_section_account)));
        LinearLayout c = Ui.card(this);
        fullName = field(c, R.string.setup_full_name, "", InputType.TYPE_TEXT_VARIATION_PERSON_NAME | InputType.TYPE_TEXT_FLAG_CAP_WORDS, 60);
        account = field(c, R.string.setup_account, "", InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, 31);
        int secret = InputType.TYPE_TEXT_VARIATION_PASSWORD;
        password = field(c, R.string.setup_password, "", secret, 64);
        again = field(c, R.string.setup_password_again, "", secret, 64);
        col.addView(c);
        TextView note = Ui.text(this, getString(R.string.setup_account_note), 13, Ui.DIM);
        note.setPadding(Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6), 0);
        col.addView(note);
        fullName.addTextChangedListener(new Changed(() -> {
            if (accountTyped) return;
            filling = true;
            account.setText(MacSetup.accountFor(fullName.getText().toString()));
            filling = false;
        }));
        account.addTextChangedListener(new Changed(() -> {
            if (!filling) accountTyped = account.length() > 0;
        }));

        col = page.side;
        col.addView(Ui.heading(this, getString(R.string.setup_section_region)));
        LinearLayout r = Ui.card(this);
        Locale tablet = getResources().getConfiguration().getLocales().get(0);
        List<String> languages = MacSetup.languages(tablet);
        String[] names = new String[languages.size()];
        for (int i = 0; i < names.length; i++) {
            Locale l = Locale.forLanguageTag(languages.get(i));
            String n = l.getDisplayLanguage(l);
            names[i] = n.isEmpty() ? languages.get(i) : n.substring(0, 1).toUpperCase(l) + n.substring(1);
        }
        answers.language = languages.get(0);
        Ui.choiceRow(r, getString(R.string.setup_language), names, 0, i -> answers.language = languages.get(i));
        answers.region = tablet.getCountry().matches("[A-Z]{2}") ? tablet.getCountry() : "";
        answers.zone = MacSetup.zone();
        Ui.addRow(r, Ui.row(this, getString(R.string.setup_zone), answers.zone, Ui.TEXT, null));
        answers.logIn = true;
        Switch in = Ui.toggleRow(r, getString(R.string.setup_log_in), getString(R.string.setup_log_in_note), true);
        in.setOnCheckedChangeListener((b, on) -> answers.logIn = on);
        col.addView(r);

        col.addView(Ui.heading(this, getString(R.string.setup_section_what)));
        LinearLayout w = Ui.card(this);
        TextView t = Ui.text(this, getString(locked ? R.string.setup_what_locked : R.string.setup_what), 13.5f, Ui.TEXT);
        t.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 6));
        w.addView(t);
        TextView u = Ui.text(this, getString(locked ? R.string.setup_untested_locked : R.string.setup_untested), 13.5f, Ui.WARN);
        u.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 14));
        w.addView(u);
        col.addView(w);

        error = Ui.text(this, "", 13.5f, Ui.BAD);
        error.setPadding(Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6), 0);
        error.setVisibility(android.view.View.GONE);
        col.addView(error);
        Ui.spacer(col, 14);
        go = Ui.button(this, R.drawable.ic_check, getString(R.string.setup_go), Ui.PRIMARY_BG, v -> apply());
        col.addView(go, wide());
        if (!locked) return;
        Ui.spacer(col, 10);
        TextView had = Ui.button(this, R.drawable.ic_check, getString(R.string.setup_had), Ui.CARD_ALT, v -> {
            if (working) return;
            MacSetup.markDone(mac.dir);
            finish();
        });
        had.setTextColor(Ui.TEXT);
        col.addView(had, wide());
    }

    private static final class Changed implements TextWatcher {
        private final Runnable then;

        Changed(Runnable then) {
            this.then = then;
        }

        @Override
        public void beforeTextChanged(CharSequence s, int a, int b, int c) {}

        @Override
        public void onTextChanged(CharSequence s, int a, int b, int c) {}

        @Override
        public void afterTextChanged(Editable e) {
            then.run();
        }
    }

    private void apply() {
        if (working) return;
        answers.fullName = fullName.getText().toString().replaceAll("\\p{Cntrl}", " ").trim();
        answers.account = account.getText().toString().trim();
        answers.password = password.getText().toString();
        String wrong = answers.fullName.isEmpty() ? getString(R.string.setup_wrong_name)
            : !MacSetup.goodAccount(answers.account) ? getString(R.string.setup_wrong_account)
            : !MacSetup.goodPassword(answers.password) ? getString(R.string.setup_wrong_password)
            : !answers.password.equals(again.getText().toString()) ? getString(R.string.setup_wrong_again)
            : blocked() != null ? blocked() : mac.suspended() ? getString(R.string.setup_suspended) : null;
        if (wrong != null) {
            wrong(wrong);
            return;
        }
        error.setVisibility(android.view.View.GONE);
        busy(true);
        run(() -> {
            MacSetup.apply(getApplicationContext(), mac.dir, answers);
            return null;
        }, x -> {
            busy(false);
            clear();
            ready();
        });
    }

    private void busy(boolean on) {
        working = on;
        if (go != null) {
            go.setEnabled(!on);
            go.setAlpha(on ? 0.5f : 1f);
        }
    }

    private void wrong(String why) {
        error.setText(why);
        error.setVisibility(android.view.View.VISIBLE);
        error.announceForAccessibility(why);
    }

    private void failed(IOException e) {
        busy(false);
        if (e instanceof MacSetup.Taken && error != null) {
            wrong(getString(R.string.setup_taken));
            return;
        }
        clear();
        cannot(getString(e instanceof MacSetup.TooEarly ? R.string.setup_too_early : R.string.setup_failed));
    }

    // ---- What came of it ----

    private void ready() {
        say(getString(R.string.setup_ready), getString(new File(mac.dir, MacSetup.SCRIPT_FILE).exists() ? R.string.setup_ready_body_locked : R.string.setup_ready_body), Ui.GOOD);
        page.column.addView(startButton(Ui.PRIMARY_BG), wide());
        Ui.spacer(page.column, 10);
        TextView back = Ui.button(this, R.drawable.ic_refresh, getString(R.string.setup_change), Ui.CARD_ALT, v -> {
            if (working) return;
            if (blocked() != null || mac.suspended()) {
                look();
                return;
            }
            busy(true);
            run(() -> {
                MacSetup.undo(getApplicationContext(), mac.dir);
                return null;
            }, x -> {
                busy(false);
                look();
            });
        });
        back.setTextColor(Ui.TEXT);
        page.column.addView(back, wide());
    }

    /** Nothing was changed: why, the logs to share, and the usual way. */
    private void cannot(String why) {
        say(getString(R.string.setup_cannot), why, Ui.BAD);
        TextView logs = Ui.button(this, R.drawable.ic_share, getString(R.string.logs_share), Ui.CARD_ALT,
            v -> LogShare.share(this, MacSetup.LOG, "hayate-err.log", "hayate-serial.log"));
        logs.setTextColor(Ui.TEXT);
        page.column.addView(logs, wide());
        Ui.spacer(page.column, 10);
        TextView start = startButton(Ui.CARD_ALT);
        start.setTextColor(Ui.TEXT);
        page.column.addView(start, wide());
    }
}
