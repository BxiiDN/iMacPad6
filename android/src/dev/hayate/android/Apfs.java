package dev.hayate.android;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.Deflater;

/**
 * Puts a few small files on a stopped Mac's Data volume, and takes them off again. Android cannot mount APFS, and this is
 * all of it the app needs (Apple's "Apple File System Reference" has the format).
 *
 * <p>The files' contents go into the file system's own tree, as macOS stores small files (com.apple.decmpfs), so the only
 * blocks written are of metadata: the nodes the records go in, and when one is full, a new node with its entries in the
 * object map and the space manager. They are changed where they are, in the newest checkpoint. Nothing is written until
 * {@link #commit}, which first keeps the old blocks in a journal: a write that did not finish is taken back by
 * {@link #recover}. Anything not understood (encryption, snapshots, a tree of another kind) is refused, with nothing written.
 */
final class Apfs implements Closeable {
    /** The disk is not as this class knows it; the message is for the log. */
    static class Unsupported extends IOException {
        Unsupported(String why) {
            super(why);
        }
    }

    /** The volume is there, encrypted: only macOS, running, can read it. */
    static final class Locked extends Unsupported {
        Locked(String why) {
            super(why);
        }
    }

    private static final int BS = 4096;
    private static final long OID = 0x0fffffffffffffffL;
    private static final int INODE = 3, XATTR = 4, DREC = 9;
    private static final int ROOT_DIR = 2;
    /** Volume roles: the user's data. */
    private static final int ROLE_DATA = 0x40;
    static final byte[] APFS_PARTITION = {(byte) 0xef, 0x57, 0x34, 0x7c, 0, 0, (byte) 0xaa, 0x11, (byte) 0xaa, 0x11, 0, 0x30, 0x65, 0x43, (byte) 0xec, (byte) 0xac};

    private final RandomAccessFile f;
    /** The container's place in the disk, and its size in blocks. */
    private long start, blocks;
    private final Map<Long, byte[]> old = new TreeMap<>(), now = new TreeMap<>();

    // The newest checkpoint's: the container's superblock, the space manager (one object of one or more blocks), the volume.
    private long nxAt, xid, smAt, volAt;
    private int smBlocks;
    private boolean folded, locked;
    private Tree files, omap;

    /** Opens the disk's Data volume. */
    static Apfs open(File disk) throws IOException {
        return new Apfs(disk, ROLE_DATA);
    }

    /** @param role the volume's (0: one of a container without roles, as disk images are; for the tests) */
    Apfs(File disk, int role) throws IOException {
        f = new RandomAccessFile(disk, "r");
        try {
            StringBuilder why = new StringBuilder();
            for (long[] p : partitions()) {
                start = p[0];
                blocks = 0;
                try {
                    if (container(role, why)) return;
                } catch (Unsupported | IndexOutOfBoundsException e) {
                    why.append(" [").append(e.getMessage()).append(']'); // one of the others may be it
                }
            }
            if (locked) throw new Locked("the Data volume is encrypted:" + why);
            throw new Unsupported("no usable Data volume:" + why);
        } catch (IOException | RuntimeException e) {
            f.close();
            if (e instanceof IndexOutOfBoundsException) throw new Unsupported("damaged: " + e);
            throw e;
        }
    }

    @Override
    public void close() throws IOException {
        f.close();
    }

    // ---- The disk and its containers ----

    private List<long[]> partitions() throws IOException {
        List<long[]> out = new ArrayList<>();
        byte[] h = new byte[BS];
        f.seek(0);
        f.readFully(h);
        if (u32(h, 32) == 0x4253584eL) out.add(new long[] {0}); // a bare container
        for (int sector : new int[] {512, 4096}) {
            f.seek(sector);
            byte[] g = new byte[512];
            f.readFully(g);
            if (!new String(g, 0, 8, StandardCharsets.US_ASCII).equals("EFI PART")) continue;
            long at = u64(g, 72) * sector;
            int n = (int) u32(g, 80), size = (int) u32(g, 84);
            if (n < 1 || n > 1024 || size < 128 || size > 4096) throw new Unsupported("partition table");
            byte[] e = new byte[size];
            for (int i = 0; i < n; i++) {
                f.seek(at + (long) i * size);
                f.readFully(e);
                if (Arrays.equals(Arrays.copyOf(e, 16), APFS_PARTITION)) out.add(new long[] {u64(e, 32) * sector});
            }
            break;
        }
        return out;
    }

