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
import com.netwatch.monitor.wg.WgTunnel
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
 * NetWatch's local VPN. Two modes:
 *  - Direct: only DNS is routed into the tunnel; lookups are logged/blocked and forwarded
 *    to the normal DNS server. Other traffic flows as usual.
 *  - Through a location (WireGuard / Nord): all IPv4 traffic is routed into the tunnel and
 *    sent encrypted to the chosen server, so your IP shows that country. DNS lookups are still
 *    logged/blocked, then forwarded inside the encrypted tunnel.
 */
class MonitorVpnService : VpnService() {

    companion object {
        const val ACTION_START = "com.netwatch.monitor.START"
        const val ACTION_STOP = "com.netwatch.monitor.STOP"
        const val ACTION_RESTART = "com.netwatch.monitor.RESTART"
        private const val VPN_ADDR = "10.215.173.1"
        private const val DNS_ADDR = "10.215.173.2"
        private val DNS_BYTES = byteArrayOf(10, 215.toByte(), 173.toByte(), 2)
        private const val CHANNEL = "monitor"
        private const val NOTIF_ID = 1
        private const val WEEK_MS = 7L * 24 * 3600 * 1000
    }

    private val control = Executors.newSingleThreadExecutor()

    @Volatile private var tun: ParcelFileDescriptor? = null
    @Volatile private var output: FileOutputStream? = null
    @Volatile private var reader: Thread? = null
    @Volatile private var pool: ExecutorService? = null
    @Volatile private var running = false
    @Volatile private var tunnel: WgTunnel? = null
    @Volatile private var tunnelDns: ByteArray? = null
    @Volatile private var routeLabel: String? = null
    @Volatile private var endpointAddrs: Array<InetSocketAddress> = emptyArray()

    private lateinit var db: LookupDb
    private lateinit var cm: ConnectivityManager
    private lateinit var resolver: AppResolver

    private val recentKeys = ConcurrentHashMap<String, Long>()

    private class Pending(
        val q: Packets.DnsQuestion,
        val uid: Int,
        val pkg: String?,
        val tracker: Boolean,
        val ts: Long,
    )

    private val pending = ConcurrentHashMap<Int, Pending>()

    @Volatile private var upstream: List<InetAddress> = emptyList()
    @Volatile private var upstreamAt = 0L

