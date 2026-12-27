package dev.hayate.android;

import android.content.Context;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.IntConsumer;

/**
 * Makes a stopped Mac's disk bigger. The recovery partition, last on the disk, goes to the new end, so that macOS's own
 * partition has the new room behind it; at the next start macOS grows its container into it (a launch daemon that runs
 * diskutil once and deletes itself).
 *
 * <p>The idea, and that macOS takes it, are iDream's (JacobSalih/iDream, ios/Henge/Machines.swift, GPL-3.0-or-later). The
 * order here is another one, for an app Android may kill at any moment: until the main partition table changes, all that is
 * written lies past the old end of the disk, and that one change goes through the journal {@link Apfs#recover} knows. So the
 * disk is always the old one or the new one, whole. The old recovery partition is wiped only after that.
 */
final class DiskGrow {
    static final long GB = 1L << 30;
    /** What the tablet keeps free at least: a disk that finds no room under it loses what macOS writes. */
    static final long KEEP_FREE = 10 * GB;
    static final int STEP_GB = 8, MAX_GB = 512;
    /** What macOS runs, for whoever has to do it by hand. */
    static final String COMMAND = "sudo diskutil apfs resizeContainer disk0s2 0";

    static final String DAEMON = "app.imacpad6.grow.plist";
    /** Held while a disk is made bigger; and there while that has not come to its end. */
    private static final String LOCK = "disk.lock", UNDER_WAY = "disk.growing";
    /** What this process is at: a look at the lock file from here would let go of the lock (POSIX locks are the process's). */
    private static volatile File here;
    private static final int BLOCK = 4096, CHUNK = 4 << 20;
    private static final long ALIGN = 1 << 20;
    private static final byte[] RECOVERY = {0x72, 0x76, 0x63, 0x52, 0, 0x79, (byte) 0xaa, 0x11, (byte) 0xaa, 0x11, 0, 0x30, 0x65, 0x43, (byte) 0xec, (byte) 0xac};

    /** The disk is not laid out as expected, or something else stands in the way; nothing was changed. The text is for the user. */
    static final class Refused extends IOException {
        Refused(String why) {
            super(why);
        }
    }

    private DiskGrow() {}

    /** The biggest size to offer, in GB: this one where there is no room for more. */
    static int most(long diskBytes, long freeBytes) {
        int now = (int) (diskBytes / GB);
        long more = (freeBytes - KEEP_FREE - 6 * GB) / GB / STEP_GB * STEP_GB; // 6: the recovery partition's copy
        return more <= 0 ? now : (int) Math.max(now, Math.min(now + more, now + (MAX_GB - now) / STEP_GB * STEP_GB));
    }