    private boolean container(int role, StringBuilder why) throws IOException {
        byte[] first = raw(0);
        if (u32(first, 32) != 0x4253584eL || u32(first, 36) != BS) {
            why.append(" [not a container of 4 KB blocks]");
            return false;
        }
        blocks = u64(first, 40);
        int ring = (int) u32(first, 104);
        long base = u64(first, 112);
        if (ring <= 0 || ring > 65536) throw new Unsupported("checkpoint ring " + ring);
        xid = -1;
        for (int i = 0; i < ring; i++) { // the newest whole superblock
            byte[] b = raw(base + i);
            if (u32(b, 32) == 0x4253584eL && u64(b, 16) > xid && sumRight(b)) {
                xid = u64(b, 16);
                nxAt = base + i;
            }
        }
        if (xid < 0) throw new Unsupported("no whole checkpoint");
        byte[] nx = read(nxAt);
        blocks = u64(nx, 40);
        if ((u64(nx, 64) & ~2L) != 0) throw new Unsupported("container features " + Long.toHexString(u64(nx, 64)));

        Tree volumes = new Tree(u64(checked(u64(nx, 160)), 48), null);
        for (int i = 0; i < 100; i++) {
            long oid = u64(nx, 184 + 8 * i);
            if (oid == 0) continue;
            long[] at = volumes.object(oid);
            if ((at[1] & 4) != 0) continue;
            byte[] v = checked(at[0]);
            if (u32(v, 32) != 0x42535041L) throw new Unsupported("volume " + oid);
            int r = u16(v, 964);
            if (r != role) continue;
            volAt = at[0];
            long incompat = u64(v, 56), flags = u64(v, 264);
            why.append(" [volume: features ").append(Long.toHexString(incompat)).append(", flags ").append(Long.toHexString(flags))
                .append(", snapshots ").append(u64(v, 216)).append(']');
            if ((flags & 1) == 0) {
                locked = true;
                return false;
            }
            // Case or normalization insensitive (its names are hashed then), and nothing else but what does not concern the tree.
            if ((incompat & 9) == 0 || (incompat & ~0x9L) != 0 || u64(v, 216) != 0) return false;
            folded = (incompat & 1) != 0;
            omap = new Tree(u64(checked(u64(v, 128)), 48), null);
            files = new Tree(u64(v, 136), omap);
            findSpaceManager(nx);
            return true;
        }
        return false;
    }

    private void findSpaceManager(byte[] nx) throws IOException {
        long oid = u64(nx, 152), desc = u64(nx, 112);
        int ring = (int) u32(nx, 104), index = (int) u32(nx, 136), len = (int) u32(nx, 140);
        for (int i = 0; i < len; i++) {
            byte[] m = raw(desc + (index + i) % ring);
            if ((u32(m, 24) & 0xffff) != 0xc || !sumRight(m)) continue; // a checkpoint map
            int n = (int) u32(m, 36);
            for (int k = 0; k < n; k++) {
                int e = 40 + 40 * k;
                if (u64(m, e + 24) != oid) continue;
                smBlocks = (int) (u32(m, e + 8) / BS);
                smAt = u64(m, e + 32);
                return;
            }
        }
        throw new Unsupported("no space manager");
    }

    // ---- Blocks ----

    private byte[] raw(long n) throws IOException {
        if (n < 0 || blocks > 0 && n >= blocks) throw new Unsupported("block " + n);
        byte[] b = new byte[BS];
        f.seek(start + n * BS);
        f.readFully(b);
        return b;
    }

    /** The block as it will be. */
    private byte[] read(long n) throws IOException {
        byte[] b = now.get(n);
        return b != null ? b : raw(n);
    }

    private byte[] checked(long n) throws IOException {
        byte[] b = now.get(n);
        if (b != null) return b;
        b = raw(n);
        if (!sumRight(b)) throw new Unsupported("checksum of block " + n);
        return b;
    }

    /** The block to change; its old contents are kept. */
    private byte[] change(long n) throws IOException {
        byte[] b = now.get(n);
        if (b == null) {
            b = raw(n);
            old.put(n, b.clone());
            now.put(n, b);
        }
        return b;
    }

    private static boolean sumRight(byte[] b) {
        return u64(b, 0) == sum(b, b.length);
    }

    /** Fletcher's, in 32-bit words, of all but itself. */
    private static long sum(byte[] b, int len) {
        ByteBuffer w = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
        long m = 0xffffffffL, lo = 0, hi = 0;
        for (int i = 8; i < len; i += 4) {
            lo = (lo + (w.getInt(i) & m)) % m;
            hi = (hi + lo) % m;
        }
        long c1 = m - (lo + hi) % m, c2 = m - (lo + c1) % m;
        return c2 << 32 | c1;
    }

    // ---- The trees ----

    private static final class Rec {
        final byte[] key;
        byte[] val; // null: a ghost

        Rec(byte[] key, byte[] val) {
            this.key = key;
            this.val = val;
        }
    }

