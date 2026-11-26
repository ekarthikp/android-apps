package com.netwatch.monitor.wg;

import java.security.SecureRandom;
import java.util.Arrays;

/**
 * Pure-Java primitives used by WireGuard: X25519, ChaCha20-Poly1305 (RFC 8439),
 * BLAKE2s (RFC 7693) and HMAC-BLAKE2s. No platform crypto providers needed.
 */
public final class WgCrypto {
    private WgCrypto() {}

    private static final SecureRandom RNG = new SecureRandom();

    // ------------------------------------------------------------------ X25519

    private static final long[] C121665 = {0xDB41, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0};

    private static void car(long[] o) {
        for (int i = 0; i < 16; i++) {
            o[i] += (1L << 16);
            long c = o[i] >> 16;
            if (i < 15) {
                o[i + 1] += c - 1;
            } else {
                o[0] += 38 * (c - 1);
            }
            o[i] -= c << 16;
        }
    }

    private static void sel(long[] p, long[] q, int b) {
        long c = ~((long) b - 1);
        for (int i = 0; i < 16; i++) {
            long t = c & (p[i] ^ q[i]);
            p[i] ^= t;
            q[i] ^= t;
        }
    }

    private static void pack(byte[] o, long[] n) {
        long[] m = new long[16];
        long[] t = Arrays.copyOf(n, 16);
        car(t);
        car(t);
        car(t);
        for (int j = 0; j < 2; j++) {
            m[0] = t[0] - 0xffed;
            for (int i = 1; i < 15; i++) {
                m[i] = t[i] - 0xffff - ((m[i - 1] >> 16) & 1);
                m[i - 1] &= 0xffff;
            }
            m[15] = t[15] - 0x7fff - ((m[14] >> 16) & 1);
            int b = (int) ((m[15] >> 16) & 1);
            m[14] &= 0xffff;
            sel(t, m, 1 - b);
        }
        for (int i = 0; i < 16; i++) {
            o[2 * i] = (byte) (t[i] & 0xff);
            o[2 * i + 1] = (byte) ((t[i] >> 8) & 0xff);
        }
    }

    private static void unpack(long[] o, byte[] n) {
        for (int i = 0; i < 16; i++) o[i] = (n[2 * i] & 0xff) + ((long) (n[2 * i + 1] & 0xff) << 8);
        o[15] &= 0x7fff;
    }

    private static void add(long[] o, long[] a, long[] b) {
        for (int i = 0; i < 16; i++) o[i] = a[i] + b[i];
    }

    private static void sub(long[] o, long[] a, long[] b) {
        for (int i = 0; i < 16; i++) o[i] = a[i] - b[i];
    }

    private static void mul(long[] o, long[] a, long[] b) {
        long[] t = new long[31];
        for (int i = 0; i < 16; i++) {
            for (int j = 0; j < 16; j++) t[i + j] += a[i] * b[j];
        }
        for (int i = 0; i < 15; i++) t[i] += 38 * t[i + 16];
        System.arraycopy(t, 0, o, 0, 16);
        car(o);
        car(o);
    }

    private static void inv(long[] o, long[] in) {
        long[] c = Arrays.copyOf(in, 16);
        for (int a = 253; a >= 0; a--) {
            mul(c, c, c);
            if (a != 2 && a != 4) mul(c, c, in);
        }
        System.arraycopy(c, 0, o, 0, 16);
    }

    /** X25519(scalar, u) -> 32 bytes. */
    public static byte[] x25519(byte[] scalar, byte[] u) {
        byte[] z = Arrays.copyOf(scalar, 32);
        z[31] = (byte) ((z[31] & 127) | 64);
        z[0] &= (byte) 248;
        long[] x = new long[16];
        unpack(x, u);
        long[] a = new long[16], b = Arrays.copyOf(x, 16), c = new long[16], d = new long[16];
        long[] e = new long[16], f = new long[16];
        a[0] = 1;
        d[0] = 1;
        for (int i = 254; i >= 0; --i) {
            int r = ((z[i >>> 3] & 0xff) >>> (i & 7)) & 1;
            sel(a, b, r);
            sel(c, d, r);
            add(e, a, c);
            sub(a, a, c);
            add(c, b, d);
            sub(b, b, d);
            mul(d, e, e);
            mul(f, a, a);
            mul(a, c, a);
            mul(c, b, e);
            add(e, a, c);
            sub(a, a, c);
            mul(b, a, a);
            sub(c, d, f);
            mul(a, c, C121665);
            add(a, a, d);
            mul(c, c, a);
            mul(a, d, f);
            mul(d, b, x);
            mul(b, e, e);
            sel(a, b, r);
            sel(c, d, r);
        }
        long[] ci = new long[16];
        inv(ci, c);
        long[] res = new long[16];
        mul(res, a, ci);
        byte[] out = new byte[32];
        pack(out, res);
        return out;
    }

