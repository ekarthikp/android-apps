package com.netwatch.monitor

import android.content.Context
import java.io.File
import java.net.InetAddress
import java.util.Base64
import java.util.Locale

/** A parsed WireGuard configuration (one Nord server / location). */
class WgConfig(
    val id: String,
    val name: String,
    val country: String?,
    val privateKey: ByteArray,
    val address: String,
    val prefix: Int,
    val dns: List<InetAddress>,
    val mtu: Int,
    val peerKey: ByteArray,
    val psk: ByteArray?,
    val endpointHost: String,
    val endpointPort: Int,
    val keepalive: Int,
) {
    val flag: String get() = Routes.flag(country)
    val label: String get() = country?.let { Routes.countryName(it) } ?: name
    /** Nord server id such as "us6946", from the endpoint or the file name. */
    val serverId: String?
        get() = Regex("(?i)^([a-z]{2}\\d{1,5})\\.nordvpn\\.com$").find(endpointHost)?.groupValues?.get(1)?.lowercase(Locale.US)
            ?: Regex("(?i)(?:^|[^a-z0-9])([a-z]{2}\\d{1,5})(?=[^0-9]|$)").find(name)?.groupValues?.get(1)?.lowercase(Locale.US)

    /**
     * The exact server the file's key belongs to (e.g. us6946.nordvpn.com). Nord's files point at a city name
     * (new-york.us.wg.nordhold.net) that rotates between servers with different keys, so connect here first.
     */
    val serverHost: String? get() = serverId?.let { "$it.nordvpn.com" }?.takeIf { !it.equals(endpointHost, true) }

    /** e.g. "us1234" from us1234.nordvpn.com, or the file name. */
    val serverTag: String get() = serverId ?: name
}

object Routes {
    private const val NAME_PREFIX = "# NetWatch-Name: "
    private val ipv4 = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")

    private fun dir(ctx: Context) = File(ctx.filesDir, "wg").apply { mkdirs() }

    fun selectedId(ctx: Context): String? =
        VpnState.prefs(ctx).getString("route", null)?.takeIf { it.isNotEmpty() }

    fun select(ctx: Context, id: String?) {
        VpnState.prefs(ctx).edit().putString("route", id ?: "").apply()
    }

    fun selected(ctx: Context): WgConfig? {
        val id = selectedId(ctx) ?: return null
        return list(ctx).firstOrNull { it.id == id }
    }

    fun list(ctx: Context): List<WgConfig> =
        (dir(ctx).listFiles { f -> f.name.endsWith(".conf") } ?: emptyArray())
            .sortedBy { it.name }
            .mapNotNull { f ->
                try {
                    val text = f.readText()
                    val name = text.lineSequence().firstOrNull { it.startsWith(NAME_PREFIX) }
                        ?.removePrefix(NAME_PREFIX)?.trim() ?: f.nameWithoutExtension
                    parse(text, f.nameWithoutExtension, name)
                } catch (e: Exception) {
                    null
                }
            }

    /** Validates and stores a WireGuard config. Throws IllegalArgumentException with a readable message. */
    fun import(ctx: Context, text: String, displayName: String): WgConfig {
        val name = displayName.removeSuffix(".conf").removeSuffix(".CONF").trim().ifEmpty { "Location" }
        val id = "r" + System.currentTimeMillis()
        val cfg = parse(text, id, name)
        File(dir(ctx), "$id.conf").writeText(NAME_PREFIX + name + "\n" + text)
        return cfg
    }

    fun delete(ctx: Context, id: String) {
        File(dir(ctx), "$id.conf").delete()
        if (selectedId(ctx) == id) select(ctx, null)
    }

    private fun key(v: String?, what: String): ByteArray {
        if (v.isNullOrBlank()) throw IllegalArgumentException("Missing $what")
        val b = try {
            Base64.getDecoder().decode(v.trim())
        } catch (e: Exception) {
            throw IllegalArgumentException("$what is not valid")
        }
        if (b.size != 32) throw IllegalArgumentException("$what is not valid")
        return b
    }