    /** One node's records, and how to lay them out again. */
    private final class Node {
        final long at;
        final int flags, level;
        final byte[] info; // the root's, of the whole tree
        final List<Rec> recs = new ArrayList<>();
        final int toc;

        Node(long at) throws IOException {
            this.at = at;
            byte[] b = checked(at);
            flags = u16(b, 32);
            level = u16(b, 34);
            int n = (int) u32(b, 36), off = u16(b, 40);
            toc = u16(b, 42);
            if ((flags & ~7) != 0 || off != 0 || n > 400) throw new Unsupported("node flags " + flags + " at " + at);
            info = (flags & 1) != 0 ? Arrays.copyOfRange(b, BS - 40, BS) : null;
            int keys = 56 + toc, end = info != null ? BS - 40 : BS;
            for (int i = 0; i < n; i++) {
                int k, kl, v, vl;
                if ((flags & 4) != 0) {
                    k = u16(b, 56 + 4 * i);
                    v = u16(b, 58 + 4 * i);
                    kl = 16;
                    vl = level > 0 ? 8 : 16;
                } else {
                    k = u16(b, 56 + 8 * i);
                    kl = u16(b, 58 + 8 * i);
                    v = u16(b, 60 + 8 * i);
                    vl = u16(b, 62 + 8 * i);
                }
                byte[] key = Arrays.copyOfRange(b, keys + k, keys + k + kl);
                recs.add(new Rec(key, v == 0xffff ? null : Arrays.copyOfRange(b, end - v, end - v + vl)));
            }
        }

        private int entry() {
            return (flags & 4) != 0 ? 4 : 8;
        }

        /** Writes the records from..to into block {@code at}, or returns false when they do not fit. */
        boolean lay(long at, List<Rec> recs, int flags, int level, byte[] info) throws IOException {
            int size = 0, room = BS - 56 - (info != null ? 40 : 0);
            for (Rec r : recs) size += r.key.length + (r.val != null ? r.val.length : 0);
            int need = recs.size() * entry();
            // Room in the table for eight more at a time, as macOS leaves it, unless the records need it.
            int table = Math.max(toc, (need + 8 * entry() - 1) / (8 * entry()) * (8 * entry()));
            if (table + size > room) table = (need + 7) / 8 * 8;
            if (table + size > room) return false;
            byte[] b = change(at);
            Arrays.fill(b, 32, BS, (byte) 0);
            p16(b, 32, flags);
            p16(b, 34, level);
            p32(b, 36, recs.size());
            p16(b, 42, table);
            int k = 0, v = 0, end = info != null ? BS - 40 : BS, i = 0;
            for (Rec r : recs) {
                System.arraycopy(r.key, 0, b, 56 + table + k, r.key.length);
                int vo = 0xffff;
                if (r.val != null) {
                    v += r.val.length;
                    System.arraycopy(r.val, 0, b, end - v, r.val.length);
                    vo = v;
                }
                if (entry() == 4) {
                    p16(b, 56 + 4 * i, k);
                    p16(b, 58 + 4 * i, vo);
                } else {
                    p16(b, 56 + 8 * i, k);
                    p16(b, 58 + 8 * i, r.key.length);
                    p16(b, 60 + 8 * i, vo);
                    p16(b, 62 + 8 * i, r.val != null ? r.val.length : 0);
                }
                k += r.key.length;
                i++;
            }
            p16(b, 44, k);                              // the free space between keys and values
            p16(b, 46, end - 56 - table - k - v);
            p16(b, 48, 0xffff);                         // no free pieces in either
            p16(b, 52, 0xffff);
            if (info != null) System.arraycopy(info, 0, b, BS - 40, 40);
            return true;
        }
    }

    /** A B-tree: the object maps' (their nodes by address), or a volume's files (their nodes by number, through its map). */
    private final class Tree {
        final long root;
        final Tree map;

        Tree(long root, Tree map) {
            this.root = root;
            this.map = map;
        }

        long at(long ref) throws IOException {
            if (map == null) return ref;
            long[] o = map.object(ref);
            if (o[1] != 0) throw new Unsupported("node " + ref + " flags " + o[1]);
            return o[0];
        }

        /** The nodes from the root to the leaf that has the key or would. */
        List<Node> path(byte[] key) throws IOException {
            List<Node> p = new ArrayList<>();
            Node n = new Node(at(root));
            p.add(n);
            while (n.level > 0) {
                int i = Math.max(0, n.recs.size() - 1);
                while (i > 0 && compare(n.recs.get(i).key, key) > 0) i--;
                int level = n.level;
                n = new Node(at(u64(n.recs.get(i).val, 0)));
                if (n.level != level - 1) throw new Unsupported("levels at " + n.at);
                p.add(n);
            }
            return p;
        }