    private static final byte[] BASE = new byte[32];

    static {
        BASE[0] = 9;
    }

    public static byte[] publicKey(byte[] priv) {
        return x25519(priv, BASE);
    }

    public static byte[] newPrivateKey() {
        byte[] k = new byte[32];
        RNG.nextBytes(k);
        k[0] &= (byte) 248;
        k[31] = (byte) ((k[31] & 127) | 64);
        return k;
    }

    public static void randomBytes(byte[] b) {
        RNG.nextBytes(b);
    }

    // ------------------------------------------------------------- ChaCha20

    private static int rotl(int v, int c) {
        return (v << c) | (v >>> (32 - c));
    }

    private static int le32(byte[] b, int o) {
        return (b[o] & 0xff) | ((b[o + 1] & 0xff) << 8) | ((b[o + 2] & 0xff) << 16) | ((b[o + 3] & 0xff) << 24);
    }

    private static void putLe32(byte[] b, int o, int v) {
        b[o] = (byte) v;
        b[o + 1] = (byte) (v >>> 8);
        b[o + 2] = (byte) (v >>> 16);
        b[o + 3] = (byte) (v >>> 24);
    }

    private static void chachaBlock(int[] key, int counter, int[] nonce, byte[] out) {
        int x0 = 0x61707865, x1 = 0x3320646e, x2 = 0x79622d32, x3 = 0x6b206574;
        int x4 = key[0], x5 = key[1], x6 = key[2], x7 = key[3];
        int x8 = key[4], x9 = key[5], x10 = key[6], x11 = key[7];
        int x12 = counter, x13 = nonce[0], x14 = nonce[1], x15 = nonce[2];
        int j0 = x0, j1 = x1, j2 = x2, j3 = x3, j4 = x4, j5 = x5, j6 = x6, j7 = x7;
        int j8 = x8, j9 = x9, j10 = x10, j11 = x11, j12 = x12, j13 = x13, j14 = x14, j15 = x15;
        for (int i = 0; i < 10; i++) {
            x0 += x4; x12 = rotl(x12 ^ x0, 16); x8 += x12; x4 = rotl(x4 ^ x8, 12);
            x0 += x4; x12 = rotl(x12 ^ x0, 8); x8 += x12; x4 = rotl(x4 ^ x8, 7);
            x1 += x5; x13 = rotl(x13 ^ x1, 16); x9 += x13; x5 = rotl(x5 ^ x9, 12);
            x1 += x5; x13 = rotl(x13 ^ x1, 8); x9 += x13; x5 = rotl(x5 ^ x9, 7);
            x2 += x6; x14 = rotl(x14 ^ x2, 16); x10 += x14; x6 = rotl(x6 ^ x10, 12);
            x2 += x6; x14 = rotl(x14 ^ x2, 8); x10 += x14; x6 = rotl(x6 ^ x10, 7);
            x3 += x7; x15 = rotl(x15 ^ x3, 16); x11 += x15; x7 = rotl(x7 ^ x11, 12);
            x3 += x7; x15 = rotl(x15 ^ x3, 8); x11 += x15; x7 = rotl(x7 ^ x11, 7);
            x0 += x5; x15 = rotl(x15 ^ x0, 16); x10 += x15; x5 = rotl(x5 ^ x10, 12);
            x0 += x5; x15 = rotl(x15 ^ x0, 8); x10 += x15; x5 = rotl(x5 ^ x10, 7);
            x1 += x6; x12 = rotl(x12 ^ x1, 16); x11 += x12; x6 = rotl(x6 ^ x11, 12);
            x1 += x6; x12 = rotl(x12 ^ x1, 8); x11 += x12; x6 = rotl(x6 ^ x11, 7);
            x2 += x7; x13 = rotl(x13 ^ x2, 16); x8 += x13; x7 = rotl(x7 ^ x8, 12);
            x2 += x7; x13 = rotl(x13 ^ x2, 8); x8 += x13; x7 = rotl(x7 ^ x8, 7);
            x3 += x4; x14 = rotl(x14 ^ x3, 16); x9 += x14; x4 = rotl(x4 ^ x9, 12);
            x3 += x4; x14 = rotl(x14 ^ x3, 8); x9 += x14; x4 = rotl(x4 ^ x9, 7);
        }
        putLe32(out, 0, x0 + j0); putLe32(out, 4, x1 + j1); putLe32(out, 8, x2 + j2); putLe32(out, 12, x3 + j3);
        putLe32(out, 16, x4 + j4); putLe32(out, 20, x5 + j5); putLe32(out, 24, x6 + j6); putLe32(out, 28, x7 + j7);
        putLe32(out, 32, x8 + j8); putLe32(out, 36, x9 + j9); putLe32(out, 40, x10 + j10); putLe32(out, 44, x11 + j11);
        putLe32(out, 48, x12 + j12); putLe32(out, 52, x13 + j13); putLe32(out, 56, x14 + j14); putLe32(out, 60, x15 + j15);
    }

