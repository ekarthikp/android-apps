package com.netwatch.monitor

import java.net.InetAddress

/** Minimal IPv4 / UDP / DNS helpers used by the local VPN. */
object Packets {

    class UdpPacket(
        val src: ByteArray,
        val dst: ByteArray,
        val srcPort: Int,
        val dstPort: Int,
        val payload: ByteArray,
    )

    class DnsQuestion(val name: String, val qtype: Int, val endOffset: Int)

    fun u16(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 8) or (b[off + 1].toInt() and 0xFF)

    fun parseIpv4Udp(buf: ByteArray, len: Int): UdpPacket? {
        if (len < 28) return null
        val version = (buf[0].toInt() and 0xF0) shr 4
        if (version != 4) return null
        val ihl = (buf[0].toInt() and 0x0F) * 4
        if (ihl < 20) return null
        if ((buf[9].toInt() and 0xFF) != 17) return null
        if (len < ihl + 8) return null
        val udpLen = u16(buf, ihl + 4)
        val end = minOf(len, ihl + udpLen)
        if (end < ihl + 8) return null
        return UdpPacket(
            src = buf.copyOfRange(12, 16),
            dst = buf.copyOfRange(16, 20),
            srcPort = u16(buf, ihl),
            dstPort = u16(buf, ihl + 2),
            payload = buf.copyOfRange(ihl + 8, end),
        )
    }

    fun buildIpv4Udp(src: ByteArray, dst: ByteArray, srcPort: Int, dstPort: Int, payload: ByteArray): ByteArray {
        val total = 28 + payload.size
        val p = ByteArray(total)
        p[0] = 0x45
        p[2] = (total shr 8).toByte()
        p[3] = total.toByte()
        p[6] = 0x40 // don't fragment
        p[8] = 64 // TTL
        p[9] = 17 // UDP
        System.arraycopy(src, 0, p, 12, 4)
        System.arraycopy(dst, 0, p, 16, 4)
        val cs = checksum(p, 0, 20)
        p[10] = (cs shr 8).toByte()
        p[11] = cs.toByte()
        p[20] = (srcPort shr 8).toByte()
        p[21] = srcPort.toByte()
        p[22] = (dstPort shr 8).toByte()
        p[23] = dstPort.toByte()
        val udpLen = 8 + payload.size
        p[24] = (udpLen shr 8).toByte()
        p[25] = udpLen.toByte()
        // UDP checksum 0 = not computed (allowed for IPv4)
        System.arraycopy(payload, 0, p, 28, payload.size)
        return p
    }

    private fun checksum(b: ByteArray, off: Int, len: Int): Int {
        var sum = 0L
        var i = off
        while (i < off + len - 1) {
            sum += u16(b, i)
            i += 2
        }
        if (len % 2 == 1) sum += ((b[off + len - 1].toInt() and 0xFF) shl 8).toLong()
        while ((sum shr 16) != 0L) sum = (sum and 0xFFFF) + (sum shr 16)
        return (sum.inv() and 0xFFFF).toInt()
    }

    fun parseQuestion(dns: ByteArray): DnsQuestion? {
        if (dns.size < 17) return null
        if (u16(dns, 4) < 1) return null
        var i = 12
        val sb = StringBuilder()
        var labels = 0
        while (true) {
            if (i >= dns.size) return null
            val len = dns[i].toInt() and 0xFF
            if (len == 0) {
                i++
                break
            }
            if ((len and 0xC0) != 0) return null
            if (i + 1 + len > dns.size) return null
            if (sb.isNotEmpty()) sb.append('.')
            for (k in 0 until len) sb.append((dns[i + 1 + k].toInt() and 0xFF).toChar())
            i += 1 + len
            if (++labels > 127) return null
        }
        if (i + 4 > dns.size) return null
        val name = sb.toString().lowercase().ifEmpty { "." }
        return DnsQuestion(name, u16(dns, i), i + 4)
    }

    private fun skipName(b: ByteArray, start: Int): Int {
        var i = start
        while (i < b.size) {
            val len = b[i].toInt() and 0xFF
            if (len == 0) return i + 1
            if ((len and 0xC0) == 0xC0) return i + 2
            i += 1 + len
        }
        return -1
    }

