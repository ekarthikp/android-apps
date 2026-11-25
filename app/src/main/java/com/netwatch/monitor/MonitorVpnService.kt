package com.netwatch.monitor

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.OsConstants
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * A local, DNS-only VPN. Only the fake DNS server address is routed into the tunnel, so all
 * other traffic flows normally. Every DNS lookup is attributed to the app that made it, logged,
 * optionally blocked (known trackers) and otherwise forwarded to the real DNS server.
 */
class MonitorVpnService : VpnService() {

    companion object {
        const val ACTION_START = "com.netwatch.monitor.START"
        const val ACTION_STOP = "com.netwatch.monitor.STOP"
        private const val VPN_ADDR = "10.215.173.1"
        private const val DNS_ADDR = "10.215.173.2"
        private const val CHANNEL = "monitor"
        private const val NOTIF_ID = 1
        private const val WEEK_MS = 7L * 24 * 3600 * 1000
    }

    private var tun: ParcelFileDescriptor? = null
    private var reader: Thread? = null
    private var pool: ExecutorService? = null

    @Volatile
    private var running = false

    private lateinit var db: LookupDb
    private lateinit var cm: ConnectivityManager
    private lateinit var resolver: AppResolver

    private val recentKeys = ConcurrentHashMap<String, Long>()

    @Volatile
    private var upstream: List<InetAddress> = emptyList()

    @Volatile
    private var upstreamAt = 0L

    override fun onCreate() {
        super.onCreate()
        db = LookupDb.get(this)
        cm = getSystemService(ConnectivityManager::class.java)
        resolver = AppResolver(this)
        VpnState.load(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopVpn()
            stopSelf()
            return START_NOT_STICKY
        }
        startVpn()
        return START_STICKY
    }

    private fun startVpn() {
        if (running) return
        refreshUpstream(force = true)
        val builder = Builder()
            .setSession("NetWatch")
            .setMtu(4096)
            .addAddress(VPN_ADDR, 32)
            .addRoute(DNS_ADDR, 32)
            .addDnsServer(DNS_ADDR)
            .setBlocking(true)
        if (Build.VERSION.SDK_INT >= 29) builder.setMetered(false)
        try {
            builder.addDisallowedApplication(packageName)
        } catch (e: Exception) {
            // ignore
        }
        val pfd = try {
            builder.establish()
        } catch (e: Exception) {
            null
        }
        if (pfd == null) {
            VpnState.running.value = false
            stopSelf()
            return
        }
        tun = pfd
        running = true
        VpnState.running.value = true
        goForeground()
        val executor = Executors.newFixedThreadPool(8)
        pool = executor
        executor.execute {
            try {
                db.prune(System.currentTimeMillis() - WEEK_MS)
            } catch (e: Exception) {
                // ignore
            }
        }
        reader = Thread({ readLoop(pfd) }, "netwatch-tun").apply {
            isDaemon = true
            start()
        }
    }

    private fun readLoop(pfd: ParcelFileDescriptor) {
        val input = FileInputStream(pfd.fileDescriptor)
        val output = FileOutputStream(pfd.fileDescriptor)
        val buf = ByteArray(32767)
        while (running) {
            val n = try {
                input.read(buf)
            } catch (e: Exception) {
                break
            }
            if (n < 0) break
            if (n == 0) continue
            val pkt = Packets.parseIpv4Udp(buf, n) ?: continue
            if (pkt.dstPort != 53) continue
            val p = pool ?: break
            try {
                p.execute { handleQuery(pkt, output) }
            } catch (e: RejectedExecutionException) {
                break
            }
        }
    }

    private fun handleQuery(pkt: Packets.UdpPacket, out: FileOutputStream) {
        val q = Packets.parseQuestion(pkt.payload)
        // Find the owning app before answering: the app's socket may close right after.
        val uid = ownerUid(pkt)
        val pkg = resolver.meta(uid).pkg
        val verdict = q?.let { Trackers.classify(it.name) }
        val firstParty = verdict != null && Trackers.isFirstParty(pkg, verdict.company)
        val rule = q?.let { VpnState.ruleFor(it.name) }
        val tracker = (verdict != null && !firstParty) || rule == Rule.BLOCK
        val block = when (rule) {
            Rule.ALLOW -> false
            Rule.BLOCK -> true
            null -> verdict != null && !firstParty && verdict.autoBlock && VpnState.shouldBlock(pkg)
        }
        val response: ByteArray? = if (block && q != null) {
            Packets.blockedResponse(pkt.payload, q)
        } else {
            forward(pkt.payload)
        }
        if (response != null && running) {
            val ip = Packets.buildIpv4Udp(pkt.dst, pkt.src, 53, pkt.srcPort, response)
            synchronized(out) {
                try {
                    out.write(ip)
                } catch (e: Exception) {
                    // tunnel closed
                }
            }
        }
        if (q == null) return
        val now = System.currentTimeMillis()
        // A and AAAA lookups arrive as a pair; log them once.
        val key = "$uid|${q.name}"
        val last = recentKeys[key]
        if (last != null && now - last < 2000) return
        recentKeys[key] = now
        if (recentKeys.size > 4000) {
            val cutoff = now - 10_000
            recentKeys.entries.removeIf { it.value < cutoff }
        }
        val answers = if (!block && response != null) Packets.parseAnswers(response).joinToString(", ") else ""
        val lookup = Lookup(
            ts = now,
            uid = uid,
            pkg = pkg,
            domain = q.name,
            qtype = q.qtype,
            answers = answers,
            tracker = tracker,
            blocked = block,
        )
        try {
            db.insert(lookup)
        } catch (e: Exception) {
            // ignore
        }
        VpnState.emit(lookup)
    }