    private static int[] keyWords(byte[] key) {
        int[] k = new int[8];
        for (int i = 0; i < 8; i++) k[i] = le32(key, i * 4);
        return k;
    }

    /** WireGuard nonce: 32 zero bits followed by a 64-bit little-endian counter. */
    private static int[] wgNonce(long counter) {
        return new int[]{0, (int) counter, (int) (counter >>> 32)};
    }

    private static void chachaXor(int[] key, int[] nonce, int startCounter, byte[] in, int inOff, byte[] out, int outOff, int len) {
        byte[] block = new byte[64];
        int ctr = startCounter;
        int done = 0;
        while (done < len) {
            chachaBlock(key, ctr++, nonce, block);
            int n = Math.min(64, len - done);
            for (int i = 0; i < n; i++) out[outOff + done + i] = (byte) (in[inOff + done + i] ^ block[i]);
            done += n;
        }
    }

    // ------------------------------------------------------------- Poly1305

    private static long u32(byte[] b, int o) {
        return le32(b, o) & 0xffffffffL;
    }

    private static final class Poly {
        final long r0, r1, r2, r3, r4, s1, s2, s3, s4;
        final long pad0, pad1, pad2, pad3;
        long h0, h1, h2, h3, h4;
        final byte[] buf = new byte[16];
        int bufLen = 0;

        Poly(byte[] k) {
            r0 = u32(k, 0) & 0x3ffffff;
            r1 = (u32(k, 3) >>> 2) & 0x3ffff03;
            r2 = (u32(k, 6) >>> 4) & 0x3ffc0ff;
            r3 = (u32(k, 9) >>> 6) & 0x3f03fff;
            r4 = (u32(k, 12) >>> 8) & 0x00fffff;
            s1 = r1 * 5; s2 = r2 * 5; s3 = r3 * 5; s4 = r4 * 5;
            pad0 = u32(k, 16); pad1 = u32(k, 20); pad2 = u32(k, 24); pad3 = u32(k, 28);
        }

        private void block(byte[] m, int o, long hibit) {
            final long mask = 0x3ffffff;
            h0 += u32(m, o) & mask;
            h1 += (u32(m, o + 3) >>> 2) & mask;
            h2 += (u32(m, o + 6) >>> 4) & mask;
            h3 += (u32(m, o + 9) >>> 6) & mask;
            h4 += (u32(m, o + 12) >>> 8) | hibit;
            long d0 = h0 * r0 + h1 * s4 + h2 * s3 + h3 * s2 + h4 * s1;
            long d1 = h0 * r1 + h1 * r0 + h2 * s4 + h3 * s3 + h4 * s2;
            long d2 = h0 * r2 + h1 * r1 + h2 * r0 + h3 * s4 + h4 * s3;
            long d3 = h0 * r3 + h1 * r2 + h2 * r1 + h3 * r0 + h4 * s4;
            long d4 = h0 * r4 + h1 * r3 + h2 * r2 + h3 * r1 + h4 * r0;
            long c = d0 >>> 26; h0 = d0 & mask;
            d1 += c; c = d1 >>> 26; h1 = d1 & mask;
            d2 += c; c = d2 >>> 26; h2 = d2 & mask;
            d3 += c; c = d3 >>> 26; h3 = d3 & mask;
            d4 += c; c = d4 >>> 26; h4 = d4 & mask;
            h0 += c * 5; c = h0 >>> 26; h0 &= mask;
            h1 += c;
        }