    /** Whether a disk is being made bigger right now, in this process or the other one. */
    static boolean busy(File dir) {
        File now = here;
        if (now != null) return now.equals(dir);
        File f = new File(dir, LOCK);
        if (!f.exists()) return false;
        try (RandomAccessFile r = new RandomAccessFile(f, "rw"); FileLock l = r.getChannel().tryLock()) {
            return l == null;
        } catch (OverlappingFileLockException e) {
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * To {@code gb}, for a Mac that is off; {@code percent} hears how far it is. True when macOS will take the room by
     * itself at the next start, false when {@link #COMMAND} has to be typed.
     */
    static boolean run(Context c, File dir, int gb, IntConsumer percent) throws IOException {
        synchronized (DiskGrow.class) {
            if (here != null) throw new Refused("a disk is being made bigger already");
            here = dir;
        }
        try {
            return locked(c, dir, gb, percent);
        } finally {
            here = null;
        }
    }

    private static boolean locked(Context c, File dir, int gb, IntConsumer percent) throws IOException {
        File disk = new File(dir, "disk.img"), journal = new File(dir, MacSetup.JOURNAL), underWay = new File(dir, UNDER_WAY);
        try (RandomAccessFile r = new RandomAccessFile(new File(dir, LOCK), "rw"); FileLock l = r.getChannel().tryLock()) {
            if (l == null) throw new Refused("the disk is in use");
            if (dir.equals(Machines.running(c))) throw new Refused("the Mac is running");
            if (new File(dir, Machines.STATE).exists()) throw new Refused("the Mac is suspended");
            settle(disk, journal, underWay);
            if (gb > most(disk.length(), dir.getUsableSpace())) throw new Refused("too little free storage");
            try {
                underWay.createNewFile();
                grow(disk, journal, gb * GB, percent, -1);
                underWay.delete();
            } catch (IOException e) {
                MacSetup.log(c, "disk to " + gb + " GB", e);
                settle(disk, journal, underWay);
                throw e;
            }
            MacSetup.log(c, "disk to " + gb + " GB", null);
            try {
                daemon(disk, journal);
                return true;
            } catch (IOException e) {
                MacSetup.log(c, "disk daemon", e);
                return false;
            }
        }
    }

    /** Before a Mac starts: puts right what was cut short. Throws while its disk is being made bigger. */
    static void recover(File dir) throws IOException {
        if (busy(dir)) throw new Refused("its disk is being made bigger");
        settle(new File(dir, "disk.img"), new File(dir, MacSetup.JOURNAL), new File(dir, UNDER_WAY));
    }

    /** The journal's part, and the file back to the size its partition table has: what a try cut short left behind it goes. */
    static void settle(File disk, File journal, File underWay) throws IOException {
        synchronized (MacSetup.class) {
            Apfs.recover(disk, journal);
            if (!underWay.exists()) return;
            try (RandomAccessFile f = new RandomAccessFile(disk, "rw")) {
                Table t = read(f);
                long end = (t.other + 1) * t.sector;
                if (end < f.length() && t.lastUsable < t.other && header(f, t.sector, t.other) != null) f.setLength(end);
                f.getFD().sync();
            }
            underWay.delete();
        }
    }

    // ---- The partition table ----

    private static final class Table {
        int sector, headerBytes, n, size;
        byte[] header, entries;
        long other, entriesAt, lastUsable;

        long first(int i) {
            return u64(entries, i * size + 32);
        }

        long last(int i) {
            return u64(entries, i * size + 40);
        }

        boolean used(int i) {
            for (int k = 0; k < 16; k++) if (entries[i * size + k] != 0) return true;
            return false;
        }
    }

    private static Table read(RandomAccessFile f) throws IOException {
        for (int sector : new int[] {512, 4096}) {
            Table t = header(f, sector, 1);
            if (t == null) continue;
            if (t.entriesAt < 2 || t.entriesAt * sector + t.entries.length > 1 << 20) throw new Refused("partition table");
            return t;
        }
        throw new Refused("no sound partition table");
    }

    /** The table whose header is at that sector, or null: none there, or a checksum is wrong. */
    private static Table header(RandomAccessFile f, int sector, long at) throws IOException {
        byte[] h = new byte[sector];
        if (at < 1 || (at + 1) * sector > f.length()) return null;
        f.seek(at * sector);
        f.readFully(h);
        if (!new String(h, 0, 8, StandardCharsets.US_ASCII).equals("EFI PART")) return null;
        Table t = new Table();
        t.sector = sector;
        t.header = h;
        t.headerBytes = (int) u32(h, 12);
        t.other = u64(h, 32);
        t.lastUsable = u64(h, 48);
        t.entriesAt = u64(h, 72);
        t.n = (int) u32(h, 80);
        t.size = (int) u32(h, 84);
        if (t.headerBytes < 92 || t.headerBytes > 512 || u64(h, 24) != at) return null;
        if (t.n < 1 || t.n > 1024 || t.size < 128 || t.size > 1024 || t.size % 8 != 0) return null;
        byte[] plain = Arrays.copyOf(h, t.headerBytes);
        p32(plain, 16, 0);
        if (crc(plain) != u32(h, 16)) return null;
        t.entries = new byte[t.n * t.size];
        if (t.entriesAt < 0 || t.entriesAt > f.length() / sector || t.entriesAt * sector + t.entries.length > f.length()) return null;
        f.seek(t.entriesAt * sector);
        f.readFully(t.entries);
        return crc(t.entries) == u32(h, 88) ? t : null;
    }

    /**
     * @param stop for the tests: gives up (as if killed) at that step, -1: never
     */
    static void grow(File disk, File journal, long bytes, IntConsumer percent, int stop) throws IOException {
        try (RandomAccessFile f = new RandomAccessFile(disk, "rw")) {
            Table t = read(f);
            int s = t.sector;
            long oldEnd = (t.other + 1) * s; // the disk's size as its table has it: a try cut short left the file longer
            if (bytes % ALIGN != 0 || bytes <= oldEnd) throw new Refused("not bigger");
            if (f.length() < oldEnd || header(f, s, t.other) == null) throw new Refused("the partition table's copy");
            int last = -1, before = -1;
            for (int i = 0; i < t.n; i++) {
                if (!t.used(i)) continue;
                if (t.first(i) < 1 || t.last(i) < t.first(i) || t.last(i) > t.lastUsable || t.lastUsable >= t.other) throw new Refused("a partition's place");
                if (last < 0 || t.first(i) > t.first(last)) last = i;
            }
            for (int i = 0; i < t.n; i++) if (i != last && t.used(i)) {
                if (t.last(i) >= t.first(last)) throw new Refused("partitions overlap");
                if (before < 0 || t.first(i) > t.first(before)) before = i;
            }
            if (last < 0) throw new Refused("no partitions");
            boolean moves = type(t, last, RECOVERY);
            if (!type(t, moves ? before : last, Apfs.APFS_PARTITION)) throw new Refused("macOS's partition is not where it is expected");

            long entrySectors = (t.entries.length + s - 1) / s, alt = bytes / s - 1, altEntries = alt - entrySectors, usable = altEntries - 1;
            long from = t.first(last) * s, count = (t.last(last) - t.first(last) + 1) * s;
            long to = ((usable + 1) * s - count) / ALIGN * ALIGN;
            if (moves && to < oldEnd) throw new Refused("too little more: the recovery partition needs " + (count / GB + 1) + " GB");

            // Past the old end: of no meaning to anyone until the table names it. First back to the old size, for clean ground.
            f.setLength(oldEnd);
            f.setLength(bytes);
            step(stop, 0);
            if (moves) copy(f, from, to, count, percent, stop);
            byte[] entries = t.entries.clone();
            if (moves) {
                p64(entries, last * t.size + 32, to / s);
                p64(entries, last * t.size + 40, (to + count) / s - 1);
            }
            byte[] main = t.header.clone();
            p64(main, 32, alt);
            p64(main, 48, usable);
            p32(main, 88, crc(entries));
            seal(main, t.headerBytes);
            byte[] copy = main.clone();
            p64(copy, 24, alt);
            p64(copy, 32, 1);
            p64(copy, 72, altEntries);
            seal(copy, t.headerBytes);
            f.seek(altEntries * s);
            f.write(entries);
            f.seek(alt * s);
            f.write(copy);
            f.getFD().sync();
            step(stop, 2);

            // The one change to the old disk, with the journal.
            byte[] head = new byte[(int) ((t.entriesAt * s + entries.length + BLOCK - 1) / BLOCK * BLOCK)];
            f.seek(0);
            f.readFully(head);
            Map<Long, byte[]> old = blocks(head);
            if (head[446 + 4] == (byte) 0xee && head[510] == 0x55) p32(head, 446 + 12, Math.min(bytes / s - 1, 0xffffffffL)); // the protective MBR
            System.arraycopy(main, 0, head, s, s);
            System.arraycopy(entries, 0, head, (int) t.entriesAt * s, entries.length);
            Map<Long, byte[]> now = blocks(head);
            now.entrySet().removeIf(e -> Arrays.equals(e.getValue(), old.get(e.getKey())));
            old.keySet().retainAll(now.keySet());
            synchronized (MacSetup.class) { // MacSetup.recover elsewhere in the app must not take the journal for a lost one
                Apfs.keep(journal, f.length(), old);
                step(stop, 3);
                try {
                    int done = 0;
                    for (Map.Entry<Long, byte[]> e : now.entrySet()) {
                        f.seek(e.getKey());
                        f.write(e.getValue());
                        if (done++ == 0) step(stop, 4);
                    }
                    f.getFD().sync();
                    step(stop, 5);
                    Table look = read(f), other = header(f, s, alt);
                    if (look.other != alt || other == null || !Arrays.equals(look.entries, entries) || !Arrays.equals(other.entries, entries))
                        throw new IOException("read back differs");
                } catch (Killed e) {
                    throw e;
                } catch (IOException e) {
                    Apfs.recover(disk, journal);
                    throw e;
                }
                if (!journal.delete()) throw new IOException("the journal stays");
            }
            step(stop, 6);

            // Stale now, and inside the room macOS's container is about to take: the old copy's first part, the old table's copy.
            if (moves) {
                f.seek(from);
                byte[] zero = new byte[CHUNK];
                for (long k = 0; k < Math.min(count, 64L << 20); k += CHUNK) f.write(zero, 0, (int) Math.min(CHUNK, count - k));
            }
            f.seek(t.other * s);
            f.write(new byte[s]);
            f.getFD().sync();
        }
        percent.accept(100);
    }

    /** Copies, leaving holes where there is nothing but zeros, then reads all of it again. */
    private static void copy(RandomAccessFile f, long from, long to, long count, IntConsumer percent, int stop) throws IOException {
        byte[] a = new byte[CHUNK], b = new byte[CHUNK], zero = new byte[CHUNK];
        for (int pass = 0; pass < 2; pass++) {
            for (long k = 0; k < count; k += CHUNK) {
                int n = (int) Math.min(CHUNK, count - k);
                f.seek(from + k);
                f.readFully(a, 0, n);
                if (pass == 1) {
                    f.seek(to + k);
                    f.readFully(b, 0, n);
                    if (!Arrays.equals(a, 0, n, b, 0, n)) throw new IOException("the recovery partition's copy differs");
                } else if (!Arrays.equals(a, 0, n, zero, 0, n)) {
                    f.seek(to + k);
                    f.write(a, 0, n);
                }
                percent.accept((int) ((pass * 50) + k * 49 / count));
                if (pass == 0 && k >= count / 2) step(stop, 1);
            }
            f.getFD().sync();
        }
    }

    /** What the tests throw for a process killed at a step. */
    static final class Killed extends IOException {}

    private static void step(int stop, int here) throws Killed {
        if (stop == here) throw new Killed();
    }

    private static boolean type(Table t, int i, byte[] guid) {
        return i >= 0 && Arrays.equals(t.entries, i * t.size, i * t.size + 16, guid, 0, 16);
    }

    private static Map<Long, byte[]> blocks(byte[] b) {
        Map<Long, byte[]> m = new TreeMap<>();
        for (int k = 0; k < b.length; k += BLOCK) m.put((long) k, Arrays.copyOfRange(b, k, k + BLOCK));
        return m;
    }

    private static void seal(byte[] header, int bytes) {
        p32(header, 16, 0);
        p32(header, 16, crc(Arrays.copyOf(header, bytes)));
    }

    private static long crc(byte[] b) {
        java.util.zip.CRC32 c = new java.util.zip.CRC32();
        c.update(b);
        return c.getValue();
    }

    private static ByteBuffer le(byte[] b) {
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static long u32(byte[] b, int at) {
        return le(b).getInt(at) & 0xffffffffL;
    }

    private static long u64(byte[] b, int at) {
        return le(b).getLong(at);
    }

    private static void p32(byte[] b, int at, long v) {
        le(b).putInt(at, (int) v);
    }

    private static void p64(byte[] b, int at, long v) {
        le(b).putLong(at, v);
    }

    // ---- macOS's part ----

    /** Runs once as root while macOS starts; what it did goes to the serial log. The container's partition is asked for, not assumed. */
    static final String SCRIPT =
        "say() { echo \"iMacPad6 disk: $*\" >/dev/console; }\n"
        + "n=0; while [ $n -lt 10 ]; do n=$((n+1))\n"
        + "S=$(diskutil info / | awk '/APFS Physical Store/ {print $NF; exit}'); S=${S:-disk0s2}\n"
        + "say \"try $n: $S\"; if diskutil apfs resizeContainer \"$S\" 0 >/dev/console 2>&1; then say done; break; fi\n"
        + "sleep 10; done\n"
        + "rm -f /Library/LaunchDaemons/" + DAEMON + "\n";

    private static void daemon(File disk, File journal) throws IOException {
        synchronized (MacSetup.class) {
            try (Apfs d = Apfs.open(disk)) {
                if (d.exists("Library/LaunchDaemons/" + DAEMON)) return; // of a time before: it takes all the room there is
                if (!d.exists("Library")) throw new MacSetup.TooEarly();
                if (!d.exists("Library/LaunchDaemons")) d.createFolder("Library", "LaunchDaemons", 0755);
                d.create("Library/LaunchDaemons", DAEMON, 0644, MacSetup.daemon("app.imacpad6.grow", "/bin/sh", "-c", SCRIPT).getBytes(StandardCharsets.UTF_8));
                d.commit(disk, journal);
            }
        }
    }
}