        Rec find(byte[] key) throws IOException {
            List<Node> p = path(key);
            for (Rec r : p.get(p.size() - 1).recs) if (compare(r.key, key) == 0) return r;
            return null;
        }

        /** An object map's: where the object is now, and its flags. */
        long[] object(long oid) throws IOException {
            byte[] key = new byte[16];
            p64(key, 0, oid);
            p64(key, 8, xid);
            List<Node> p = path(key);
            Rec last = null;
            for (Rec r : p.get(p.size() - 1).recs) if (compare(r.key, key) <= 0) last = r;
            if (last == null || last.val == null || u64(last.key, 0) != oid || (u32(last.val, 0) & 1) != 0 || u32(last.val, 4) != BS)
                throw new Unsupported("object " + oid);
            return new long[] {u64(last.val, 8), u32(last.val, 0)};
        }

        int compare(byte[] a, byte[] b) {
            if (map == null) {
                int c = Long.compareUnsigned(u64(a, 0), u64(b, 0));
                return c != 0 ? c : Long.compareUnsigned(u64(a, 8), u64(b, 8));
            }
            long x = u64(a, 0), y = u64(b, 0);
            int c = Long.compare(x & OID, y & OID);
            if (c != 0) return c;
            c = Long.compare(x >>> 60, y >>> 60);
            if (c != 0) return c;
            int from = 8;
            switch ((int) (x >>> 60)) {
                case DREC:
                    c = Long.compare(u32(a, 8), u32(b, 8));
                    if (c != 0) return c;
                    from = 12;
                    break;
                case XATTR:
                    from = 10;
                    break;
                default:
                    if (a.length >= 16 && b.length >= 16) return Long.compareUnsigned(u64(a, 8), u64(b, 8));
                    return Integer.compare(a.length, b.length);
            }
            for (int i = from; i < a.length && i < b.length; i++) if (a[i] != b[i]) return Integer.compare(a[i] & 255, b[i] & 255);
            return Integer.compare(a.length, b.length);
        }

        void insert(byte[] key, byte[] val) throws IOException {
            List<Node> p = path(key);
            Node n = p.get(p.size() - 1);
            int i = 0;
            while (i < n.recs.size() && compare(n.recs.get(i).key, key) < 0) i++;
            if (i < n.recs.size() && compare(n.recs.get(i).key, key) == 0) throw new Unsupported("already there");
            if (i == 0 && p.size() > 1) throw new Unsupported("a key before the first");
            n.recs.add(i, new Rec(key, val));
            store(p, p.size() - 1);
            byte[] info = rootInfo();
            p32(info, 16, Math.max(u32(info, 16), key.length));
            p32(info, 20, Math.max(u32(info, 20), val.length));
            p64(info, 24, u64(info, 24) + 1);
            putRootInfo(info);
        }

        void remove(byte[] key) throws IOException {
            List<Node> p = path(key);
            Node n = p.get(p.size() - 1);
            for (int i = 0; i < n.recs.size(); i++) {
                if (compare(n.recs.get(i).key, key) != 0) continue;
                n.recs.remove(i);
                if (n.recs.isEmpty()) {
                    dropped(p, p.size() - 1);
                    byte[] info = rootInfo();
                    p64(info, 24, u64(info, 24) - 1);
                    putRootInfo(info);
                    return;
                }
                store(p, p.size() - 1);
                if (i == 0) rekeyed(p, p.size() - 1);
                byte[] info = rootInfo();
                p64(info, 24, u64(info, 24) - 1);
                putRootInfo(info);
                return;
            }
            throw new Unsupported("not there");
        }

        /** The first key of node {@code i} of the path is another: the nodes above have it too. */
        private void rekeyed(List<Node> p, int i) throws IOException {
            for (; i > 0; i--) {
                Node n = p.get(i), up = p.get(i - 1);
                int k = 0;
                while (at(u64(up.recs.get(k).val, 0)) != n.at) k++;
                up.recs.set(k, new Rec(n.recs.get(0).key, up.recs.get(k).val));
                store(p, i - 1);
                if (k > 0) return;
            }
        }

        /** Takes the empty node {@code i} of the path out of the tree, and gives its block back. */
        private void dropped(List<Node> p, int i) throws IOException {
            if (i == 0) throw new Unsupported("an empty tree");
            Node n = p.get(i), up = p.get(i - 1);
            int k = 0;
            while (at(u64(up.recs.get(k).val, 0)) != n.at) k++;
            long ref = u64(up.recs.get(k).val, 0);
            up.recs.remove(k);
            if (up.recs.isEmpty()) {
                dropped(p, i - 1);
            } else {
                store(p, i - 1);
                if (k == 0) rekeyed(p, i - 1);
            }
            byte[] info = rootInfo();
            p64(info, 32, u64(info, 32) - 1);
            putRootInfo(info);
            if (map != null) {
                byte[] key = new byte[16];
                p64(key, 0, ref);
                p64(key, 8, u64(checked(n.at), 16));
                map.remove(key);
            }
            free(n.at);
            byte[] v = change(volAt);
            p64(v, 88, u64(v, 88) - 1);
            p64(v, 232, u64(v, 232) + 1);
        }

