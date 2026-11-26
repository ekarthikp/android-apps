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

/**
 * Why a domain was flagged. [autoBlock] is false for guesses and for services whose blocking can break
 * logins or payments (flag only). [telemetry] marks pure data collection: it's flagged even inside the
 * company's own apps, because blocking it doesn't break them.
 */
class Verdict(val company: String, val autoBlock: Boolean, val telemetry: Boolean = false)

object Trackers {
    const val LIKELY = "Likely analytics"

    /** Known tracking / advertising / telemetry domains mapped to the company behind them. */
    private val owners: Map<String, String> = buildMap {
        fun add(company: String, vararg ds: String) = ds.forEach { put(it, company) }
        add(
            "Google", "doubleclick.net", "googlesyndication.com", "google-analytics.com",
            "googleadservices.com", "googletagmanager.com", "googletagservices.com", "app-measurement.com",
            "app-analytics-services.com", "admob.com", "adservice.google.com", "crashlytics.com",
            "firebase-settings.crashlytics.com", "firebaselogging.googleapis.com",
            "firebaselogging-pa.googleapis.com", "pagead2.googlesyndication.com",
            "firebase-measurement.googleapis.com",
        )
        add(
            "Meta (Facebook)", "connect.facebook.net", "an.facebook.com", "pixel.facebook.com",
            "graph.facebook.com", "graph.instagram.com",
        )
        add(
            "Microsoft", "clarity.ms", "events.data.microsoft.com", "vortex.data.microsoft.com", "appcenter.ms",
            "browser.events.data.msn.com", "pipe.aria.microsoft.com",
        )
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
        add(
            "Datadog", "datadoghq.com", "datadoghq.eu", "browser-intake-datadoghq.com",
            "browser-intake-us3-datadoghq.com", "browser-intake-us5-datadoghq.com",
            "browser-intake-ap1-datadoghq.com", "datadoghq-browser-agent.com",
        )
        add("Sentry", "sentry.io")
        add("Sift (fraud detection)", "siftscience.com", "sift.com")
        add("Riskified (fraud detection)", "riskified.com")
        add("Umeng (Alibaba)", "umeng.com", "umengcloud.com", "umeng.co")
        add("Qihoo 360", "s.360.cn")
        add("Tencent Bugly", "bugly.qq.com")
        add("Beizi Ads", "beizi.biz")
        add("DO Global", "stat.doglobal.net")
        add("MoEngage", "moengage.com")
        add("Iterable", "iterable.com")
        add("Nord Security analytics", "napps-1.com")
        add("Mozilla telemetry", "incoming.telemetry.mozilla.org")
        add("Samsung diagnostics", "dqa.samsung.com")
        add("Raptive (AdThrive)", "adthrive.com", "rapt-c-0.net", "rapt-c-1.net")
        add("Google", "adtrafficquality.google")
        add("Yahoo / Flurry", "flurry.com", "analytics.yahoo.com")
        add("Bugsnag", "bugsnag.com")
        add("New Relic", "newrelic.com", "nr-data.net")
        add("Hotjar", "hotjar.com")
        add("LinkedIn", "ads.linkedin.com", "px.ads.linkedin.com")
        add("Snap", "tr.snapchat.com")
        add("X (Twitter)", "analytics.twitter.com", "ads-twitter.com")
        add("Yandex", "mc.yandex.ru", "appmetrica.yandex.net", "adfox.yandex.ru")
        add("TikTok / ByteDance", "analytics.tiktok.com", "ads.tiktok.com", "pangle.io", "pangolin-sdk-toutiao.com")
        add("Comscore", "scorecardresearch.com", "comscore.com")
        add("Chartbeat", "chartbeat.com")
        add("Quantcast", "quantserve.com")
        add("Adobe", "demdex.net", "omtrdc.net", "2o7.net")
        add("Unity", "unityads.unity3d.com", "cdp.cloud.unity3d.com", "perf-events.cloud.unity3d.com")
        add("AppLovin", "applovin.com", "applvn.com")
        add("ironSource", "ironsrc.com", "supersonicads.com")
        add("Vungle / Liftoff", "vungle.com", "liftoff.io")
        add("Moloco", "moloco.com", "adsmoloco.com")
        add("Digital Turbine", "digitalturbine.com")
        add("BidMachine", "bidmachine.io")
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

    /** Flagged but not blocked automatically (blocking can break logins, payments or the system). */
    private val flagOnly = setOf(
        "Sift (fraud detection)", "Riskified (fraud detection)", "Samsung diagnostics",
    )

    /** Pure data collection: flagged even in the company's own apps (blocking doesn't break them). */
    private val telemetryDomains = setOf(
        "firebaselogging.googleapis.com", "firebaselogging-pa.googleapis.com", "app-measurement.com",
        "app-analytics-services.com", "google-analytics.com", "crashlytics.com", "firebase-measurement.googleapis.com",
        "events.data.microsoft.com", "vortex.data.microsoft.com", "pipe.aria.microsoft.com", "appcenter.ms",
        "browser.events.data.msn.com", "analytics.twitter.com", "analytics.tiktok.com", "mc.yandex.ru",
        "appmetrica.yandex.net", "incoming.telemetry.mozilla.org", "napps-1.com",
    )

    /** First labels that usually mean analytics collection. Flagged, never auto-blocked. */
    private val likelyLabels = setOf(
        "otel", "rum", "applytics",
        "collect", "collector", "telemetry", "analytics", "metrics", "stats", "tracking", "track",
        "beacon", "pixel", "log", "logs", "logging", "events", "event", "insight", "insights",
    )

    /** App package prefixes for each company, so a company's own app isn't flagged for its own servers. */
    private val firstParty: Map<String, List<String>> = mapOf(
        "Google" to listOf("com.google.", "com.android.vending", "com.android.chrome"),
        "Meta (Facebook)" to listOf("com.facebook.", "com.instagram.", "com.whatsapp"),
        "Microsoft" to listOf("com.microsoft.", "com.skype."),
        "X (Twitter)" to listOf("com.twitter."),
        "Snap" to listOf("com.snapchat."),
        "LinkedIn" to listOf("com.linkedin."),
        "TikTok / ByteDance" to listOf("com.zhiliaoapp.", "com.ss.android."),
        "Yandex" to listOf("ru.yandex.", "com.yandex."),
    )

    fun ownerOf(domain: String): String? {
        var d = domain
        while (true) {
            owners[d]?.let { return it }
            val dot = d.indexOf('.')
            if (dot < 0 || dot == d.length - 1) return null
            d = d.substring(dot + 1)
        }
    }

    private fun matchesSuffix(domain: String, set: Set<String>): Boolean {
        var d = domain
        while (true) {
            if (d in set) return true
            val dot = d.indexOf('.')
            if (dot < 0 || dot == d.length - 1) return false
            d = d.substring(dot + 1)
        }
    }

    fun classify(domain: String): Verdict? {
        // Meta's "netseer" probes tie your different IP addresses together (e.g. your VPN IP and home IP).
        if (domain.contains("-netseer-ipaddr-assoc.") && domain.endsWith(".fbcdn.net")) {
            return Verdict("Meta (Facebook)", autoBlock = true, telemetry = true)
        }
        ownerOf(domain)?.let {
            return Verdict(it, autoBlock = it !in flagOnly, telemetry = matchesSuffix(domain, telemetryDomains))
        }
        val first = domain.substringBefore('.')
        val parts = domain.count { it == '.' }
        if (parts >= 2 && first in likelyLabels) return Verdict(LIKELY, false)
        return null
    }

    /** True when [verdict] shouldn't count against [pkg]: the app's own company, and not pure telemetry. */
    fun exempt(verdict: Verdict, pkg: String?): Boolean = !verdict.telemetry && isFirstParty(pkg, verdict.company)

    fun isFirstParty(pkg: String?, company: String): Boolean {
        if (pkg == null) return false
        return firstParty[company]?.any { pkg.startsWith(it) } == true
    }

    /** Company label for display (also covers heuristic hits). */
    fun labelOf(domain: String): String? = classify(domain)?.company

    fun isTracker(domain: String): Boolean = classify(domain) != null

    val companyCount: Int get() = owners.values.toSet().size
}