    fun parse(text: String, id: String, name: String): WgConfig {
        val iface = HashMap<String, String>()
        val peer = HashMap<String, String>()
        var section = ""
        var peers = 0
        for (raw in text.lines()) {
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) continue
            if (line.startsWith("[") && line.endsWith("]")) {
                section = line.substring(1, line.length - 1).trim().lowercase(Locale.US)
                if (section == "peer") peers++
                continue
            }
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            val k = line.substring(0, eq).trim().lowercase(Locale.US)
            val v = line.substring(eq + 1).trim()
            when (section) {
                "interface" -> iface[k] = v
                "peer" -> if (peers == 1) peer[k] = v
            }
        }
        if (iface.isEmpty() || peer.isEmpty()) {
            throw IllegalArgumentException("This isn't a WireGuard config file ([Interface] and [Peer] not found)")
        }
        val privateKey = key(iface["privatekey"], "PrivateKey")
        val peerKey = key(peer["publickey"], "PublicKey")
        val psk = peer["presharedkey"]?.let { key(it, "PresharedKey") }

        val addr = iface["address"]?.split(',')?.map { it.trim() }
            ?.firstOrNull { ipv4.matches(it.substringBefore('/')) }
            ?: throw IllegalArgumentException("No IPv4 Address in [Interface]")
        val ip = addr.substringBefore('/')
        val prefix = addr.substringAfter('/', "32").toIntOrNull()?.coerceIn(0, 32) ?: 32

        val dns = iface["dns"]?.split(',')?.map { it.trim() }
            ?.filter { ipv4.matches(it) }
            ?.map { InetAddress.getByName(it) } // numeric: no network lookup
            .orEmpty()
        val mtu = iface["mtu"]?.toIntOrNull()?.coerceIn(1280, 1500) ?: 1420

        val ep = peer["endpoint"] ?: throw IllegalArgumentException("No Endpoint in [Peer]")
        val host: String
        val port: Int
        if (ep.startsWith("[")) {
            host = ep.substring(1, ep.indexOf(']'))
            port = ep.substringAfterLast(':').toIntOrNull() ?: 51820
        } else {
            host = ep.substringBeforeLast(':')
            port = ep.substringAfterLast(':', "51820").toIntOrNull() ?: 51820
        }
        val keepalive = peer["persistentkeepalive"]?.toIntOrNull() ?: 25

        return WgConfig(
            id = id, name = name, country = countryOf(name, host),
            privateKey = privateKey, address = ip, prefix = prefix, dns = dns, mtu = mtu,
            peerKey = peerKey, psk = psk, endpointHost = host, endpointPort = port, keepalive = keepalive,
        )
    }

    private val countryWords = linkedMapOf(
        "united states" to "us", "usa" to "us", "america" to "us",
        "united kingdom" to "uk", "britain" to "uk", "england" to "uk", "london" to "uk",
        "india" to "in", "mumbai" to "in",
        "taiwan" to "tw", "taipei" to "tw",
        "canada" to "ca", "germany" to "de", "france" to "fr", "netherlands" to "nl", "japan" to "jp",
        "singapore" to "sg", "australia" to "au", "switzerland" to "ch", "spain" to "es", "italy" to "it",
        "sweden" to "se", "brazil" to "br", "hong kong" to "hk", "korea" to "kr", "ireland" to "ie",
        "uae" to "ae", "emirates" to "ae",
    )

    fun countryOf(name: String, host: String): String? {
        Regex("(?i)\\b([a-z]{2})\\d+\\.nordvpn\\.com").find(host)?.let { return it.groupValues[1].lowercase(Locale.US) }
        Regex("(?i)(?:^|[^a-z])([a-z]{2})\\d+\\.nordvpn").find(name)?.let { return it.groupValues[1].lowercase(Locale.US) }
        val lower = name.lowercase(Locale.US).replace('_', ' ').replace('-', ' ')
        for ((w, c) in countryWords) if (lower.contains(w)) return c
        Regex("(?:^|[^a-z])(us|uk|in|tw|gb)(?:[^a-z]|\\d|$)").find(lower)?.let { return it.groupValues[1] }
        return null
    }

    fun flag(code: String?): String {
        if (code == null || code.length != 2) return "🌐"
        val c = if (code.equals("uk", true)) "GB" else code.uppercase(Locale.US)
        val first = Character.toChars(0x1F1E6 + (c[0] - 'A'))
        val second = Character.toChars(0x1F1E6 + (c[1] - 'A'))
        return String(first) + String(second)
    }

    fun countryName(code: String): String = when (code.lowercase(Locale.US)) {
        "us" -> "United States"
        "uk", "gb" -> "United Kingdom"
        "in" -> "India"
        "tw" -> "Taiwan"
        else -> Locale("", if (code.equals("uk", true)) "GB" else code.uppercase(Locale.US)).displayCountry.ifEmpty { code.uppercase(Locale.US) }
    }
}