        void update(byte[] m, int off, int len) {
            int i = 0;
            if (bufLen > 0) {
                int n = Math.min(16 - bufLen, len);
                System.arraycopy(m, off, buf, bufLen, n);
                bufLen += n;
                i += n;
                if (bufLen < 16) return;
                block(buf, 0, 1L << 24);
                bufLen = 0;
            }
            while (len - i >= 16) {
                block(m, off + i, 1L << 24);
                i += 16;
            }
            if (i < len) {
                System.arraycopy(m, off + i, buf, 0, len - i);
                bufLen = len - i;
            }
        }

        /** Pads the current input to a 16-byte boundary with zeros (AEAD construction). */
        void pad16() {
            if (bufLen > 0) {
                Arrays.fill(buf, bufLen, 16, (byte) 0);
                block(buf, 0, 1L << 24);
                bufLen = 0;
            }
        }

        byte[] finish() {
            final long mask = 0x3ffffff;
            if (bufLen > 0) {
                buf[bufLen] = 1;
                Arrays.fill(buf, bufLen + 1, 16, (byte) 0);
                block(buf, 0, 0);
                bufLen = 0;
            }
            long c = h1 >>> 26; h1 &= mask;
            h2 += c; c = h2 >>> 26; h2 &= mask;
            h3 += c; c = h3 >>> 26; h3 &= mask;
            h4 += c; c = h4 >>> 26; h4 &= mask;
            h0 += c * 5; c = h0 >>> 26; h0 &= mask;
            h1 += c;
            long g0 = h0 + 5; c = g0 >>> 26; g0 &= mask;
            long g1 = h1 + c; c = g1 >>> 26; g1 &= mask;
            long g2 = h2 + c; c = g2 >>> 26; g2 &= mask;
            long g3 = h3 + c; c = g3 >>> 26; g3 &= mask;
            long g4 = h4 + c - (1L << 26);
            long sel = (g4 >>> 63) - 1; // all ones when g4 >= 0 (h >= p): use g
            h0 = (h0 & ~sel) | (g0 & sel);
            h1 = (h1 & ~sel) | (g1 & sel);
            h2 = (h2 & ~sel) | (g2 & sel);
            h3 = (h3 & ~sel) | (g3 & sel);
            h4 = (h4 & ~sel) | (g4 & sel);
            long f0 = (h0 | (h1 << 26)) & 0xffffffffL;
            long f1 = ((h1 >>> 6) | (h2 << 20)) & 0xffffffffL;
            long f2 = ((h2 >>> 12) | (h3 << 14)) & 0xffffffffL;
            long f3 = ((h3 >>> 18) | (h4 << 8)) & 0xffffffffL;
            long f = f0 + pad0; f0 = f & 0xffffffffL;
            f = f1 + pad1 + (f >>> 32); f1 = f & 0xffffffffL;
            f = f2 + pad2 + (f >>> 32); f2 = f & 0xffffffffL;
            f = f3 + pad3 + (f >>> 32); f3 = f & 0xffffffffL;
            byte[] tag = new byte[16];
            putLe32(tag, 0, (int) f0);
            putLe32(tag, 4, (int) f1);
            putLe32(tag, 8, (int) f2);
            putLe32(tag, 12, (int) f3);
            return tag;
        }
    }

    private static byte[] aeadTag(byte[] polyKey, byte[] aad, byte[] ct, int ctOff, int ctLen) {
        Poly p = new Poly(polyKey);
        int aadLen = aad == null ? 0 : aad.length;
        if (aadLen > 0) {
            p.update(aad, 0, aadLen);
            p.pad16();
        }
        p.update(ct, ctOff, ctLen);
        p.pad16();
        byte[] lens = new byte[16];
        putLe32(lens, 0, aadLen);
        putLe32(lens, 8, ctLen);
        p.update(lens, 0, 16);
        return p.finish();
    }