        /** Replaces a record's value by one of the same length. */
        void set(byte[] key, byte[] val) throws IOException {
            List<Node> p = path(key);
            for (Rec r : p.get(p.size() - 1).recs) if (compare(r.key, key) == 0) {
                if (r.val == null || r.val.length != val.length) throw new Unsupported("length of a value");
                r.val = val;
                store(p, p.size() - 1);
                return;
            }
            throw new Unsupported("not there");
        }

        private byte[] rootInfo() throws IOException {
            return Arrays.copyOfRange(checked(at(root)), BS - 40, BS);
        }

        private void putRootInfo(byte[] info) throws IOException {
            System.arraycopy(info, 0, change(at(root)), BS - 40, 40);
        }

        /** Writes node {@code i} of the path; one that is too full becomes two. */
        private void store(List<Node> p, int i) throws IOException {
            Node n = p.get(i);
            for (int j = 0; map == null && j <= i; j++) p64(change(p.get(j).at), 16, xid); // an object map's nodes are as new as their entries
            if (n.lay(n.at, n.recs, n.flags, n.level, n.info)) return;
            int half = 0, total = 0, cut = 0;
            for (Rec r : n.recs) total += r.key.length + r.val.length + n.entry();
            while (cut < n.recs.size() - 1 && half < total / 2) {
                Rec r = n.recs.get(cut++);
                half += r.key.length + r.val.length + n.entry();
            }
            List<Rec> left = new ArrayList<>(n.recs.subList(0, cut)), right = new ArrayList<>(n.recs.subList(cut, n.recs.size()));
            if (n.info != null) { // the root stays where it is, over two new nodes
                Rec a = added(n, left), b = added(n, right);
                int flags = n.flags & ~2;
                byte[] info = n.info.clone();
                p64(info, 32, u64(info, 32) + 2);
                if (!n.lay(n.at, Arrays.asList(a, b), flags, n.level + 1, info)) throw new Unsupported("root");
                return;
            }
            Rec b = added(n, right);
            if (!n.lay(n.at, left, n.flags, n.level, null)) throw new Unsupported("half a node");
            Node up = p.get(i - 1);
            int k = 0;
            while (k < up.recs.size() && compare(up.recs.get(k).key, b.key) < 0) k++;
            up.recs.add(k, b);
            store(p, i - 1);
            byte[] info = rootInfo();
            p64(info, 32, u64(info, 32) + 1);
            putRootInfo(info);
        }

        /** A new node like {@code n} with these records: its entry in the node above. */
        private Rec added(Node n, List<Rec> recs) throws IOException {
            long at = allocate(), oid = at;
            if (map != null) {
                byte[] nx = change(nxAt);
                oid = u64(nx, 88);
                p64(nx, 88, oid + 1);
            }
            byte[] b = change(at);
            Arrays.fill(b, (byte) 0);
            p64(b, 8, oid);
            p64(b, 16, xid);
            p32(b, 24, (map != null ? 0 : 0x40000000L) | 3);
            p32(b, 28, map != null ? 0xe : 0xb);
            if (!n.lay(at, recs, n.flags & ~1, n.level, null)) throw new Unsupported("half a node");
            byte[] v = change(volAt);
            p64(v, 88, u64(v, 88) + 1);   // the blocks the volume holds, and has ever taken
            p64(v, 224, u64(v, 224) + 1);
            if (map != null) {
                byte[] key = new byte[16], val = new byte[16];
                p64(key, 0, oid);
                p64(key, 8, xid);
                p32(val, 4, BS);
                p64(val, 8, at);
                map.insert(key, val);
            }
            byte[] ref = new byte[8];
            p64(ref, 0, oid);
            return new Rec(recs.get(0).key, ref);
        }
    }

    // ---- Space ----