    override fun onCreate() {
        super.onCreate()
        db = LookupDb.get(this)
        cm = getSystemService(ConnectivityManager::class.java)
        resolver = AppResolver(this)
        VpnState.load(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                control.execute {
                    stopVpn()
                    stopSelf()
                }
                return START_NOT_STICKY
            }
            ACTION_RESTART -> control.execute {
                stopVpn()
                startVpn()
            }
            else -> control.execute { startVpn() }
        }
        return START_STICKY
    }

    // ------------------------------------------------------------------ start / stop

    private fun startVpn() {
        if (running) return
        VpnState.load(this)
        val route = Routes.selected(this)
        val builder = Builder().setSession("NetWatch").addDnsServer(DNS_ADDR).setBlocking(true)
        if (Build.VERSION.SDK_INT >= 29) builder.setMetered(false)

        var endpoints: Array<InetSocketAddress>? = null
        if (route != null) {
            VpnState.tunnelStatus.value = "Connecting to ${route.label}…"
            endpoints = try {
                // The exact server the key belongs to first (e.g. us6946.nordvpn.com), then the file's
                // endpoint. Every address behind each name, IPv4 first.
                val hosts = listOfNotNull(route.serverHost, route.endpointHost).distinct()
                val all = hosts.flatMap { h ->
                    try {
                        InetAddress.getAllByName(h).sortedBy { if (it is Inet4Address) 0 else 1 }
                    } catch (e: Exception) {
                        emptyList()
                    }
                }.distinct()
                if (all.isEmpty()) throw java.net.UnknownHostException(route.endpointHost)
                all.map { InetSocketAddress(it, route.endpointPort) }.toTypedArray()
            } catch (e: Exception) {
                VpnState.tunnelStatus.value = "Couldn't find ${route.endpointHost}. Check your internet."
                VpnState.running.value = false
                stopSelf()
                return
            }
            builder.setMtu(route.mtu)
                .addAddress(route.address, route.prefix)
                .addRoute("0.0.0.0", 0)
            val dns = route.dns.firstOrNull { it is Inet4Address } ?: InetAddress.getByName("103.86.96.100")
            tunnelDns = dns.address
            routeLabel = route.flag + " " + route.label
        } else {
            refreshUpstream(force = true)
            builder.setMtu(4096)
                .addAddress(VPN_ADDR, 32)
                .addRoute(DNS_ADDR, 32)
            try {
                builder.addDisallowedApplication(packageName)
            } catch (e: Exception) {
                // ignore
            }
            tunnelDns = null
            routeLabel = null
            VpnState.tunnelStatus.value = ""
        }

        val pfd = try {
            builder.establish()
        } catch (e: Exception) {
            null
        }
        if (pfd == null) {
            VpnState.running.value = false
            VpnState.tunnelStatus.value = ""
            stopSelf()
            return
        }
        tun = pfd
        output = FileOutputStream(pfd.fileDescriptor)
        running = true
        VpnState.running.value = true
        VpnState.routeName.value = routeLabel
        val executor = Executors.newFixedThreadPool(8)
        pool = executor

        VpnState.loopedPackets.set(0)
        endpointAddrs = endpoints ?: emptyArray()
        if (route != null && endpoints != null && endpoints.isNotEmpty()) {
            val t = WgTunnel(
                route.privateKey, route.peerKey, route.psk, endpoints,
                if (route.keepalive > 0) route.keepalive else 25,
                object : WgTunnel.Listener {
                    override fun onPacket(buf: ByteArray, off: Int, len: Int) = onTunnelPacket(buf, off, len)
                    override fun onStatus(connected: Boolean, message: String) {
                        VpnState.tunnelStatus.value =
                            if (connected) "Connected via ${route.label}" else "Connecting to ${route.label}…"
                    }
                    override fun protect(socket: DatagramSocket) {
                        this@MonitorVpnService.protect(socket)
                    }
                },
            )
            tunnel = t
            VpnState.activeTunnel = t
            try {
                t.start()
            } catch (e: Exception) {
                VpnState.tunnelStatus.value = "Couldn't start the connection: ${e.message}"
            }
        }

        goForeground()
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

    private fun stopVpn() {
        running = false
        tunnel?.stop()
        tunnel = null
        VpnState.activeTunnel = null
        try {
            tun?.close()
        } catch (e: Exception) {
            // ignore
        }
        tun = null
        output = null
        pool?.shutdownNow()
        pool = null
        reader?.interrupt()
        reader = null
        pending.clear()
        tunnelDns = null
        routeLabel = null
        VpnState.running.value = false
        VpnState.routeName.value = null
        VpnState.tunnelStatus.value = ""
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (e: Exception) {
            // ignore
        }
    }

    // ------------------------------------------------------------------ packet paths

    private fun readLoop(pfd: ParcelFileDescriptor) {
        val input = FileInputStream(pfd.fileDescriptor)
        val buf = ByteArray(32767)
        while (running) {
            val n = try {
                input.read(buf)
            } catch (e: Exception) {
                break
            }
            if (n < 0) break
            if (n == 0) continue
            val t = tunnel
            if (t != null) {
                if (isToEndpoint(buf, n)) {
                    // Our own connection packet came back into the VPN: it couldn't leave the phone.
                    VpnState.loopedPackets.incrementAndGet()
                    continue
                }
                if (isDnsToFake(buf, n)) {
                    val copy = buf.copyOf(n)
                    if (!submit { handleTunnelQuery(copy) }) break
                } else {
                    t.send(buf, 0, n)
                }
            } else {
                val pkt = Packets.parseIpv4Udp(buf, n) ?: continue
                if (pkt.dstPort != 53) continue
                if (!submit { handleDirectQuery(pkt) }) break
            }
        }
    }

    private fun submit(task: () -> Unit): Boolean {
        val p = pool ?: return false
        return try {
            p.execute(task)
            true
        } catch (e: RejectedExecutionException) {
            false
        }
    }

    private fun writeTun(b: ByteArray, off: Int, len: Int) {
        val out = output ?: return
        synchronized(out) {
            try {
                out.write(b, off, len)
            } catch (e: Exception) {
                // tunnel closed
            }
        }
    }

    private fun isToEndpoint(b: ByteArray, n: Int): Boolean {
        if (n < 28 || (b[0].toInt() and 0xF0) != 0x40 || (b[9].toInt() and 0xFF) != 17) return false
        val ihl = (b[0].toInt() and 0x0F) * 4
        val port = Packets.u16(b, ihl + 2)
        for (ep in endpointAddrs) {
            val a = ep.address.address
            if (a.size == 4 && ep.port == port && b[16] == a[0] && b[17] == a[1] && b[18] == a[2] && b[19] == a[3]) return true
        }
        return false
    }

    private fun isDnsToFake(b: ByteArray, n: Int): Boolean {
        if (n < 28 || (b[0].toInt() and 0xF0) != 0x40 || (b[9].toInt() and 0xFF) != 17) return false
        if (b[16] != DNS_BYTES[0] || b[17] != DNS_BYTES[1] || b[18] != DNS_BYTES[2] || b[19] != DNS_BYTES[3]) return false
        val ihl = (b[0].toInt() and 0x0F) * 4
        return Packets.u16(b, ihl + 2) == 53
    }

    private fun isDnsReplyFrom(b: ByteArray, n: Int, dns: ByteArray): Boolean {
        if (n < 28 || (b[0].toInt() and 0xF0) != 0x40 || (b[9].toInt() and 0xFF) != 17) return false
        if (b[12] != dns[0] || b[13] != dns[1] || b[14] != dns[2] || b[15] != dns[3]) return false
        val ihl = (b[0].toInt() and 0x0F) * 4
        return Packets.u16(b, ihl) == 53
    }

    /** Packets coming back from the location server. */
    private fun onTunnelPacket(buf: ByteArray, off: Int, len: Int) {
        val dns = tunnelDns
        if (dns != null && off == 0 && isDnsReplyFrom(buf, len, dns)) {
            val udp = Packets.parseIpv4Udp(buf, len)
            if (udp != null) {
                // Make the answer look like it came from our DNS address.
                val back = Packets.buildIpv4Udp(DNS_BYTES, udp.dst, 53, udp.dstPort, udp.payload)
                writeTun(back, 0, back.size)
                if (udp.payload.size >= 2) {
                    val key = (udp.dstPort shl 16) or Packets.u16(udp.payload, 0)
                    pending.remove(key)?.let { p ->
                        logLookup(p.q, p.uid, p.pkg, p.tracker, false, Packets.parseAnswers(udp.payload).joinToString(", "))
                    }
                }
                return
            }
        }
        writeTun(buf, off, len)
    }

    private fun handleTunnelQuery(pkt: ByteArray) {
        val t = tunnel ?: return
        val dns = tunnelDns ?: return
        val udp = Packets.parseIpv4Udp(pkt, pkt.size) ?: return
        val q = Packets.parseQuestion(udp.payload)
        val uid = ownerUid(udp)
        val pkg = resolver.meta(uid).pkg
        val (tracker, block) = decide(q, pkg)
        if (block && q != null) {
            val resp = Packets.blockedResponse(udp.payload, q)
            val ip = Packets.buildIpv4Udp(DNS_BYTES, udp.src, 53, udp.srcPort, resp)
            writeTun(ip, 0, ip.size)
            logLookup(q, uid, pkg, tracker, true, "")
            return
        }
        if (q != null && udp.payload.size >= 2) {
            val key = (udp.srcPort shl 16) or Packets.u16(udp.payload, 0)
            pending[key] = Pending(q, uid, pkg, tracker, System.currentTimeMillis())
        }
        val fwd = Packets.buildIpv4Udp(udp.src, dns, udp.srcPort, 53, udp.payload)
        t.send(fwd, 0, fwd.size)
        sweepPending()
    }

    private fun sweepPending() {
        if (pending.isEmpty()) return
        val cutoff = System.currentTimeMillis() - 5000
        val it = pending.entries.iterator()
        while (it.hasNext()) {
            val e = it.next()
            if (e.value.ts < cutoff) {
                it.remove()
                val p = e.value
                logLookup(p.q, p.uid, p.pkg, p.tracker, false, "")
            }
        }
    }

    private fun handleDirectQuery(pkt: Packets.UdpPacket) {
        val q = Packets.parseQuestion(pkt.payload)
        // Find the owning app before answering: the app's socket may close right after.
        val uid = ownerUid(pkt)
        val pkg = resolver.meta(uid).pkg
        val (tracker, block) = decide(q, pkg)
        val response: ByteArray? = if (block && q != null) {
            Packets.blockedResponse(pkt.payload, q)
        } else {
            forward(pkt.payload)
        }
        if (response != null && running) {
            val ip = Packets.buildIpv4Udp(pkt.dst, pkt.src, 53, pkt.srcPort, response)
            writeTun(ip, 0, ip.size)
        }
        if (q == null) return
        val answers = if (!block && response != null) Packets.parseAnswers(response).joinToString(", ") else ""
        logLookup(q, uid, pkg, tracker, block, answers)
    }

    /** Returns (counts as tracker, should block). */
    private fun decide(q: Packets.DnsQuestion?, pkg: String?): Pair<Boolean, Boolean> {
        if (q == null) return false to false
        val verdict = Trackers.classify(q.name)
        val firstParty = verdict != null && Trackers.exempt(verdict, pkg)
        val rule = VpnState.ruleFor(q.name)
        val tracker = (verdict != null && !firstParty) || rule == Rule.BLOCK
        val block = when (rule) {
            Rule.ALLOW -> false
            Rule.BLOCK -> true
            null -> verdict != null && !firstParty && verdict.autoBlock && VpnState.shouldBlock(pkg)
        }
        return tracker to block
    }

    private fun logLookup(q: Packets.DnsQuestion, uid: Int, pkg: String?, tracker: Boolean, blocked: Boolean, answers: String) {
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
        val lookup = Lookup(
            ts = now, uid = uid, pkg = pkg, domain = q.name, qtype = q.qtype,
            answers = answers, tracker = tracker, blocked = blocked,
        )
        try {
            db.insert(lookup)
        } catch (e: Exception) {
            // ignore
        }
        VpnState.emit(lookup)
    }

    // ------------------------------------------------------------------ direct-mode DNS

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

    // ------------------------------------------------------------------ app attribution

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

    // ------------------------------------------------------------------ notification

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
            val via = routeLabel
            val notification = Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle(if (via != null) "NetWatch · via $via" else "NetWatch is monitoring")
                .setContentText(
                    if (via != null) "Traffic goes through your Nord location and is monitored"
                    else "Logging which apps connect where"
                )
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

    override fun onRevoke() {
        control.execute {
            stopVpn()
            stopSelf()
        }
        super.onRevoke()
    }

    override fun onDestroy() {
        stopVpn()
        control.shutdown()
        super.onDestroy()
    }
}