    /** Returns up to [max] IPv4/IPv6 addresses from the answer section. */
    fun parseAnswers(dns: ByteArray, max: Int = 4): List<String> {
        return try {
            if (dns.size < 12) return emptyList()
            val qd = u16(dns, 4)
            val an = u16(dns, 6)
            var i = 12
            for (q in 0 until qd) {
                i = skipName(dns, i)
                if (i < 0) return emptyList()
                i += 4
            }
            val out = ArrayList<String>()
            for (n in 0 until an) {
                i = skipName(dns, i)
                if (i < 0 || i + 10 > dns.size) break
                val type = u16(dns, i)
                val rdLen = u16(dns, i + 8)
                val rd = i + 10
                if (rd + rdLen > dns.size) break
                if ((type == 1 && rdLen == 4) || (type == 28 && rdLen == 16)) {
                    val addr = InetAddress.getByAddress(dns.copyOfRange(rd, rd + rdLen)).hostAddress
                    if (addr != null) out.add(addr)
                    if (out.size >= max) break
                }
                i = rd + rdLen
            }
            out
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** Builds an NXDOMAIN answer for a blocked query. */
    fun blockedResponse(query: ByteArray, q: DnsQuestion): ByteArray {
        val r = query.copyOf(q.endOffset)
        r[2] = (0x80 or (query[2].toInt() and 0x01)).toByte() // QR=1, keep RD
        r[3] = 0x83.toByte() // RA=1, RCODE=3 (NXDOMAIN)
        r[4] = 0
        r[5] = 1
        for (k in 6 until 12) r[k] = 0
        return r
    }

    fun typeName(qtype: Int): String = when (qtype) {
        1 -> "A"
        5 -> "CNAME"
        12 -> "PTR"
        15 -> "MX"
        16 -> "TXT"
        28 -> "AAAA"
        33 -> "SRV"
        64 -> "SVCB"
        65 -> "HTTPS"
        else -> "T$qtype"
    }
}

object Trackers {
    /** Known tracking / advertising domains mapped to the company behind them. */
    private val owners: Map<String, String> = buildMap {
        fun add(company: String, vararg ds: String) = ds.forEach { put(it, company) }
        add(
            "Google", "doubleclick.net", "googlesyndication.com", "google-analytics.com",
            "googleadservices.com", "googletagmanager.com", "googletagservices.com", "app-measurement.com",
            "admob.com", "adservice.google.com", "crashlytics.com", "firebase-settings.crashlytics.com",
            "firebaselogging-pa.googleapis.com", "pagead2.googlesyndication.com",
        )
        add("Meta (Facebook)", "connect.facebook.net", "an.facebook.com", "pixel.facebook.com", "graph.instagram.com")
        add("AppsFlyer", "appsflyer.com", "appsflyersdk.com")
        add("Adjust", "adjust.com", "adjust.io", "adjust.net.in")
        add("Branch", "branch.io")
        add("Kochava", "kochava.com")
        add("Singular", "singular.net")
        add("Mixpanel", "mixpanel.com")
        add("Amplitude", "amplitude.com")
        add("Segment", "segment.io")
        add("Braze", "braze.com", "appboy.com")
        add("OneSignal", "onesignal.com")
        add("Yahoo / Flurry", "flurry.com", "analytics.yahoo.com")
        add("Bugsnag", "bugsnag.com")
        add("New Relic", "newrelic.com", "nr-data.net")
        add("Hotjar", "hotjar.com")
        add("Microsoft", "clarity.ms")
        add("Yandex", "mc.yandex.ru", "appmetrica.yandex.net", "adfox.yandex.ru")
        add("TikTok / ByteDance", "analytics.tiktok.com", "ads.tiktok.com", "pangle.io", "pangolin-sdk-toutiao.com")
        add("Comscore", "scorecardresearch.com", "comscore.com")
        add("Chartbeat", "chartbeat.com")
        add("Quantcast", "quantserve.com")
        add("Adobe", "demdex.net", "omtrdc.net", "2o7.net")
        add("Unity Ads", "unityads.unity3d.com")
        add("AppLovin", "applovin.com", "applvn.com")
        add("ironSource", "ironsrc.com", "supersonicads.com")
        add("Vungle / Liftoff", "vungle.com")
        add("Chartboost", "chartboost.com")
        add("InMobi", "inmobi.com")
        add("MoPub", "mopub.com")
        add("AdColony", "adcolony.com")
        add("Tapjoy", "tapjoy.com")
        add("Fyber", "fyber.com")
        add("Mintegral", "mintegral.com", "rayjump.com")
        add("StartApp", "startappservice.com")
        add("Taboola", "taboola.com")
        add("Outbrain", "outbrain.com")
        add("Criteo", "criteo.com", "criteo.net")
        add("Amazon Ads", "amazon-adsystem.com")
        add("The Trade Desk", "adsrvr.org")
        add("Magnite", "rubiconproject.com")
        add("PubMatic", "pubmatic.com")
        add("OpenX", "openx.net")
        add("Oracle Moat", "moatads.com")
        add("DoubleVerify", "doubleverify.com")
        add("Xandr", "adnxs.com")
        add("Smaato", "smaato.net")
    }

    /** Returns the tracker company for [domain], or null when it is not a known tracker. */
    fun ownerOf(domain: String): String? {
        var d = domain
        while (true) {
            owners[d]?.let { return it }
            val dot = d.indexOf('.')
            if (dot < 0 || dot == d.length - 1) return null
            d = d.substring(dot + 1)
        }
    }

    fun isTracker(domain: String): Boolean = ownerOf(domain) != null

    val companyCount: Int get() = owners.values.toSet().size
}
