package com.casefir.pathoway;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Pathoway injection engine (pure Java, runs on Android and on a desktop JVM).
 *
 * Takes a Gorilla Tag fangame APK (Unity, arm64-v8a) and produces a patched APK:
 *  - libmain.so is replaced by the Pathoway loader wrapper; the original loader is
 *    kept as libmain_orig.so.
 *  - libpathoway_shield.so (checksum mirror) is added, with the original APK
 *    checksums and package name written into its config block.
 *  - the selected mod menu library is added as libpathoway_menu.so.
 *  - with the checksum shield on, the untouched original APK is embedded as
 *    assets/pathoway/original.apk so the shield can serve its bytes at runtime.
 *  - the APK is re-signed with APK Signature Scheme v2.
 */
public final class Injector {
    public interface Progress {
        void onProgress(String message);
    }

    public static final String VERSION = "1.0.0";
    public static final String ORIG_ENTRY = "assets/pathoway/original.apk";
    public static final String INFO_ENTRY = "assets/pathoway/info.txt";
    public static final String LIB_DIR = "lib/arm64-v8a/";
    public static final String SHIELD_ENTRY = LIB_DIR + "libpathoway_shield.so";
    public static final String MENU_ENTRY = LIB_DIR + "libpathoway_menu.so";
    public static final String MAIN_ENTRY = LIB_DIR + "libmain.so";
    public static final String MAIN_ORIG_ENTRY = LIB_DIR + "libmain_orig.so";
    private static final byte[] CFG_MARKER = "PWAYCFG1|".getBytes(StandardCharsets.US_ASCII);
    private static final int CFG_SIZE = 1024;

    private Injector() {}

    public static class Config {
        public byte[] mainLib;
        public byte[] shieldLib;
        public byte[] menuLib;
        public String menuName = "Custom";
        public boolean spoof = true;
        public String pkg = "";
        public String label = "";
        public String versionName = "";
        public byte[] keystore;
        public String ksPass = "pathoway";
        public String ksAlias = "pathoway";
    }

    public static class Result {
        public long origSize;
        public long patchedSize;
        public String origSha256;
        public String origMd5;
        public String origCrc32;
        public String patchedSha256;
        public String patchedMd5;
        public String patchedCrc32;
        public String menuName;
        public boolean spoof;
        public boolean addedLoader;
    }

    public static class UnsupportedApkException extends IOException {
        public UnsupportedApkException(String msg) {
            super(msg);
        }
    }

    private static class HashInfo {
        String sha256, md5, crc32;
        long size;
    }