    /** Takes a free block, in a part of the disk that is in use already (one that has a bitmap). */
    private long allocate() throws IOException {
        byte[] sm = space();
        if (u32(sm, 32) != BS) throw new Unsupported("space manager");
        int perChunk = (int) u32(sm, 36), cibs = (int) u32(sm, 64), list = (int) u32(sm, 80);
        if (u32(sm, 68) != 0 || cibs < 1 || list < 1 || list + 8 * cibs > sm.length || perChunk != BS * 8) throw new Unsupported("space manager's table");
        for (int c = 0; c < cibs; c++) {
            long cibAt = u64(sm, list + 8 * c);
            byte[] cib = checked(cibAt);
            int n = (int) u32(cib, 36);
            for (int i = 0; i < n; i++) {
                int e = 40 + 32 * i;
                long addr = u64(cib, e + 8), bitmap = u64(cib, e + 24);
                int count = (int) u32(cib, e + 16), free = (int) (u32(cib, e + 20) & 0xfffff);
                if (free < 16 || bitmap == 0) continue;
                byte[] bits = read(bitmap);
                for (int b = 0; b < count; b++) {
                    if ((bits[b >> 3] >> (b & 7) & 1) != 0) continue;
                    change(bitmap)[b >> 3] |= (byte) (1 << (b & 7));
                    plain.add(bitmap);
                    p32(change(cibAt), e + 20, free - 1);
                    p64(sm, 72, u64(sm, 72) - 1);
                    putSpace(sm);
                    return addr + b;
                }
            }
        }
        throw new Unsupported("no free block");
    }

    /** Gives a block back. */
    private void free(long at) throws IOException {
        byte[] sm = space();
        int cibs = (int) u32(sm, 64), list = (int) u32(sm, 80);
        for (int c = 0; c < cibs; c++) {
            long cibAt = u64(sm, list + 8 * c);
            byte[] cib = checked(cibAt);
            int n = (int) u32(cib, 36);
            for (int i = 0; i < n; i++) {
                int e = 40 + 32 * i;
                long b = at - u64(cib, e + 8), bitmap = u64(cib, e + 24);
                if (b < 0 || b >= u32(cib, e + 16)) continue;
                if (bitmap == 0 || (read(bitmap)[(int) b >> 3] >> (b & 7) & 1) == 0) throw new Unsupported("block " + at + " is free already");
                change(bitmap)[(int) b >> 3] &= (byte) ~(1 << (b & 7));
                plain.add(bitmap);
                p32(change(cibAt), e + 20, u32(cib, e + 20) + 1);
                p64(sm, 72, u64(sm, 72) + 1);
                putSpace(sm);
                return;
            }
        }
        throw new Unsupported("block " + at + " is in no chunk");
    }

    /** Blocks without a checksum (the bitmaps). */
    private final java.util.Set<Long> plain = new java.util.HashSet<>();

    private byte[] space() throws IOException {
        byte[] b = new byte[smBlocks * BS];
        boolean changed = now.containsKey(smAt);
        for (int i = 0; i < smBlocks; i++) System.arraycopy(read(smAt + i), 0, b, i * BS, BS);
        if (!changed && u64(b, 0) != sum(b, b.length)) throw new Unsupported("checksum of the space manager");
        return b;
    }

    private void putSpace(byte[] b) throws IOException {
        for (int i = 0; i < smBlocks; i++) System.arraycopy(b, i * BS, change(smAt + i), 0, BS);
    }

    // ---- Files ----

    private static byte[] key(long oid, int type, int more) {
        byte[] k = new byte[8 + more];
        p64(k, 0, oid | (long) type << 60);
        return k;
    }

    private byte[] nameKey(long dir, String name) throws IOException {
        byte[] n = name.getBytes(StandardCharsets.US_ASCII);
        if (!name.matches("[ -~]{1,200}")) throw new Unsupported("name");
        int crc = 0xffffffff;
        for (byte c : n) {
            int ch = folded && c >= 'A' && c <= 'Z' ? c + 32 : c;
            for (int i = 0; i < 4; i++) {
                crc ^= i == 0 ? ch : 0;
                for (int k = 0; k < 8; k++) crc = crc >>> 1 ^ (crc & 1) * 0x82f63b78;
            }
        }
        byte[] key = key(dir, DREC, 4 + n.length + 1);
        p32(key, 8, (crc & 0x3fffffL) << 10 | n.length + 1);
        System.arraycopy(n, 0, key, 12, n.length);
        return key;
    }

    /** The number of the file or folder at the path (by its exact letters), or 0. */
    private long number(String path) throws IOException {
        long at = ROOT_DIR;
        for (String s : path.split("/")) {
            if (s.isEmpty()) continue;
            Rec r = files.find(nameKey(at, s));
            if (r == null) return 0;
            at = u64(r.val, 0);
        }
        return at;
    }

    boolean exists(String path) throws IOException {
        return number(path) != 0;
    }

    private static final byte[] DECMPFS = "com.apple.decmpfs\0".getBytes(StandardCharsets.US_ASCII);

    private static byte[] decmpfsKey(long file) {
        byte[] k = key(file, XATTR, 2 + DECMPFS.length);
        p16(k, 8, DECMPFS.length);
        System.arraycopy(DECMPFS, 0, k, 10, DECMPFS.length);
        return k;
    }

