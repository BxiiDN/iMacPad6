package dev.hayate.android;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * macOS's first setup, answered in the app before the Mac starts: Setup Assistant (its language page is the first) is slow
 * here. The Mac starts once in its single-user mode, and the engine types a script into that shell
 * (android/host/serial_setup.c; {@link #script}): it makes the account with macOS's own directory service, tries its
 * password, and only then leaves .AppleSetupDone, which keeps Setup Assistant away. The Mac then restarts as usual.
 *
 * <p>Nothing waits for a later start: from macOS 13 on a launch daemon put there first goes through Background Task
 * Management, which may not have come up when the login window does, and a login window without an account is a dead end.
 * And only macOS can write its Data volume where that is encrypted.
 */
final class MacSetup {
    /**
     * What the disk says: the setup is still to do, waits for the next start, was done; or the disk cannot be read.
     * LOCKED: it is encrypted, or in another way not for this app to read, so whether the setup was done is not known until macOS itself looks.
     */
    static final int NEEDED = 0, WAITING = 1, DONE = 2, UNREADABLE = 3, LOCKED = 4;

    /** In a Mac's folder: the script for the next start (it goes when that start has read it); and that it was done. */
    static final String SCRIPT_FILE = "setup.sh", DONE_MARK = "setup.done";
    /** What the script's last line can be. */
    static final String OK = "ok", HAD = "done", TAKEN_NAME = "taken", EARLY = "early", NO_DATA = "nodata", FAILED = "failed";

    /** In a Mac's folder, while its disk is written: the old blocks. */
    static final String JOURNAL = "disk.journal";
    /** In the app's files: what the last tries said, for the logs the user shares. Nothing of the account. */
    static final String LOG = "setup.log";

    private static final String DB = "private/var/db", DAEMONS = "Library/LaunchDaemons";
    private static final String DONE_FILE = ".AppleSetupDone", CHOOSER = ".RunLanguageChooserToo", DAEMON = "app.imacpad6.setup.plist";

    /** The answers. */
    static final class Answers {
        String fullName, account, password, language = "en", region = "US", zone = "GMT";
        boolean logIn;
    }

    /** macOS has not started yet as far as making its folders. */
    static final class TooEarly extends IOException {
        TooEarly() {
            super("no folders for it yet");
        }
    }

    private MacSetup() {}

    private static File disk(File dir) {
        return new File(dir, "disk.img");
    }

    /** Takes back a write to the disk that did not finish (the app was killed in the middle). Before anything reads the disk. */
    static synchronized void recover(File dir) throws IOException {
        Apfs.recover(disk(dir), new File(dir, JOURNAL));
    }

    /** What the disk of a Mac that does not run says. Reads it: not for the UI thread. */
    static synchronized int state(Context c, File dir) {
        if (new File(dir, SCRIPT_FILE).exists()) return WAITING;
        if (new File(dir, DONE_MARK).exists()) return DONE;
        try {
            recover(dir);
            try (Apfs d = Apfs.open(disk(dir))) {
                if (d.exists(DAEMONS + "/" + DAEMON)) return WAITING;
                return d.exists(DB + "/" + DONE_FILE) ? DONE : NEEDED;
            }
        } catch (Apfs.Unsupported e) { // macOS itself reads it all the same
            if (!(e instanceof Apfs.Locked)) log(c, "look", e);
            return LOCKED;
        } catch (IOException e) {
            log(c, "look", e);
            return UNREADABLE;
        }
    }

    /** Keeps the answers for the next start of a Mac that is off (not running, not suspended). Its disk is not written. */
    static synchronized void apply(Context c, File dir, Answers a) throws IOException {
        try {
            undo(c, dir);
            File f = new File(dir, SCRIPT_FILE), part = new File(dir, SCRIPT_FILE + ".part");
            try (FileOutputStream o = new FileOutputStream(part)) {
                o.write(script(a).getBytes(StandardCharsets.UTF_8));
                o.getFD().sync();
            }
            if (!part.renameTo(f)) throw new IOException("cannot keep the answers");
            log(c, "for the next start, in single-user mode", null);
        } catch (IOException e) {
            log(c, "write", e);
            throw e;
        }
    }

    /** Takes a setup that waits back, also what an older version of the app wrote on the disk: macOS asks itself then. Nothing when none waits. */
    static synchronized void undo(Context c, File dir) throws IOException {
        new File(dir, SCRIPT_FILE + ".part").delete();
        if (new File(dir, SCRIPT_FILE).delete()) {
            log(c, "taken back", null);
            return;
        }
        recover(dir);
        File disk = disk(dir);
        try (Apfs d = Apfs.open(disk)) {
            if (!d.exists(DAEMONS + "/" + DAEMON)) return;
            d.remove(DAEMONS, DAEMON);
            if (d.exists(DB + "/" + DONE_FILE)) d.remove(DB, DONE_FILE);
            d.commit(disk, new File(dir, JOURNAL));
        } catch (Apfs.Unsupported e) {
            return;
        }
        log(c, "taken back", null);
    }

    /** The user says so, or macOS did: an encrypted disk does not tell. */
    static void markDone(File dir) {
        try {
            new File(dir, DONE_MARK).createNewFile();
        } catch (IOException ignored) { // asked again, then
        }
    }

    static void log(Context c, String what, Exception e) {
        File f = new File(c.getFilesDir(), LOG);
        try (FileOutputStream o = new FileOutputStream(f, f.length() < 32768)) {
            o.write((new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new java.util.Date()) + "  " + what
                + (e != null ? ": " + e : "") + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException ignored) {
        }
    }

    // ---- The answers ----

    private static final List<String> TAKEN = java.util.Arrays.asList("root", "daemon", "nobody", "guest", "shared", "admin", "staff", "wheel", "system", "mysql", "www");

    static boolean goodAccount(String s) {
        return s.matches("[a-z][a-z0-9_-]{0,30}") && !TAKEN.contains(s);
    }

    /** An account name from a full one, as macOS suggests it. */
    static String accountFor(String fullName) {
        String s = java.text.Normalizer.normalize(fullName, java.text.Normalizer.Form.NFD).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "").replaceAll("^[0-9]+", "");
        if (s.length() > 31) s = s.substring(0, 31);
        return s;
    }

    /** What the Mac's keyboard can type at the login window, whatever its layout is set to later. */
    static boolean goodPassword(String s) {
        return s.matches("[!-~]{4,64}");
    }

    /** The languages offered: the tablet's, then Indonesian and English. */
    static List<String> languages(Locale tablet) {
        List<String> l = new ArrayList<>();
        // Simplified and traditional Chinese are two languages to macOS; the others go by their code.
        String t = tablet.getLanguage().equals("zh") ? "zh-" + (tablet.getScript().equals("Hant") || "TW HK MO".contains(tablet.getCountry()) && !tablet.getCountry().isEmpty() ? "Hant" : "Hans")
            : Locale.forLanguageTag(tablet.getLanguage()).toLanguageTag();
        for (String s : new String[] {t, "id", "en"}) if (!l.contains(s) && !s.equals("und")) l.add(s);
        return l;
    }

    static String zone() {
        String z = TimeZone.getDefault().getID();
        return z.matches("[A-Za-z0-9_+/-]{1,60}") ? z : "GMT";
    }

    // ---- What macOS runs ----

    /*
     * $U account, $N full name, $W password, $K what logs it in by itself (for printf; or nothing), $G language, $C locale,
     * $Z time zone; $T: what the engine knows the lines meant for it by. macOS's single-user shell (sh, as root) reads it.
     *
     * macOS mounts the Data volume itself, as launchd's own words for that shell say to. $Q is there while an account is
     * being made, so that what a start that was cut short left is known for its own and made anew; no other account and no
     * other home is ever touched. It goes before .AppleSetupDone comes, the last thing written. If anything fails, all of it
     * is taken back, and macOS asks itself.
     */
    private static final String SINGLE_USER =
        "PATH=/usr/bin:/bin:/usr/sbin:/sbin; export PATH\n"
        + "D=/System/Volumes/Data; B=$D/private/var/db; S=$B/dslocal/nodes/Default/users; H=$D/Users/$U; Q=$B/app.imacpad6.setup\n"
        + "O=/System/Library/LaunchDaemons/com.apple.opendirectoryd.plist; F=$D/Library/LaunchDaemons/" + DAEMON + "\n"
        + "step() { echo; echo \"$T step $*\"; }\n"
        + "end() { cd /; sync; sync; for i in 1 2 3; do echo; echo \"$T result $1\"; sleep 1; done; reboot; sleep 60; reboot -q; sleep 60; }\n"
        + "ds() { dscl . \"$@\" 2>/dev/null; }\n"
        + "u() { ds -create \"/Users/$U\" \"$@\"; }\n"
        // A value into a property list: `defaults` cannot write in this mode.
        + "pl() { [ -s \"$1\" ] || echo '<?xml version=\"1.0\" encoding=\"UTF-8\"?><plist version=\"1.0\"><dict/></plist>' >\"$1\"; plutil -replace \"$2\" \"$3\" \"$4\" \"$1\"; chmod 644 \"$1\"; }\n"
        + "clean() { dseditgroup -o edit -d \"$U\" -t user admin; ds -delete \"/Users/$U\"; rm -rf \"$H\"; [ ! -e \"$S/$U.plist\" ] && rm -f \"$Q\"; }\n"
        + "service() {\n"
        + "launchctl load \"$O\" || launchctl bootstrap system \"$O\"\n"
        + "i=0; until ds -read /Users/root UniqueID; do i=$((i+1)); [ $i -lt 90 ] || return 1; sleep 2; done\n"
        + "}\n"
        + "account() {\n"
        + "step account; : >\"$Q\" && sync || return 1\n"
        + "I=$(ds -list /Users UniqueID | awk 'BEGIN { m = 500 } $2 > m && $2 < 1000 { m = $2 } END { print m + 1 }')\n"
        + "[ \"$I\" -ge 501 ] && u && u UserShell /bin/zsh && u RealName \"$N\" && u UniqueID \"$I\" && u PrimaryGroupID 20 && u NFSHomeDirectory \"/Users/$U\" || return 1\n"
        + "step password; ds -passwd \"/Users/$U\" \"$W\" || return 1\n"
        + "step admin; dseditgroup -o edit -a \"$U\" -t user admin || return 1\n"
        + "step check; ds -authonly \"$U\" \"$W\" && dsmemberutil checkmembership -U \"$U\" -G admin | grep -q 'is a member' && [ -s \"$S/$U.plist\" ]\n"
        + "}\n"
        // The preferences say that the first login's pages were seen; macOS 27 looks for .skipbuddy.
        + "home() {\n"
        + "step home; mkdir -p \"$H\" && for t in Non_localized English.lproj; do ditto --noqtn \"$D/Library/User Template/$t\" \"$H\"; done\n"
        + "P=$H/Library/Preferences; mkdir -p \"$P\" && : >\"$H/.skipbuddy\" || return 1\n"
        + "V=$(sw_vers -productVersion); X=$(sw_vers -buildVersion)\n"
        + "{ echo '<?xml version=\"1.0\" encoding=\"UTF-8\"?><plist version=\"1.0\"><dict>'\n"
        + "for k in Accessibility ActivationLock AppStore AppearanceSetup ApplePaySetup CloudSetup LockdownMode Privacy ScreenTime SetupSequence SiriSetup SyncSetup SyncSetup2 TermsOfAddress TouchIDSetup iCloudLoginForStorageServices; do echo \"<key>DidSee$k</key><true/>\"; done\n"
        + "for k in LastPreLoginTasksPerformedVersion LastSeenAgeRangeSelectionProductVersion LastSeenCloudProductVersion LastSeenDiagnosticsProductVersion; do echo \"<key>$k</key><string>$V</string>\"; done\n"
        + "for k in LastPreLoginTasksPerformedBuild LastSeenBuddyBuildVersion; do echo \"<key>$k</key><string>$X</string>\"; done\n"
        + "echo '<key>MiniBuddyLaunchReason</key><integer>0</integer><key>MiniBuddyShouldLaunchToResumeSetup</key><false/><key>SkipExpressSettingsUpdating</key><true/><key>SkipFirstLoginOptimization</key><true/></dict></plist>'; } >\"$P/com.apple.SetupAssistant.plist\"\n"
        + "for g in \"$P\" \"$D/Library/Preferences\"; do pl \"$g/.GlobalPreferences.plist\" AppleLanguages -json \"[\\\"$G\\\"]\"; pl \"$g/.GlobalPreferences.plist\" AppleLocale -string \"$C\"; done\n"
        // From macOS 14 on, a tap beside a window hides them all, and the page that explains it comes too late here: Finder then says it "is not open anymore".
        + "pl \"$P/com.apple.WindowManager.plist\" EnableStandardClickToShowDesktop -bool false\n"
        + "chown -R \"$U:staff\" \"$H\" && chmod 700 \"$H\" || return 1\n"
        + "[ -e \"/var/db/timezone/zoneinfo/$Z\" ] && ln -sfn \"/var/db/timezone/zoneinfo/$Z\" /etc/localtime\n"
        + "if [ -n \"$K\" ]; then (umask 077; printf \"$K\" >\"$D/private/etc/kcpassword\") && pl \"$D/Library/Preferences/com.apple.loginwindow.plist\" autoLoginUser -string \"$U\"; fi\n"
        + "return 0\n"
        + "}\n"
        + "last() { step finish; rm -f \"$F\" \"$B/" + CHOOSER + "\"; sync; rm -f \"$Q\" && sync && : >\"$B/" + DONE_FILE + "\" && [ -e \"$B/" + DONE_FILE + "\" ]; }\n"
        + "step mount\n"
        + "mount -P 1; /usr/libexec/init_data_protection; mount -P 2\n"
        + "mount | grep -q \" on $D \" || mount -vat nonfs\n"
        + "if ! mount | grep -q \" on $D \"; then end " + NO_DATA + "\n"
        + "elif [ ! -d \"$S\" ] || [ ! -d \"$D/Library\" ] || [ ! -d \"$D/Users\" ]; then end " + EARLY + "\n"
        + "elif [ -e \"$B/" + DONE_FILE + "\" ] && [ ! -e \"$F\" ]; then end " + HAD + "\n"
        + "elif [ ! -e \"$Q\" ] && { [ -e \"$S/$U.plist\" ] || [ -e \"$H\" ]; }; then end " + TAKEN_NAME + "\n"
        + "else rm -f \"$B/" + DONE_FILE + "\"; step service\n"
        + "if ! service; then end " + FAILED + "; fi\n"
        + "[ -e \"$Q\" ] && clean\n"
        + "if account && home && last; then end " + OK + "; else step undo; rm -f \"$B/" + DONE_FILE + "\" \"$D/private/etc/kcpassword\"; plutil -remove autoLoginUser \"$D/Library/Preferences/com.apple.loginwindow.plist\"; clean; end " + FAILED + "; fi; fi\n";

    static String script(Answers a) {
        String language = a.language, locale = a.language.replace('-', '_');
        if (a.region.matches("[A-Z]{2}")) {
            language += "-" + a.region;
            locale += "_" + a.region;
        }
        return "U=" + quoted(a.account) + "\nN=" + quoted(a.fullName) + "\nW=" + quoted(a.password) + "\nK=" + quoted(a.logIn ? logInBytes(a.password) : "")
            + "\nG=" + quoted(language) + "\nC=" + quoted(locale) + "\nZ=" + quoted(a.zone) + "\n" + SINGLE_USER;
    }

    /** /etc/kcpassword, which macOS logs in by itself with, as printf's octal: the password and at least one 0 to 12 bytes, over a fixed key. */
    static String logInBytes(String password) {
        int[] key = {0x7d, 0x89, 0x52, 0x23, 0xd2, 0xbc, 0xdd, 0xea, 0xa3, 0xb9, 0x1f};
        byte[] p = java.util.Arrays.copyOf(password.getBytes(StandardCharsets.UTF_8), (password.length() / 12 + 1) * 12);
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < p.length; i++) s.append(String.format(Locale.ROOT, "\\%03o", (p[i] ^ key[i % key.length]) & 255));
        return s.toString();
    }

    private static String quoted(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    /** A launch daemon's file: that command, as root, when macOS starts. */
    static String daemon(String label, String... command) {
        StringBuilder s = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
            + "<!DOCTYPE plist PUBLIC \"-//Apple//DTD PLIST 1.0//EN\" \"http://www.apple.com/DTDs/PropertyList-1.0.dtd\">\n"
            + "<plist version=\"1.0\"><dict><key>Label</key><string>" + label + "</string><key>RunAtLoad</key><true/>"
            + "<key>EnvironmentVariables</key><dict><key>PATH</key><string>/usr/bin:/bin:/usr/sbin:/sbin</string></dict><key>ProgramArguments</key><array>");
        for (String p : command)
            s.append("<string>").append(p.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")).append("</string>");
        return s.append("</array></dict></plist>\n").toString();
    }
}