    public static Result inject(File sourceApk, File outApk, Config cfg, Progress progress) throws Exception {
        if (progress == null) progress = msg -> {};
        if (cfg.mainLib == null || cfg.shieldLib == null || cfg.menuLib == null || cfg.keystore == null) {
            throw new IOException("Missing Pathoway payload or signing key");
        }
        if (!cfg.pkg.matches("[A-Za-z0-9_.]+")) {
            throw new IOException("Bad package name: " + cfg.pkg);
        }
        progress.onProgress("Hashing original APK...");
        HashInfo orig = hashFile(sourceApk);

        File tmpUnsigned = new File(outApk.getParentFile(), outApk.getName() + ".unsigned.tmp");
        File tmpSigned = new File(outApk.getParentFile(), outApk.getName() + ".signed.tmp");
        File parent = outApk.getParentFile();
        if (parent != null) parent.mkdirs();

        boolean hasLibmain = false, hasUnity = false, already = false;
        try (ZipFile zf = new ZipFile(sourceApk)) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                String n = en.nextElement().getName();
                if (n.equals(MAIN_ENTRY)) hasLibmain = true;
                if (n.equals(LIB_DIR + "libunity.so")) hasUnity = true;
                if (n.equals(SHIELD_ENTRY) || n.equals(MAIN_ORIG_ENTRY) || n.equals(ORIG_ENTRY)) already = true;
            }
        }
        if (already) {
            throw new UnsupportedApkException("This APK already has Pathoway injected.");
        }
        if (!hasLibmain && !hasUnity) {
            throw new UnsupportedApkException("Not a Unity arm64 APK (no lib/arm64-v8a/libmain.so or libunity.so).");
        }

        progress.onProgress("Preparing checksum shield...");
        byte[] shield = buildShield(cfg, orig);

        String cfgSanitized = sanitizeMenu(cfg.menuName);        String info = "Pathoway " + VERSION + "\n"
                + "menu=" + cfgSanitized + "\n"
                + "package=" + cfg.pkg + "\n"
                + "versionName=" + safe(cfg.versionName) + "\n"
                + "label=" + safe(cfg.label) + "\n"
                + "checksum_shield=" + (cfg.spoof ? "on" : "off") + "\n"
                + "original_size=" + orig.size + "\n"
                + "original_sha256=" + orig.sha256 + "\n"
                + "original_md5=" + orig.md5 + "\n"
                + "original_crc32=" + orig.crc32 + "\n"
                + "note=When the shield is on, the game reads the embedded original APK for\n"
                + "any file access to its base.apk, so APK checksums match the original.\n";

        progress.onProgress("Packing patched APK...");
        boolean handledLibmain = false;
        boolean addedLoader = false;
        try (ZipFile zf = new ZipFile(sourceApk);
             CountingOutputStream cos = new CountingOutputStream(
                     new BufferedOutputStream(new FileOutputStream(tmpUnsigned), 1 << 16));
             ZipOutputStream zos = new ZipOutputStream(cos)) {
            zos.setLevel(6);
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                String name = e.getName();
                if (name.endsWith("/")) continue;
                if (name.equals(MAIN_ENTRY)) {
                    // Keep the original Unity loader, then add the wrapper under the original name.
                    try (InputStream in = zf.getInputStream(e)) {
                        writeStored(zos, cos, MAIN_ORIG_ENTRY, e.getSize(), e.getCrc(), e.getTime(), in);
                    }
                    writeStored(zos, cos, MAIN_ENTRY, cfg.mainLib.length, crc32(cfg.mainLib), 0L,
                            new java.io.ByteArrayInputStream(cfg.mainLib));
                    handledLibmain = true;
                    continue;
                }
                if (name.equals(SHIELD_ENTRY) || name.equals(MENU_ENTRY) || name.startsWith("assets/pathoway/")
                        || name.equals(MAIN_ORIG_ENTRY)) {
                    continue;
                }
                if (isV1SignatureFile(name)) continue;
                if (e.getMethod() == ZipEntry.STORED) {
                    try (InputStream in = zf.getInputStream(e)) {
                        writeStored(zos, cos, name, e.getSize(), e.getCrc(), e.getTime(), in);
                    }
                } else {
                    ZipEntry ne = new ZipEntry(name);
                    if (e.getTime() > 0) ne.setTime(e.getTime());
                    ne.setMethod(ZipEntry.DEFLATED);
                    zos.putNextEntry(ne);
                    try (InputStream in = zf.getInputStream(e)) {
                        copy(in, zos);
                    }
                    zos.closeEntry();
                }
            }
            if (!handledLibmain) {
                addedLoader = true;
                writeStored(zos, cos, MAIN_ENTRY, cfg.mainLib.length, crc32(cfg.mainLib), 0L,
                        new java.io.ByteArrayInputStream(cfg.mainLib));
            }
            writeStored(zos, cos, SHIELD_ENTRY, shield.length, crc32(shield), 0L,
                    new java.io.ByteArrayInputStream(shield));
            writeStored(zos, cos, MENU_ENTRY, cfg.menuLib.length, crc32(cfg.menuLib), 0L,
                    new java.io.ByteArrayInputStream(cfg.menuLib));
            if (cfg.spoof) {
                progress.onProgress("Embedding original APK (" + (orig.size / (1024 * 1024)) + " MB)...");
                try (InputStream in = new BufferedInputStream(new FileInputStream(sourceApk), 1 << 16)) {
                    writeStored(zos, cos, ORIG_ENTRY, orig.size, Long.parseLong(orig.crc32, 16), 0L, in);
                }
            }
            byte[] infoBytes = info.getBytes(StandardCharsets.UTF_8);
            ZipEntry ie = new ZipEntry(INFO_ENTRY);
            ie.setMethod(ZipEntry.DEFLATED);
            zos.putNextEntry(ie);
            zos.write(infoBytes);
            zos.closeEntry();
        }

        progress.onProgress("Signing patched APK (APK Signature Scheme v2)...");
        try {
            ApkSigner.sign(tmpUnsigned, tmpSigned, cfg.keystore, cfg.ksPass, cfg.ksAlias);
            if (outApk.exists()) outApk.delete();
            if (!tmpSigned.renameTo(outApk)) {
                // fall back to copy + delete
                try (InputStream in = new FileInputStream(tmpSigned); OutputStream os = new FileOutputStream(outApk)) {
                    copy(in, os);
                }
                tmpSigned.delete();
            }
        } finally {
            tmpUnsigned.delete();
            tmpSigned.delete();
        }

        progress.onProgress("Hashing patched APK...");
        HashInfo patched = hashFile(outApk);

        Result r = new Result();
        r.origSize = orig.size;
        r.origSha256 = orig.sha256;
        r.origMd5 = orig.md5;
        r.origCrc32 = orig.crc32;
        r.patchedSize = patched.size;
        r.patchedSha256 = patched.sha256;
        r.patchedMd5 = patched.md5;
        r.patchedCrc32 = patched.crc32;
        r.menuName = cfgSanitized;
        r.spoof = cfg.spoof;
        r.addedLoader = addedLoader;
        progress.onProgress("Done.");
        return r;
    }

    private static boolean isV1SignatureFile(String name) {
        if (!name.startsWith("META-INF/")) return false;
        String u = name.toUpperCase(Locale.US);
        return name.equals("META-INF/MANIFEST.MF") || u.endsWith(".SF") || u.endsWith(".RSA")
                || u.endsWith(".DSA") || u.endsWith(".EC") || u.startsWith("META-INF/SIG-");
    }

    private static String safe(String s) {
        if (s == null) return "";
        return s.replace('\n', ' ').replace('\r', ' ').trim();
    }

    public static String sanitizeMenu(String s) {
        if (s == null) return "Custom";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length() && sb.length() < 48; i++) {
            char c = s.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == ' ' || c == '_' || c == '-' || c == '.') {
                sb.append(c);
            }
        }
        String out = sb.toString().trim();
        return out.isEmpty() ? "Custom" : out;
    }

    private static byte[] buildShield(Config cfg, HashInfo orig) throws IOException {
        byte[] shield = cfg.shieldLib.clone();
        int idx = indexOf(shield, CFG_MARKER);
        if (idx < 0 || idx + CFG_SIZE > shield.length) {
            throw new IOException("Shield library has no config block");
        }
        if (indexOf(shield, CFG_MARKER, idx + 1) >= 0) {
            throw new IOException("Shield library config marker is not unique");
        }
        String text = "PWAYCFG1|"
                + "pkg=" + cfg.pkg + "|"
                + "sha256=" + orig.sha256 + "|"
                + "md5=" + orig.md5 + "|"
                + "crc32=" + orig.crc32 + "|"
                + "size=" + orig.size + "|"
                + "spoof=" + (cfg.spoof ? "1" : "0") + "|"
                + "menu=" + sanitizeMenu(cfg.menuName) + "|";
        byte[] tb = text.getBytes(StandardCharsets.US_ASCII);
        if (tb.length > CFG_SIZE - 1) {
            throw new IOException("Shield config is too long");
        }
        Arrays.fill(shield, idx, idx + CFG_SIZE, (byte) 0);
        System.arraycopy(tb, 0, shield, idx, tb.length);
        return shield;
    }

    private static int indexOf(byte[] hay, byte[] needle) {
        return indexOf(hay, needle, 0);
    }

    private static int indexOf(byte[] hay, byte[] needle, int from) {
        outer:
        for (int i = Math.max(0, from); i <= hay.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (hay[i + j] != needle[j]) continue outer;
            }
            return i;
        }
        return -1;
    }

    private static void writeStored(ZipOutputStream zos, CountingOutputStream cos, String name, long size,
                                    long crc, long time, InputStream data) throws IOException {
        ZipEntry e = new ZipEntry(name);
        if (time > 0) e.setTime(time);
        e.setMethod(ZipEntry.STORED);
        e.setSize(size);
        e.setCompressedSize(size);
        e.setCrc(crc);
        boolean isSo = name.startsWith("lib/") && name.endsWith(".so");
        long align = isSo ? 16384L : 4L;
        long offset = cos.getCount();
        long nameLen = name.getBytes(StandardCharsets.UTF_8).length;
        long need = (align - ((offset + 30 + nameLen) % align)) % align;
        if (need > 0) {
            if (need < 4) need += align;
            int dataSize = (int) (need - 4);
            byte[] extra = new byte[(int) need];
            extra[0] = 0x35;
            extra[1] = (byte) 0xD9;
            extra[2] = (byte) (dataSize & 0xff);
            extra[3] = (byte) ((dataSize >> 8) & 0xff);
            e.setExtra(extra);
        }
        zos.putNextEntry(e);
        long written = copy(data, zos);
        zos.closeEntry();
        if (written != size) {
            throw new IOException("Short entry data for " + name + " (" + written + " != " + size + ")");
        }
    }

    private static long copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[1 << 16];
        long total = 0;
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
            total += n;
        }
        return total;
    }

    private static long crc32(byte[] data) {
        CRC32 c = new CRC32();
        c.update(data);
        return c.getValue();
    }

    private static HashInfo hashFile(File f) throws Exception {
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        MessageDigest md5 = MessageDigest.getInstance("MD5");
        CRC32 crc = new CRC32();
        long size = 0;
        byte[] buf = new byte[1 << 16];
        try (InputStream in = new BufferedInputStream(new FileInputStream(f), 1 << 16)) {
            int n;
            while ((n = in.read(buf)) > 0) {
                sha.update(buf, 0, n);
                md5.update(buf, 0, n);
                crc.update(buf, 0, n);
                size += n;
            }
        }
        HashInfo h = new HashInfo();
        h.sha256 = hex(sha.digest());
        h.md5 = hex(md5.digest());
        h.crc32 = String.format(Locale.US, "%08x", crc.getValue());
        h.size = size;
        return h;
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) sb.append(String.format(Locale.US, "%02x", x & 0xff));
        return sb.toString();
    }

    static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[1 << 16];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        return bos.toByteArray();
    }

    private static class CountingOutputStream extends FilterOutputStream {
        private long count;

        CountingOutputStream(OutputStream out) {
            super(out);
        }

        long getCount() {
            return count;
        }

        @Override
        public void write(int b) throws IOException {
            out.write(b);
            count++;
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            out.write(b, off, len);
            count += len;
        }

        @Override
        public void close() throws IOException {
            out.close();
        }
    }

    /** Desktop test entry point. */
    public static void main(String[] args) throws Exception {
        if (args.length < 11) {
            System.err.println("usage: Injector <target.apk> <out.apk> <main.so> <shield.so> <menu.so>"
                    + " <menuName> <pkg> <spoof 1|0> <keystore.p12> <pass> <alias>");
            System.exit(2);
        }
        Config cfg = new Config();
        File src = new File(args[0]);
        File out = new File(args[1]);
        cfg.mainLib = readAll(new FileInputStream(args[2]));
        cfg.shieldLib = readAll(new FileInputStream(args[3]));
        cfg.menuLib = readAll(new FileInputStream(args[4]));
        cfg.menuName = args[5];
        cfg.pkg = args[6];
        cfg.spoof = args[7].equals("1");
        cfg.keystore = readAll(new FileInputStream(args[8]));
        cfg.ksPass = args[9];
        cfg.ksAlias = args[10];
        cfg.label = src.getName();
        Result r = inject(src, out, cfg, msg -> System.out.println("[*] " + msg));
        System.out.println("original  size=" + r.origSize + " sha256=" + r.origSha256 + " md5=" + r.origMd5
                + " crc32=" + r.origCrc32);
        System.out.println("patched   size=" + r.patchedSize + " sha256=" + r.patchedSha256 + " md5="
                + r.patchedMd5 + " crc32=" + r.patchedCrc32);
        System.out.println("menu=" + r.menuName + " spoof=" + r.spoof + " addedLoader=" + r.addedLoader);
    }
}