    /** A new file of root's (root:wheel) in a folder that is there. Its contents: up to about 3 KB once compressed. */
    void create(String folder, String name, int mode, byte[] contents) throws IOException {
        add(folder, name, 0100000 | mode, contents);
    }

    /** A new, empty folder of root's in one that is there. */
    void createFolder(String folder, String name, int mode) throws IOException {
        add(folder, name, 0040000 | mode, new byte[0]);
    }

    private void add(String folder, String name, int mode, byte[] contents) throws IOException {
        boolean isFolder = (mode & 0170000) == 0040000;
        long dir = number(folder);
        if (dir == 0) throw new Unsupported("no folder " + folder);
        byte[] nameKey = nameKey(dir, name);
        if (files.find(nameKey) != null) throw new Unsupported(name + " is there already");
        long time = System.currentTimeMillis() * 1_000_000;
        folder(dir, time, 1);

        byte[] vol = change(volAt);
        long id = u64(vol, 176);
        p64(vol, 176, id + 1);
        int count = isFolder ? 192 : 184;
        p64(vol, count, u64(vol, count) + 1);

        byte[] n = Arrays.copyOf(name.getBytes(StandardCharsets.US_ASCII), name.length() + 1);
        byte[] ino = new byte[92 + 4 + 4 + (n.length + 7) / 8 * 8];
        p64(ino, 0, dir);
        p64(ino, 8, id);
        for (int i = 16; i < 48; i += 8) p64(ino, i, time);
        p64(ino, 48, contents.length > 0 ? 0x48000 : 0x8000); // no resource fork; its size is below
        p32(ino, 56, isFolder ? 0 : 1);                        // what is in it, or its names
        p32(ino, 64, 1);
        p32(ino, 68, contents.length > 0 ? 0x20 : 0);         // UF_COMPRESSED
        p16(ino, 80, mode);
        p64(ino, 84, contents.length);
        p16(ino, 92, 1);                                       // one extended field: its name
        p16(ino, 94, (n.length + 7) / 8 * 8);
        ino[96] = 4;
        ino[97] = 2;
        p16(ino, 98, n.length);
        System.arraycopy(n, 0, ino, 100, n.length);
        files.insert(key(id, INODE, 0), ino);

        if (contents.length > 0) {
            Deflater z = new Deflater(9);
            z.setInput(contents);
            z.finish();
            byte[] packed = new byte[contents.length + 64];
            int len = z.deflate(packed);
            z.end();
            byte[] val = new byte[4 + 16 + len];
            p16(val, 0, 2);                                    // held here
            p16(val, 2, 16 + len);
            p32(val, 4, 0x636d7066);                           // "fpmc"
            p32(val, 8, 3);                                    // zlib, in the attribute
            p64(val, 12, contents.length);
            System.arraycopy(packed, 0, val, 20, len);
            if (val.length > 3000) throw new Unsupported("contents too long: " + val.length);
            files.insert(decmpfsKey(id), val);
        }

        byte[] entry = new byte[18];
        p64(entry, 0, id);
        p64(entry, 8, time);
        p16(entry, 16, mode >> 12);
        files.insert(nameKey, entry);
    }

    /** Takes away a file {@link #create} made. */
    void remove(String folder, String name) throws IOException {
        long dir = number(folder);
        byte[] nameKey = nameKey(dir, name);
        Rec r = dir != 0 ? files.find(nameKey) : null;
        if (r == null) throw new Unsupported("no " + name);
        long id = u64(r.val, 0);
        Rec ino = files.find(key(id, INODE, 0));
        if (ino == null || (u16(ino.val, 80) & 0170000) != 0100000 || u32(ino.val, 56) != 1) throw new Unsupported(name + " is not a plain file");
        // Only one with nothing beside its records: others would leave blocks behind that belong to nobody.
        List<Node> p = files.path(key(id, 15, 0));
        for (Rec x : p.get(p.size() - 1).recs)
            if ((u64(x.key, 0) & OID) == id && u64(x.key, 0) >>> 60 != INODE && files.compare(x.key, decmpfsKey(id)) != 0)
                throw new Unsupported(name + " has more to it");
        int fields = u16(ino.val, 92);
        for (int i = 0; i < fields; i++) if (ino.val[96 + 4 * i] != 4) throw new Unsupported(name + " has contents of its own");
        Rec x = files.find(decmpfsKey(id));
        if (x != null && (u16(x.val, 0) & 2) == 0) throw new Unsupported(name + " is large");
        files.remove(nameKey);
        if (x != null) files.remove(decmpfsKey(id));
        files.remove(key(id, INODE, 0));
        folder(dir, System.currentTimeMillis() * 1_000_000, -1);
        byte[] vol = change(volAt);
        p64(vol, 184, u64(vol, 184) - 1);
    }