    /**
     * ChaCha20-Poly1305 seal. Writes ciphertext + 16-byte tag into out[outOff..].
     */
    public static void seal(byte[] key, long counter, byte[] aad, byte[] in, int inOff, int len, byte[] out, int outOff) {
        int[] k = keyWords(key);
        int[] n = wgNonce(counter);
        byte[] polyKey = new byte[64];
        chachaBlock(k, 0, n, polyKey);
        chachaXor(k, n, 1, in, inOff, out, outOff, len);
        byte[] tag = aeadTag(Arrays.copyOf(polyKey, 32), aad, out, outOff, len);
        System.arraycopy(tag, 0, out, outOff + len, 16);
    }

    public static byte[] seal(byte[] key, long counter, byte[] aad, byte[] plain) {
        byte[] out = new byte[plain.length + 16];
        seal(key, counter, aad, plain, 0, plain.length, out, 0);
        return out;
    }

    /**
     * ChaCha20-Poly1305 open. in[inOff..inOff+len) is ciphertext+tag. Returns false on bad tag.
     */
    public static boolean open(byte[] key, long counter, byte[] aad, byte[] in, int inOff, int len, byte[] out, int outOff) {
        if (len < 16) return false;
        int ctLen = len - 16;
        int[] k = keyWords(key);
        int[] n = wgNonce(counter);
        byte[] polyKey = new byte[64];
        chachaBlock(k, 0, n, polyKey);
        byte[] tag = aeadTag(Arrays.copyOf(polyKey, 32), aad, in, inOff, ctLen);
        int diff = 0;
        for (int i = 0; i < 16; i++) diff |= tag[i] ^ in[inOff + ctLen + i];
        if (diff != 0) return false;
        chachaXor(k, n, 1, in, inOff, out, outOff, ctLen);
        return true;
    }

    public static byte[] open(byte[] key, long counter, byte[] aad, byte[] sealed) {
        if (sealed.length < 16) return null;
        byte[] out = new byte[sealed.length - 16];
        return open(key, counter, aad, sealed, 0, sealed.length, out, 0) ? out : null;
    }

    /** HChaCha20: derives a 32-byte subkey from a key and the first 16 bytes of a nonce. */
    public static byte[] hchacha20(byte[] key, byte[] nonce, int nonceOff) {
        int[] k = keyWords(key);
        int x0 = 0x61707865, x1 = 0x3320646e, x2 = 0x79622d32, x3 = 0x6b206574;
        int x4 = k[0], x5 = k[1], x6 = k[2], x7 = k[3], x8 = k[4], x9 = k[5], x10 = k[6], x11 = k[7];
        int x12 = le32(nonce, nonceOff), x13 = le32(nonce, nonceOff + 4);
        int x14 = le32(nonce, nonceOff + 8), x15 = le32(nonce, nonceOff + 12);
        for (int i = 0; i < 10; i++) {
            x0 += x4; x12 = rotl(x12 ^ x0, 16); x8 += x12; x4 = rotl(x4 ^ x8, 12);
            x0 += x4; x12 = rotl(x12 ^ x0, 8); x8 += x12; x4 = rotl(x4 ^ x8, 7);
            x1 += x5; x13 = rotl(x13 ^ x1, 16); x9 += x13; x5 = rotl(x5 ^ x9, 12);
            x1 += x5; x13 = rotl(x13 ^ x1, 8); x9 += x13; x5 = rotl(x5 ^ x9, 7);
            x2 += x6; x14 = rotl(x14 ^ x2, 16); x10 += x14; x6 = rotl(x6 ^ x10, 12);
            x2 += x6; x14 = rotl(x14 ^ x2, 8); x10 += x14; x6 = rotl(x6 ^ x10, 7);
            x3 += x7; x15 = rotl(x15 ^ x3, 16); x11 += x15; x7 = rotl(x7 ^ x11, 12);
            x3 += x7; x15 = rotl(x15 ^ x3, 8); x11 += x15; x7 = rotl(x7 ^ x11, 7);
            x0 += x5; x15 = rotl(x15 ^ x0, 16); x10 += x15; x5 = rotl(x5 ^ x10, 12);
            x0 += x5; x15 = rotl(x15 ^ x0, 8); x10 += x15; x5 = rotl(x5 ^ x10, 7);
            x1 += x6; x12 = rotl(x12 ^ x1, 16); x11 += x12; x6 = rotl(x6 ^ x11, 12);
            x1 += x6; x12 = rotl(x12 ^ x1, 8); x11 += x12; x6 = rotl(x6 ^ x11, 7);
            x2 += x7; x13 = rotl(x13 ^ x2, 16); x8 += x13; x7 = rotl(x7 ^ x8, 12);
            x2 += x7; x13 = rotl(x13 ^ x2, 8); x8 += x13; x7 = rotl(x7 ^ x8, 7);
            x3 += x4; x14 = rotl(x14 ^ x3, 16); x9 += x14; x4 = rotl(x4 ^ x9, 12);
            x3 += x4; x14 = rotl(x14 ^ x3, 8); x9 += x14; x4 = rotl(x4 ^ x9, 7);
        }
        byte[] out = new byte[32];
        putLe32(out, 0, x0); putLe32(out, 4, x1); putLe32(out, 8, x2); putLe32(out, 12, x3);
        putLe32(out, 16, x12); putLe32(out, 20, x13); putLe32(out, 24, x14); putLe32(out, 28, x15);
        return out;
    }

