package com.netwatch.monitor.wg;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * A minimal WireGuard client (initiator only, one peer) on top of a UDP socket.
 * Plain IP packets go in through {@link #send}; decrypted IP packets come out through
 * {@link Listener#onPacket}. Implements the Noise_IKpsk2 handshake, transport data,
 * replay protection, rekeying and keepalives.
 */
public final class WgTunnel {

    public interface Listener {
        /** A decrypted IP packet arrived from the server. */
        void onPacket(byte[] buf, int off, int len);

        /** Called when the connected state changes. */
        void onStatus(boolean connected, String message);

        /** Must exclude the socket from the VPN (VpnService.protect). */
        void protect(DatagramSocket socket);
    }

    private static final byte[] CONSTRUCTION = "Noise_IKpsk2_25519_ChaChaPoly_BLAKE2s".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] IDENTIFIER = "WireGuard v1 zx2c4 Jason@zx2c4.com".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] LABEL_MAC1 = "mac1----".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] LABEL_COOKIE = "cookie--".getBytes(StandardCharsets.US_ASCII);
    private static final long COOKIE_LIFETIME_MS = 120_000;

    static long rekeyAfterMs = 120_000;
    static long rejectAfterMs = 180_000;
    static final long REKEY_TIMEOUT_MS = 5_000;
    static final long KEEPALIVE_TIMEOUT_MS = 10_000;
    private static final long REJECT_AFTER_MESSAGES = Long.MAX_VALUE - (1L << 13);
    private static final int MAX_QUEUE = 256;

    private final byte[] staticPriv;
    private final byte[] staticPub;
    private final byte[] peerPub;
    private final byte[] psk;
    private final byte[] mac1Key;
    private final byte[] cookieKey;
    private final byte[] staticShared;
    private final InetSocketAddress[] endpoints;
    private volatile int endpointIndex;
    private volatile InetSocketAddress endpoint;
    private volatile boolean awaitingReply;
    private final int keepaliveMs;
    private final Listener listener;
    private final SecureRandom rng = new SecureRandom();

    private DatagramSocket socket;
    private volatile boolean running;
    private Thread rxThread;
    private Thread timerThread;

    private final Object hsLock = new Object();
    private byte[] hsChain;
    private byte[] hsHash;
    private byte[] hsEphPriv;
    private int hsLocalIndex;
    private volatile long hsSentAt;
    private long lastTimestampNs;

    private volatile Keypair current;
    private volatile Keypair previous;
    private volatile long lastSent;
    private volatile long lastReceived;
    private volatile long lastHandshake;
    private volatile boolean connectedReported;
    private final ArrayDeque<byte[]> queue = new ArrayDeque<>();

    public final AtomicLong txBytes = new AtomicLong();
    public final AtomicLong rxBytes = new AtomicLong();

    // Busy-server ("under load") cookie handling.
    private byte[] lastMac1;
    private volatile byte[] cookie;
    private volatile long cookieAt;

    // Diagnostics.
    public final AtomicInteger initiationsSent = new AtomicInteger();
    public final AtomicInteger responsesReceived = new AtomicInteger();
    public final AtomicInteger cookiesReceived = new AtomicInteger();
    public final AtomicInteger dataReceived = new AtomicInteger();
    public final AtomicInteger rejectedReceived = new AtomicInteger();
    public volatile long lastReceivedAny;
    public volatile String lastError = "";
    public volatile String repliedFrom = "";

    private static final class Keypair {
        final byte[] sendKey;
        final byte[] recvKey;
        final int localIndex;
        final int remoteIndex;
        final long created;
        final AtomicLong sendCounter = new AtomicLong();
        final Replay replay = new Replay();

        Keypair(byte[] s, byte[] r, int li, int ri, long created) {
            sendKey = s;
            recvKey = r;
            localIndex = li;
            remoteIndex = ri;
            this.created = created;
        }
    }

    /** 2048-packet sliding replay window. */
    private static final class Replay {
        private static final int WINDOW = 2048;
        private long max = -1;
        private final long[] bits = new long[WINDOW / 64];

        private boolean get(long c) {
            int i = (int) (c % WINDOW);
            return (bits[i >>> 6] & (1L << (i & 63))) != 0;
        }

        private void set(long c, boolean v) {
            int i = (int) (c % WINDOW);
            if (v) bits[i >>> 6] |= (1L << (i & 63));
            else bits[i >>> 6] &= ~(1L << (i & 63));
        }

        synchronized boolean accept(long c) {
            if (c < 0 || c >= REJECT_AFTER_MESSAGES) return false;
            if (c > max) {
                long diff = c - max;
                if (diff >= WINDOW) {
                    Arrays.fill(bits, 0);
                } else {
                    for (long k = max + 1; k < c; k++) set(k, false);
                }
                set(c, true);
                max = c;
                return true;
            }
            if (max - c >= WINDOW) return false;
            if (get(c)) return false;
            set(c, true);
            return true;
        }
    }

    public WgTunnel(byte[] privateKey, byte[] peerPublicKey, byte[] presharedKey, InetSocketAddress endpoint,
                    int persistentKeepaliveSec, Listener listener) {
        this(privateKey, peerPublicKey, presharedKey, new InetSocketAddress[]{endpoint}, persistentKeepaliveSec, listener);
    }

    /** Several candidate addresses (e.g. all IPs behind a hostname): tried in turn until one answers. */
    public WgTunnel(byte[] privateKey, byte[] peerPublicKey, byte[] presharedKey, InetSocketAddress[] endpoints,
                    int persistentKeepaliveSec, Listener listener) {
        this.staticPriv = privateKey.clone();
        this.staticPub = WgCrypto.publicKey(staticPriv);
        this.peerPub = peerPublicKey.clone();
        this.psk = presharedKey == null ? new byte[32] : presharedKey.clone();
        this.mac1Key = WgCrypto.hash(LABEL_MAC1, peerPub);
        this.cookieKey = WgCrypto.hash(LABEL_COOKIE, peerPub);
        this.staticShared = WgCrypto.x25519(staticPriv, peerPub);
        this.endpoints = endpoints.clone();
        this.endpoint = endpoints[0];
        this.keepaliveMs = Math.max(0, persistentKeepaliveSec) * 1000;
        this.listener = listener;
    }

    public void start() throws IOException {
        socket = new DatagramSocket();
        listener.protect(socket);
        running = true;
        rxThread = new Thread(this::receiveLoop, "wg-rx");
        rxThread.setDaemon(true);
        rxThread.start();
        timerThread = new Thread(this::timerLoop, "wg-timer");
        timerThread.setDaemon(true);
        timerThread.start();
        initiate();
    }

    public void stop() {
        running = false;
        if (socket != null) socket.close();
        if (timerThread != null) timerThread.interrupt();
        current = null;
        previous = null;
    }

    private static String text(InetSocketAddress a) {
        return a.getAddress() != null ? a.getAddress().getHostAddress() + ":" + a.getPort() : a.toString();
    }

    /** The address currently in use. */
    public String endpointText() {
        return text(endpoint);
    }

    /** How many candidate addresses there are. */
    public int endpointCount() {
        return endpoints.length;
    }

    public boolean isConnected() {
        Keypair kp = current;
        return kp != null && System.currentTimeMillis() - kp.created < rejectAfterMs;
    }

    public long lastHandshakeMs() {
        return lastHandshake;
    }

    // ---------------------------------------------------------------- sending

    /** Encrypts and sends one IP packet (or queues it until the handshake completes). */
    public void send(byte[] pkt, int off, int len) {
        long now = System.currentTimeMillis();
        Keypair kp = current;
        if (kp == null || now - kp.created >= rejectAfterMs) {
            synchronized (queue) {
                if (queue.size() >= MAX_QUEUE) queue.pollFirst();
                queue.addLast(Arrays.copyOfRange(pkt, off, off + len));
            }
            maybeInitiate(now);
            return;
        }
        if (now - kp.created >= rekeyAfterMs) maybeInitiate(now);
        encryptAndSend(kp, pkt, off, len);
    }

    private void encryptAndSend(Keypair kp, byte[] pkt, int off, int len) {
        int padded = (len + 15) & ~15;
        byte[] plain;
        int pOff;
        if (padded == len) {
            plain = pkt;
            pOff = off;
        } else {
            plain = new byte[padded];
            System.arraycopy(pkt, off, plain, 0, len);
            pOff = 0;
        }
        long ctr = kp.sendCounter.getAndIncrement();
        byte[] out = new byte[16 + padded + 16];
        out[0] = 4;
        putLe32(out, 4, kp.remoteIndex);
        putLe64(out, 8, ctr);
        WgCrypto.seal(kp.sendKey, ctr, null, plain, pOff, padded, out, 16);
        if (sendRaw(out)) {
            lastSent = System.currentTimeMillis();
            txBytes.addAndGet(len);
        }
    }

    private void sendKeepalive() {
        Keypair kp = current;
        if (kp != null) encryptAndSend(kp, new byte[0], 0, 0);
    }

    private boolean sendRaw(byte[] b) {
        DatagramSocket s = socket;
        if (s == null || !running) return false;
        try {
            s.send(new DatagramPacket(b, b.length, endpoint));
            return true;
        } catch (IOException e) {
            lastError = e.getClass().getSimpleName() + ": " + e.getMessage();
            return false;
        }
    }

    private void maybeInitiate(long now) {
        if (now - hsSentAt >= REKEY_TIMEOUT_MS) initiate();
    }

    // -------------------------------------------------------------- handshake

    private void initiate() {
        byte[] msg = new byte[148];
        synchronized (hsLock) {
            long now = System.currentTimeMillis();
            if (now - hsSentAt < REKEY_TIMEOUT_MS && hsEphPriv != null) return;
            // The previous attempt got no answer: try the next candidate address.
            if (awaitingReply && current == null && endpoints.length > 1) {
                endpointIndex = (endpointIndex + 1) % endpoints.length;
                endpoint = endpoints[endpointIndex];
            }
            awaitingReply = true;
            byte[] c = WgCrypto.hash(CONSTRUCTION);
            byte[] h = WgCrypto.hash(c, IDENTIFIER);
            h = WgCrypto.hash(h, peerPub);
            byte[] ePriv = WgCrypto.newPrivateKey();
            byte[] ePub = WgCrypto.publicKey(ePriv);
            int idx = rng.nextInt();
            msg[0] = 1;
            putLe32(msg, 4, idx);
            System.arraycopy(ePub, 0, msg, 8, 32);
            c = WgCrypto.kdf(1, c, ePub)[0];
            h = WgCrypto.hash(h, ePub);
            byte[][] ck = WgCrypto.kdf(2, c, WgCrypto.x25519(ePriv, peerPub));
            c = ck[0];
            byte[] encStatic = WgCrypto.seal(ck[1], 0, h, staticPub);
            System.arraycopy(encStatic, 0, msg, 40, 48);
            h = WgCrypto.hash(h, encStatic);
            ck = WgCrypto.kdf(2, c, staticShared);
            c = ck[0];
            byte[] encTs = WgCrypto.seal(ck[1], 0, h, tai64n());
            System.arraycopy(encTs, 0, msg, 88, 28);
            h = WgCrypto.hash(h, encTs);
            byte[] mac1 = WgCrypto.mac(mac1Key, Arrays.copyOf(msg, 116));
            System.arraycopy(mac1, 0, msg, 116, 16);
            lastMac1 = mac1;
            byte[] ck2 = cookie;
            if (ck2 != null && now - cookieAt < COOKIE_LIFETIME_MS) {
                byte[] mac2 = WgCrypto.mac(ck2, Arrays.copyOf(msg, 132));
                System.arraycopy(mac2, 0, msg, 132, 16);
            }
            hsChain = c;
            hsHash = h;
            hsEphPriv = ePriv;
            hsLocalIndex = idx;
            hsSentAt = now;
        }
        initiationsSent.incrementAndGet();
        sendRaw(msg);
    }

    /** Busy server: it sent a cookie we must include (as mac2) in our next initiation. */
    private void handleCookie(byte[] p, int n) {
        if (n != 64) return;
        int receiver = le32(p, 4);
        byte[] mac1;
        synchronized (hsLock) {
            if (receiver != hsLocalIndex || lastMac1 == null) return;
            mac1 = lastMac1;
        }
        byte[] nonce = Arrays.copyOfRange(p, 8, 32);
        byte[] enc = Arrays.copyOfRange(p, 32, 64);
        byte[] c = WgCrypto.xopen(cookieKey, nonce, mac1, enc);
        if (c == null) {
            rejectedReceived.incrementAndGet();
            return;
        }
        cookiesReceived.incrementAndGet();
        cookie = c;
        cookieAt = System.currentTimeMillis();
        // Retry soon (with mac2) instead of waiting the full retry timeout.
        synchronized (hsLock) {
            hsSentAt = System.currentTimeMillis() - REKEY_TIMEOUT_MS + 1000;
        }
    }

    private void handleResponse(byte[] p, int n) {
        if (n != 92) return;
        int sender = le32(p, 4);
        int receiver = le32(p, 8);
        Keypair kp;
        synchronized (hsLock) {
            if (hsEphPriv == null || receiver != hsLocalIndex) return;
            byte[] eR = Arrays.copyOfRange(p, 12, 44);
            byte[] encEmpty = Arrays.copyOfRange(p, 44, 60);
            byte[] c = WgCrypto.kdf(1, hsChain, eR)[0];
            byte[] h = WgCrypto.hash(hsHash, eR);
            c = WgCrypto.kdf(1, c, WgCrypto.x25519(hsEphPriv, eR))[0];
            c = WgCrypto.kdf(1, c, WgCrypto.x25519(staticPriv, eR))[0];
            byte[][] ctk = WgCrypto.kdf(3, c, psk);
            c = ctk[0];
            h = WgCrypto.hash(h, ctk[1]);
            byte[] empty = WgCrypto.open(ctk[2], 0, h, encEmpty);
            if (empty == null) {
                rejectedReceived.incrementAndGet();
                return;
            }
            responsesReceived.incrementAndGet();
            byte[][] keys = WgCrypto.kdf(2, c, new byte[0]);
            long now = System.currentTimeMillis();
            kp = new Keypair(keys[0], keys[1], hsLocalIndex, sender, now);
            hsEphPriv = null;
            hsChain = null;
            hsHash = null;
            previous = current;
            current = kp;
            lastHandshake = now;
            lastReceived = now;
        }
        // Confirm the session to the responder, then flush anything waiting.
        byte[][] pending;
        synchronized (queue) {
            pending = queue.toArray(new byte[0][]);
            queue.clear();
        }
        if (pending.length == 0) {
            sendKeepalive();
        } else {
            for (byte[] b : pending) encryptAndSend(kp, b, 0, b.length);
        }
        reportStatus();
    }

    private byte[] tai64n() {
        long ns = System.currentTimeMillis() * 1_000_000L;
        if (ns <= lastTimestampNs) ns = lastTimestampNs + 1;
        lastTimestampNs = ns;
        byte[] t = new byte[12];
        putBe64(t, 0, 0x400000000000000aL + ns / 1_000_000_000L);
        putBe32(t, 8, (int) (ns % 1_000_000_000L));
        return t;
    }

    // -------------------------------------------------------------- receiving

    private void receiveLoop() {
        byte[] buf = new byte[65536];
        DatagramPacket dp = new DatagramPacket(buf, buf.length);
        while (running) {
            try {
                dp.setLength(buf.length);
                socket.receive(dp);
            } catch (IOException e) {
                if (!running) break;
                continue;
            }
            int n = dp.getLength();
            if (n < 4) continue;
            lastReceivedAny = System.currentTimeMillis();
            awaitingReply = false;
            if (dp.getSocketAddress() instanceof InetSocketAddress) {
                InetSocketAddress from = (InetSocketAddress) dp.getSocketAddress();
                repliedFrom = text(from);
                // Stick to the address that answered.
                for (int i = 0; i < endpoints.length; i++) {
                    if (endpoints[i].equals(from)) {
                        endpointIndex = i;
                        endpoint = endpoints[i];
                    }
                }
            }
            int type = buf[0] & 0xff;
            try {
                if (type == 4 && n >= 32) {
                    handleData(buf, n);
                } else if (type == 2) {
                    handleResponse(buf, n);
                } else if (type == 3) {
                    handleCookie(buf, n);
                } else {
                    rejectedReceived.incrementAndGet();
                }
            } catch (RuntimeException e) {
                // malformed packet: drop
            }
        }
    }

    private void handleData(byte[] buf, int n) {
        int receiver = le32(buf, 4);
        Keypair kp = current;
        if (kp == null || kp.localIndex != receiver) {
            kp = previous;
            if (kp == null || kp.localIndex != receiver) return;
        }
        long now = System.currentTimeMillis();
        if (now - kp.created >= rejectAfterMs) return;
        long ctr = le64(buf, 8);
        byte[] out = new byte[n - 32];
        if (!WgCrypto.open(kp.recvKey, ctr, null, buf, 16, n - 16, out, 0)) {
            rejectedReceived.incrementAndGet();
            return;
        }
        if (!kp.replay.accept(ctr)) return;
        lastReceived = now;
        dataReceived.incrementAndGet();
        if (out.length == 0) return; // keepalive
        int version = (out[0] & 0xff) >>> 4;
        int len;
        if (version == 4 && out.length >= 20) {
            len = ((out[2] & 0xff) << 8) | (out[3] & 0xff);
        } else if (version == 6 && out.length >= 40) {
            len = 40 + (((out[4] & 0xff) << 8) | (out[5] & 0xff));
        } else {
            return;
        }
        if (len > out.length || len <= 0) return;
        rxBytes.addAndGet(len);
        listener.onPacket(out, 0, len);
    }

    // ----------------------------------------------------------------- timers

    private void timerLoop() {
        while (running) {
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                if (!running) break;
            }
            long now = System.currentTimeMillis();
            Keypair kp = current;
            boolean needHandshake = kp == null || now - kp.created >= rekeyAfterMs;
            if (needHandshake && now - hsSentAt >= REKEY_TIMEOUT_MS) initiate();
            if (kp != null && now - kp.created < rejectAfterMs) {
                boolean persistent = keepaliveMs > 0 && now - lastSent >= keepaliveMs;
                boolean passive = lastReceived > lastSent && now - lastReceived >= KEEPALIVE_TIMEOUT_MS;
                if (persistent || passive) sendKeepalive();
            }
            if (kp != null && now - kp.created >= rejectAfterMs * 3) {
                current = null;
                previous = null;
            }
            reportStatus();
        }
    }

    private void reportStatus() {
        boolean c = isConnected();
        if (c != connectedReported) {
            connectedReported = c;
            listener.onStatus(c, c ? "Connected" : "Connecting…");
        }
    }

    // ---------------------------------------------------------------- helpers

    static int le32(byte[] b, int o) {
        return (b[o] & 0xff) | ((b[o + 1] & 0xff) << 8) | ((b[o + 2] & 0xff) << 16) | ((b[o + 3] & 0xff) << 24);
    }

    static long le64(byte[] b, int o) {
        return (le32(b, o) & 0xffffffffL) | ((long) le32(b, o + 4) << 32);
    }

    static void putLe32(byte[] b, int o, int v) {
        b[o] = (byte) v;
        b[o + 1] = (byte) (v >>> 8);
        b[o + 2] = (byte) (v >>> 16);
        b[o + 3] = (byte) (v >>> 24);
    }

    static void putLe64(byte[] b, int o, long v) {
        putLe32(b, o, (int) v);
        putLe32(b, o + 4, (int) (v >>> 32));
    }

    static void putBe32(byte[] b, int o, int v) {
        b[o] = (byte) (v >>> 24);
        b[o + 1] = (byte) (v >>> 16);
        b[o + 2] = (byte) (v >>> 8);
        b[o + 3] = (byte) v;
    }

    static void putBe64(byte[] b, int o, long v) {
        putBe32(b, o, (int) (v >>> 32));
        putBe32(b, o + 4, (int) v);
    }
}