    private void folder(long dir, long time, int more) throws IOException {
        byte[] k = key(dir, INODE, 0);
        Rec r = files.find(k);
        if (r == null || r.val == null || (u16(r.val, 80) & 0170000) != 0040000) throw new Unsupported("folder " + dir);
        byte[] v = r.val.clone();
        p32(v, 56, u32(v, 56) + more);
        p64(v, 24, time);
        p64(v, 32, time);
        files.set(k, v);
    }

    // ---- Writing ----

    /**
     * Writes all of it: the old blocks into {@code journal} first, then the new ones, each step on the storage before the
     * next. The journal goes away at the end; one that is left means the write did not finish.
     */
    void commit(File disk, File journal) throws IOException {
        if (now.isEmpty()) return;
        if (u64(raw(0), 16) == xid) System.arraycopy(read(nxAt), 0, change(0), 0, BS); // the first block is a copy of the superblock
        for (Map.Entry<Long, byte[]> e : now.entrySet())
            if (!plain.contains(e.getKey()) && !(e.getKey() >= smAt && e.getKey() < smAt + smBlocks)) p64(e.getValue(), 0, sum(e.getValue(), BS));
        if (now.containsKey(smAt)) {
            byte[] sm = space();
            p64(change(smAt), 0, sum(sm, sm.length));
        }
        Map<Long, byte[]> before = new TreeMap<>();
        for (Map.Entry<Long, byte[]> e : old.entrySet()) before.put(start + e.getKey() * BS, e.getValue());
        keep(journal, disk.length(), before);
        try (RandomAccessFile w = new RandomAccessFile(disk, "rw")) {
            for (Map.Entry<Long, byte[]> e : now.entrySet()) {
                w.seek(start + e.getKey() * BS);
                w.write(e.getValue());
            }
            w.getFD().sync();
            byte[] back = new byte[BS];
            for (Map.Entry<Long, byte[]> e : now.entrySet()) {
                w.seek(start + e.getKey() * BS);
                w.readFully(back);
                if (!Arrays.equals(back, e.getValue())) throw new IOException("read back differs");
            }
        } catch (IOException e) {
            recover(disk, journal);
            throw e;
        }
        journal.delete();
    }

    /** Writes the journal: the 4 KB blocks as they were, by their place in the disk's file, for {@link #recover}. */
    static void keep(File journal, long diskBytes, Map<Long, byte[]> old) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeLong(diskBytes);
        out.writeInt(old.size());
        for (Map.Entry<Long, byte[]> e : old.entrySet()) {
            out.writeLong(e.getKey());
            out.write(e.getValue());
        }
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        crc.update(bytes.toByteArray());
        out.writeLong(crc.getValue());
        try (FileOutputStream j = new FileOutputStream(journal)) {
            j.write(bytes.toByteArray());
            j.getFD().sync();
        }
    }

    /** Takes back a write that did not finish. False: there was none (a journal cut short means the disk was not touched yet). */
    static boolean recover(File disk, File journal) throws IOException {
        if (!journal.exists()) return false;
        byte[] all = new byte[(int) journal.length()];
        try (DataInputStream in = new DataInputStream(new FileInputStream(journal))) {
            in.readFully(all);
        }
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        boolean whole = all.length > 20;
        if (whole) {
            crc.update(all, 0, all.length - 8);
            whole = ByteBuffer.wrap(all).getLong(all.length - 8) == crc.getValue();
        }
        if (whole) {
            ByteBuffer b = ByteBuffer.wrap(all);
            if (b.getLong() != disk.length()) throw new IOException("the journal is of another disk");
            int n = b.getInt();
            byte[] block = new byte[BS];
            try (RandomAccessFile w = new RandomAccessFile(disk, "rw")) {
                for (int i = 0; i < n; i++) {
                    long at = b.getLong();
                    b.get(block);
                    w.seek(at);
                    w.write(block);
                }
                w.getFD().sync();
            }
        }
        journal.delete();
        return whole;
    }

    // ---- Little-endian numbers ----

    private static int u16(byte[] b, int at) {
        return b[at] & 255 | (b[at + 1] & 255) << 8;
    }

    private static long u32(byte[] b, int at) {
        return u16(b, at) | (long) u16(b, at + 2) << 16;
    }

    private static long u64(byte[] b, int at) {
        return u32(b, at) | u32(b, at + 4) << 32;
    }

    private static void p16(byte[] b, int at, int v) {
        b[at] = (byte) v;
        b[at + 1] = (byte) (v >> 8);
    }

    private static void p32(byte[] b, int at, long v) {
        p16(b, at, (int) v);
        p16(b, at + 2, (int) (v >> 16));
    }

    private static void p64(byte[] b, int at, long v) {
        p32(b, at, v);
        p32(b, at + 4, v >> 32);
    }
}