    /** XChaCha20-Poly1305 open with a 24-byte nonce. Returns null on a bad tag. */
    public static byte[] xopen(byte[] key, byte[] nonce24, byte[] aad, byte[] sealed) {
        byte[] sub = hchacha20(key, nonce24, 0);
        long counter = (le32(nonce24, 16) & 0xffffffffL) | ((long) le32(nonce24, 20) << 32);
        return open(sub, counter, aad, sealed);
    }

    /** XChaCha20-Poly1305 seal with a 24-byte nonce (used by tests). */
    public static byte[] xseal(byte[] key, byte[] nonce24, byte[] aad, byte[] plain) {
        byte[] sub = hchacha20(key, nonce24, 0);
        long counter = (le32(nonce24, 16) & 0xffffffffL) | ((long) le32(nonce24, 20) << 32);
        return seal(sub, counter, aad, plain);
    }

    /** Exposed for tests: raw RFC 8439 encryption with a 96-bit nonce. */
    static byte[] sealRfc(byte[] key, byte[] nonce12, byte[] aad, byte[] plain) {
        int[] k = keyWords(key);
        int[] n = {le32(nonce12, 0), le32(nonce12, 4), le32(nonce12, 8)};
        byte[] polyKey = new byte[64];
        chachaBlock(k, 0, n, polyKey);
        byte[] out = new byte[plain.length + 16];
        chachaXor(k, n, 1, plain, 0, out, 0, plain.length);
        byte[] tag = aeadTag(Arrays.copyOf(polyKey, 32), aad, out, 0, plain.length);
        System.arraycopy(tag, 0, out, plain.length, 16);
        return out;
    }

    // --------------------------------------------------------------- BLAKE2s

    private static final int[] IV = {
        0x6A09E667, 0xBB67AE85, 0x3C6EF372, 0xA54FF53A, 0x510E527F, 0x9B05688C, 0x1F83D9AB, 0x5BE0CD19,
    };

    private static final byte[][] SIGMA = {
        {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15},
        {14, 10, 4, 8, 9, 15, 13, 6, 1, 12, 0, 2, 11, 7, 5, 3},
        {11, 8, 12, 0, 5, 2, 15, 13, 10, 14, 3, 6, 7, 1, 9, 4},
        {7, 9, 3, 1, 13, 12, 11, 14, 2, 6, 5, 10, 4, 0, 15, 8},
        {9, 0, 5, 7, 2, 4, 10, 15, 14, 1, 11, 12, 6, 8, 3, 13},
        {2, 12, 6, 10, 0, 11, 8, 3, 4, 13, 7, 5, 15, 14, 1, 9},
        {12, 5, 1, 15, 14, 13, 4, 10, 0, 7, 6, 3, 9, 2, 8, 11},
        {13, 11, 7, 14, 12, 1, 3, 9, 5, 0, 15, 4, 8, 6, 2, 10},
        {6, 15, 14, 9, 11, 3, 0, 8, 12, 2, 13, 7, 1, 4, 10, 5},
        {10, 2, 8, 4, 7, 6, 1, 5, 15, 11, 9, 14, 3, 12, 13, 0},
    };

