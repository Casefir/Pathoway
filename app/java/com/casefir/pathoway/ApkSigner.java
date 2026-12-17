package com.casefir.pathoway;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.cert.X509Certificate;

/**
 * Minimal APK Signature Scheme v2 signer (RSA PKCS#1 v1.5 + SHA-256).
 * Runs on Android and on a desktop JVM. Only v2 is produced; Android 7+ accepts it.
 */
public final class ApkSigner {
    private static final int APK_SIG_SCHEME_V2_ID = 0x7109871a;
    private static final int SIG_ALG_RSA_PKCS1_SHA256 = 0x0103;
    private static final int CHUNK = 1024 * 1024;
    private static final byte[] MAGIC = "APK Sig Block 42".getBytes(StandardCharsets.US_ASCII);

    private ApkSigner() {}

    public static void sign(File inApk, File outApk, byte[] keystoreBytes, String pass, String alias)
            throws Exception {
        KeyStore ks = KeyStore.getInstance("PKCS12");
        ks.load(new ByteArrayInputStream(keystoreBytes), pass.toCharArray());
        PrivateKey key = (PrivateKey) ks.getKey(alias, pass.toCharArray());
        X509Certificate cert = (X509Certificate) ks.getCertificate(alias);
        if (key == null || cert == null) {
            throw new IOException("Signing key '" + alias + "' not found in keystore");
        }

        RandomAccessFile raf = new RandomAccessFile(inApk, "r");
        try {
            long len = raf.length();
            if (len > 0xffffffffL - 4096) {
                throw new IOException("APK too large for v2 signing");
            }
            int tailLen = (int) Math.min(len, 65557);
            byte[] tail = new byte[tailLen];
            raf.seek(len - tailLen);
            raf.readFully(tail);
            int eocd = -1;
            for (int i = tailLen - 22; i >= 0; i--) {
                if (tail[i] == 0x50 && tail[i + 1] == 0x4b && tail[i + 2] == 0x05 && tail[i + 3] == 0x06) {
                    int commentLen = (tail[i + 20] & 0xff) | ((tail[i + 21] & 0xff) << 8);
                    if (i + 22 + commentLen == tailLen) {
                        eocd = i;
                        break;
                    }
                }
            }
            if (eocd < 0) {
                throw new IOException("No ZIP end-of-central-directory record");
            }
            long cdSize = le32(tail, eocd + 12);
            long cdOff = le32(tail, eocd + 16);
            long eocdAbs = len - tailLen + eocd;
            if (cdSize == 0xffffffffL || cdOff == 0xffffffffL) {
                throw new IOException("ZIP64 APKs are not supported");
            }
            if (cdOff + cdSize != eocdAbs) {
                throw new IOException("Unexpected ZIP layout (central directory does not end at EOCD)");
            }

            byte[] eocdBytes = new byte[tailLen - eocd];
            System.arraycopy(tail, eocd, eocdBytes, 0, eocdBytes.length);
            byte[] eocdForDigest = eocdBytes.clone();
            putLe32(eocdForDigest, 16, (int) cdOff);

            byte[] digest = computeDigest(raf, cdOff, cdSize, eocdForDigest);

            byte[] digestRecord = concat(le32(SIG_ALG_RSA_PKCS1_SHA256), lp(digest));
            byte[] signedData = concat(
                    lp(lp(digestRecord)),
                    lp(lp(cert.getEncoded())),
                    lp(new byte[0]));

            Signature signer = Signature.getInstance("SHA256withRSA");
            signer.initSign(key);
            signer.update(signedData);
            byte[] signature = signer.sign();

            byte[] signatures = lp(concat(le32(SIG_ALG_RSA_PKCS1_SHA256), lp(signature)));
            byte[] publicKey = cert.getPublicKey().getEncoded();
            byte[] signerBody = concat(lp(signedData), lp(signatures), lp(publicKey));
            byte[] v2Value = lp(lp(signerBody));

            byte[] pair = concat(le64(4L + v2Value.length), le32(APK_SIG_SCHEME_V2_ID), v2Value);
            long blockSizeField = pair.length + 8L + 16L;
            byte[] block = concat(le64(blockSizeField), pair, le64(blockSizeField), MAGIC);

            byte[] finalEocd = eocdBytes.clone();
            putLe32(finalEocd, 16, (int) (cdOff + block.length));

            try (OutputStream os = new FileOutputStream(outApk)) {
                copyRange(raf, 0, cdOff, os);
                os.write(block);
                copyRange(raf, cdOff, cdSize, os);
                os.write(finalEocd);
            }
        } finally {
            raf.close();
        }
    }

    private static byte[] computeDigest(RandomAccessFile raf, long cdOff, long cdSize, byte[] eocdForDigest)
            throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        long[] offsets = {0L, cdOff, -1L};
        long[] lengths = {cdOff, cdSize, eocdForDigest.length};
        int totalChunks = 0;
        for (long l : lengths) {
            totalChunks += (int) ((l + CHUNK - 1) / CHUNK);
        }
        ByteArrayOutputStream chunkDigests = new ByteArrayOutputStream();
        byte[] buf = new byte[CHUNK];
        for (int s = 0; s < 3; s++) {
            long remaining = lengths[s];
            long off = offsets[s];
            while (remaining > 0) {
                int n = (int) Math.min(remaining, (long) CHUNK);
                if (s == 2) {
                    System.arraycopy(eocdForDigest, (int) (lengths[s] - remaining), buf, 0, n);
                } else {
                    raf.seek(off);
                    raf.readFully(buf, 0, n);
                }
                md.update((byte) 0xa5);
                md.update(le32(n));
                md.update(buf, 0, n);
                chunkDigests.write(md.digest());
                off += n;
                remaining -= n;
            }
        }
        md.reset();
        md.update((byte) 0x5a);
        md.update(le32(totalChunks));
        md.update(chunkDigests.toByteArray());
        return md.digest();
    }

    private static void copyRange(RandomAccessFile raf, long off, long count, OutputStream os) throws IOException {
        raf.seek(off);
        byte[] buf = new byte[CHUNK];
        long remaining = count;
        while (remaining > 0) {
            int n = (int) Math.min(remaining, (long) buf.length);
            raf.readFully(buf, 0, n);
            os.write(buf, 0, n);
            remaining -= n;
        }
    }

    private static byte[] concat(byte[]... parts) {
        int total = 0;
        for (byte[] p : parts) total += p.length;
        byte[] out = new byte[total];
        int pos = 0;
        for (byte[] p : parts) {
            System.arraycopy(p, 0, out, pos, p.length);
            pos += p.length;
        }
        return out;
    }

    private static byte[] lp(byte[] data) {
        return concat(le32(data.length), data);
    }

    private static byte[] le32(int v) {
        byte[] b = new byte[4];
        putLe32(b, 0, v);
        return b;
    }

    private static byte[] le64(long v) {
        byte[] b = new byte[8];
        for (int i = 0; i < 8; i++) {
            b[i] = (byte) ((v >>> (8 * i)) & 0xff);
        }
        return b;
    }

    private static void putLe32(byte[] b, int off, int v) {
        b[off] = (byte) (v & 0xff);
        b[off + 1] = (byte) ((v >>> 8) & 0xff);
        b[off + 2] = (byte) ((v >>> 16) & 0xff);
        b[off + 3] = (byte) ((v >>> 24) & 0xff);
    }

    private static long le32(byte[] b, int off) {
        return (b[off] & 0xffL) | ((b[off + 1] & 0xffL) << 8) | ((b[off + 2] & 0xffL) << 16)
                | ((b[off + 3] & 0xffL) << 24);
    }
}
