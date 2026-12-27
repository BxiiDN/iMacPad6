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
 * here. Two small files on the stopped Mac's disk do it: .AppleSetupDone, which keeps Setup Assistant away, and a launch
 * daemon that makes the account at the next start with macOS's own sysadminctl, and then deletes itself.
 */
final class MacSetup {
    /** What the disk says: the setup is still to do, waits for the next start, was done; or the disk cannot be read. */
    static final int NEEDED = 0, WAITING = 1, DONE = 2, UNREADABLE = 3;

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
        try {
            recover(dir);
            try (Apfs d = Apfs.open(disk(dir))) {
                if (d.exists(DAEMONS + "/" + DAEMON)) return WAITING;
                return d.exists(DB + "/" + DONE_FILE) ? DONE : NEEDED;
            }
        } catch (IOException e) {
            log(c, "look", e);
            return UNREADABLE;
        }
    }

    /** Puts the answers on the disk of a Mac that is off (not running, not suspended). */
    static synchronized void apply(Context c, File dir, Answers a) throws IOException {
        File disk = disk(dir), journal = new File(dir, JOURNAL);
        try {
            undo(c, dir);
            try (Apfs d = Apfs.open(disk)) {
                if (!d.exists(DB) || !d.exists("Library")) throw new TooEarly();
                if (!d.exists(DAEMONS)) d.createFolder("Library", "LaunchDaemons", 0755);
                d.create(DAEMONS, DAEMON, 0644, plist(a).getBytes(StandardCharsets.UTF_8));
                if (!d.exists(DB + "/" + DONE_FILE)) d.create(DB, DONE_FILE, 0644, new byte[0]);
                d.commit(disk, journal);
            }
            log(c, "written", null);
            try (Apfs d = Apfs.open(disk)) { // asks for the language even without the rest; the daemon removes it too
                if (d.exists(DB + "/" + CHOOSER)) {
                    d.remove(DB, CHOOSER);
                    d.commit(disk, journal);
                }
            } catch (IOException e) {
                log(c, "language chooser", e);
            }
        } catch (IOException e) {
            log(c, "write", e);
            throw e;
        }
    }

    /** Takes a setup that waits off the disk again: macOS asks itself then. Nothing when none waits. */
    static synchronized void undo(Context c, File dir) throws IOException {
        recover(dir);
        File disk = disk(dir);
        try (Apfs d = Apfs.open(disk)) {
            if (!d.exists(DAEMONS + "/" + DAEMON)) return;
            d.remove(DAEMONS, DAEMON);
            if (d.exists(DB + "/" + DONE_FILE)) d.remove(DB, DONE_FILE);
            d.commit(disk, new File(dir, JOURNAL));
        }
        log(c, "taken back", null);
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
     * $1 account, $2 full name, $3 password, $4 language, $5 locale, $6 time zone, $7 "1" to log in by itself.
     * It runs as root while the login window comes up. The home gets what sysadminctl leaves out, the preferences that say the
     * first login's pages were seen, and .skipbuddy, which macOS 27 looks for. If no account came of it, Setup Assistant is
     * let back in: a login window nobody can log in at is the one thing that must not be left.
     */
    private static final String SCRIPT =
        "say() { echo \"iMacPad6 setup: $*\" >/dev/console; }\n"
        + "there() { dscl . -read \"/Users/$1\" UniqueID >/dev/null 2>&1; }\n"
        + "say start\n"
        + "i=0; until there root || [ $i -ge 180 ]; do i=$((i+1)); sleep 1; done\n"
        + "H=\"/Users/$1\"; T='/System/Library/User Template/English.lproj'\n"
        + "n=0; until there \"$1\" || [ $n -ge 5 ]; do n=$((n+1))\n"
        + "printf '%s\\n' \"$3\" | sysadminctl -addUser \"$1\" -fullName \"$2\" -password - -home \"$H\" -shell /bin/zsh -admin >/dev/console 2>&1\n"
        + "there \"$1\" || sleep 5; done\n"
        + "if there \"$1\"; then\n"
        + "[ -d \"$H/Library\" ] || ditto --noqtn \"$T\" \"$H\"\n"
        + "P=\"$H/Library/Preferences\"; mkdir -p \"$P\"; touch \"$H/.skipbuddy\"\n"
        + "V=$(sw_vers -productVersion); B=$(sw_vers -buildVersion)\n"
        + "{ echo '<?xml version=\"1.0\" encoding=\"UTF-8\"?><plist version=\"1.0\"><dict>'\n"
        + "for k in Accessibility ActivationLock AppStore AppearanceSetup ApplePaySetup CloudSetup LockdownMode Privacy ScreenTime SetupSequence SiriSetup SyncSetup SyncSetup2 TermsOfAddress TouchIDSetup iCloudLoginForStorageServices; do echo \"<key>DidSee$k</key><true/>\"; done\n"
        + "for k in LastPreLoginTasksPerformedVersion LastSeenAgeRangeSelectionProductVersion LastSeenCloudProductVersion LastSeenDiagnosticsProductVersion; do echo \"<key>$k</key><string>$V</string>\"; done\n"
        + "for k in LastPreLoginTasksPerformedBuild LastSeenBuddyBuildVersion; do echo \"<key>$k</key><string>$B</string>\"; done\n"
        + "echo '<key>MiniBuddyLaunchReason</key><integer>0</integer><key>MiniBuddyShouldLaunchToResumeSetup</key><false/><key>SkipExpressSettingsUpdating</key><true/><key>SkipFirstLoginOptimization</key><true/></dict></plist>'; } >\"$P/com.apple.SetupAssistant.plist\"\n"
        + "for g in \"$P/.GlobalPreferences\" /Library/Preferences/.GlobalPreferences; do defaults write \"$g\" AppleLanguages -array \"$4\"; defaults write \"$g\" AppleLocale \"$5\"; done\n"
        + "chown -R \"$1:staff\" \"$H\"; chmod 700 \"$H\"\n"
        + "[ -e \"/var/db/timezone/zoneinfo/$6\" ] && ln -sfn \"/var/db/timezone/zoneinfo/$6\" /etc/localtime\n"
        + "[ \"$7\" = 1 ] && sysadminctl -autologin set -userName \"$1\" -password \"$3\" >/dev/null 2>&1\n"
        + "say account made\n"
        + "else say no account, Setup Assistant again; rm -f /private/var/db/.AppleSetupDone; fi\n"
        + "rm -f /private/var/db/.RunLanguageChooserToo /Library/LaunchDaemons/" + DAEMON + "\n"
        + "sync; killall loginwindow; say done\n";

    static String plist(Answers a) {
        String language = a.language, locale = a.language.replace('-', '_');
        if (a.region.matches("[A-Z]{2}")) {
            language += "-" + a.region;
            locale += "_" + a.region;
        }
        return daemon("app.imacpad6.setup", "/bin/sh", "-c", SCRIPT, "setup", a.account, a.fullName, a.password, language, locale, a.zone, a.logIn ? "1" : "0");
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