    private static void b2Compress(int[] h, byte[] block, int off, long t, boolean last) {
        int[] v = new int[16];
        int[] m = new int[16];
        for (int i = 0; i < 16; i++) m[i] = le32(block, off + i * 4);
        System.arraycopy(h, 0, v, 0, 8);
        System.arraycopy(IV, 0, v, 8, 8);
        v[12] ^= (int) t;
        v[13] ^= (int) (t >>> 32);
        if (last) v[14] = ~v[14];
        for (int r = 0; r < 10; r++) {
            byte[] s = SIGMA[r];
            g(v, 0, 4, 8, 12, m[s[0]], m[s[1]]);
            g(v, 1, 5, 9, 13, m[s[2]], m[s[3]]);
            g(v, 2, 6, 10, 14, m[s[4]], m[s[5]]);
            g(v, 3, 7, 11, 15, m[s[6]], m[s[7]]);
            g(v, 0, 5, 10, 15, m[s[8]], m[s[9]]);
            g(v, 1, 6, 11, 12, m[s[10]], m[s[11]]);
            g(v, 2, 7, 8, 13, m[s[12]], m[s[13]]);
            g(v, 3, 4, 9, 14, m[s[14]], m[s[15]]);
        }
        for (int i = 0; i < 8; i++) h[i] ^= v[i] ^ v[i + 8];
    }

    private static void g(int[] v, int a, int b, int c, int d, int x, int y) {
        v[a] = v[a] + v[b] + x;
        v[d] = Integer.rotateRight(v[d] ^ v[a], 16);
        v[c] = v[c] + v[d];
        v[b] = Integer.rotateRight(v[b] ^ v[c], 12);
        v[a] = v[a] + v[b] + y;
        v[d] = Integer.rotateRight(v[d] ^ v[a], 8);
        v[c] = v[c] + v[d];
        v[b] = Integer.rotateRight(v[b] ^ v[c], 7);
    }

    /** BLAKE2s with output length [outLen] (1..32), optional [key] (0..32 bytes), over the concatenation of [parts]. */
    public static byte[] blake2s(int outLen, byte[] key, byte[]... parts) {
        int kk = key == null ? 0 : key.length;
        int[] h = IV.clone();
        h[0] ^= 0x01010000 ^ (kk << 8) ^ outLen;
        int total = 0;
        for (byte[] p : parts) total += p.length;
        byte[] data = new byte[(kk > 0 ? 64 : 0) + total];
        int pos = 0;
        if (kk > 0) {
            System.arraycopy(key, 0, data, 0, kk);
            pos = 64;
        }
        for (byte[] p : parts) {
            System.arraycopy(p, 0, data, pos, p.length);
            pos += p.length;
        }
        int n = data.length;
        long t = 0;
        int off = 0;
        if (n == 0) {
            b2Compress(h, new byte[64], 0, 0, true);
        } else {
            while (n - off > 64) {
                t += 64;
                b2Compress(h, data, off, t, false);
                off += 64;
            }
            byte[] last = new byte[64];
            int rem = n - off;
            System.arraycopy(data, off, last, 0, rem);
            t += rem;
            b2Compress(h, last, 0, t, true);
        }
        byte[] full = new byte[32];
        for (int i = 0; i < 8; i++) putLe32(full, i * 4, h[i]);
        return Arrays.copyOf(full, outLen);
    }

    public static byte[] hash(byte[]... parts) {
        return blake2s(32, null, parts);
    }

    public static byte[] mac(byte[] key, byte[] data) {
        return blake2s(16, key, data);
    }

    public static byte[] hmac(byte[] key, byte[]... parts) {
        byte[] k = new byte[64];
        System.arraycopy(key, 0, k, 0, key.length);
        byte[] ipad = new byte[64];
        byte[] opad = new byte[64];
        for (int i = 0; i < 64; i++) {
            ipad[i] = (byte) (k[i] ^ 0x36);
            opad[i] = (byte) (k[i] ^ 0x5c);
        }
        byte[][] inner = new byte[parts.length + 1][];
        inner[0] = ipad;
        System.arraycopy(parts, 0, inner, 1, parts.length);
        byte[] ih = hash(inner);
        return hash(opad, ih);
    }

    /** Noise KDF: returns [n] 32-byte outputs. */
    public static byte[][] kdf(int n, byte[] chainKey, byte[] input) {
        byte[] t0 = hmac(chainKey, input);
        byte[][] out = new byte[n][];
        byte[] prev = new byte[0];
        for (int i = 0; i < n; i++) {
            prev = hmac(t0, prev, new byte[]{(byte) (i + 1)});
            out[i] = prev;
        }
        return out;
    }
}