    private fun forward(query: ByteArray): ByteArray? {
        refreshUpstream(force = false)
        for (server in upstream.take(3)) {
            try {
                DatagramSocket().use { s ->
                    protect(s)
                    s.soTimeout = 2500
                    s.send(DatagramPacket(query, query.size, server, 53))
                    val rb = ByteArray(8192)
                    val rp = DatagramPacket(rb, rb.size)
                    s.receive(rp)
                    return rb.copyOf(rp.length)
                }
            } catch (e: Exception) {
                // try next server
            }
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun refreshUpstream(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - upstreamAt < 15_000 && upstream.isNotEmpty()) return
        upstreamAt = now
        val found = ArrayList<InetAddress>()
        try {
            for (n in cm.allNetworks) {
                val caps = cm.getNetworkCapabilities(n) ?: continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
                if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
                val servers = cm.getLinkProperties(n)?.dnsServers ?: continue
                val wifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                val sorted = servers.sortedBy { if (it is Inet4Address) 0 else 1 }
                if (wifi) found.addAll(0, sorted) else found.addAll(sorted)
            }
        } catch (e: Exception) {
            // ignore
        }
        found.removeAll { it.hostAddress == DNS_ADDR }
        found.add(InetAddress.getByName("1.1.1.1"))
        found.add(InetAddress.getByName("8.8.8.8"))
        upstream = found.distinct()
    }

    private fun ownerUid(p: Packets.UdpPacket): Int {
        if (Build.VERSION.SDK_INT >= 29) {
            return try {
                cm.getConnectionOwnerUid(
                    OsConstants.IPPROTO_UDP,
                    InetSocketAddress(InetAddress.getByAddress(p.src), p.srcPort),
                    InetSocketAddress(InetAddress.getByAddress(p.dst), p.dstPort),
                )
            } catch (e: Exception) {
                -1
            }
        }
        return procNetUid(p.srcPort)
    }

    private fun procNetUid(port: Int): Int {
        val portHex = ":" + String.format(Locale.US, "%04X", port)
        for (path in arrayOf("/proc/net/udp", "/proc/net/udp6")) {
            try {
                val lines = File(path).readLines()
                for (line in lines.drop(1)) {
                    val parts = line.trim().split(Regex("\\s+"))
                    if (parts.size > 7 && parts[1].endsWith(portHex)) {
                        return parts[7].toIntOrNull() ?: -1
                    }
                }
            } catch (e: Exception) {
                // ignore
            }
        }
        return -1
    }

    private fun goForeground() {
        try {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Monitoring", NotificationManager.IMPORTANCE_LOW)
            )
            val open = PendingIntent.getActivity(
                this, 0, Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val stop = PendingIntent.getService(
                this, 1, Intent(this, MonitorVpnService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val notification = Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle("NetWatch is monitoring")
                .setContentText("Logging which apps connect where")
                .setContentIntent(open)
                .setOngoing(true)
                .addAction(
                    Notification.Action.Builder(
                        Icon.createWithResource(this, R.drawable.ic_notif), "Stop", stop
                    ).build()
                )
                .build()
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
            } else {
                startForeground(NOTIF_ID, notification)
            }
        } catch (e: Exception) {
            // The VPN keeps working without the notification.
        }
    }

    private fun stopVpn() {
        running = false
        try {
            tun?.close()
        } catch (e: Exception) {
            // ignore
        }
        tun = null
        pool?.shutdownNow()
        pool = null
        reader?.interrupt()
        reader = null
        VpnState.running.value = false
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (e: Exception) {
            // ignore
        }
    }

    override fun onRevoke() {
        stopVpn()
        stopSelf()
        super.onRevoke()
    }

    override fun onDestroy() {
        stopVpn()
        super.onDestroy()
    }
}
