package com.karthik.unicorn

// check:allow onStateChanged

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import android.provider.Settings
import androidx.core.content.ContextCompat

/** A drive that is plugged in but cannot be opened, and why. */
data class BadDrive(val label: String, val why: String)

/**
 * Notices SD cards, USB sticks and hard disks as they are plugged in or pulled out, so the storage list is never
 * out of date. Android reports a drive several times while it mounts, so changes are gathered for a moment first.
 */
object Drives {
    private val main = Handler(Looper.getMainLooper())
    private var receiver: BroadcastReceiver? = null
    private var callback: Any? = null

    /** Every open window that wants to know. A closed one takes itself off, a new one puts itself on. */
    private val listeners = LinkedHashSet<() -> Unit>()

    /** Main thread. `onChange` runs there too, a moment after the last thing that happened. Call what comes back to stop. */
    fun watch(ctx: Context, onChange: () -> Unit): () -> Unit {
        listeners.add(onChange)
        if (receiver == null) register(ctx.applicationContext)
        return { listeners.remove(onChange) }
    }

    private fun register(app: Context) {
        val tell = Runnable { for (l in listeners.toList()) try { l() } catch (t: Throwable) { } }
        val later = { ms: Long ->
            main.removeCallbacks(tell)
            main.postDelayed(tell, ms)
        }
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                // A USB device is announced seconds before Android has mounted its drive.
                val slow = i?.action == UsbManager.ACTION_USB_DEVICE_ATTACHED
                later(if (slow) 3500L else 350L)
            }
        }
        try {
            val media = IntentFilter()
            for (a in arrayOf(
                Intent.ACTION_MEDIA_MOUNTED, Intent.ACTION_MEDIA_UNMOUNTED, Intent.ACTION_MEDIA_EJECT, Intent.ACTION_MEDIA_REMOVED,
                Intent.ACTION_MEDIA_BAD_REMOVAL, Intent.ACTION_MEDIA_UNMOUNTABLE, Intent.ACTION_MEDIA_NOFS, Intent.ACTION_MEDIA_CHECKING,
            )) media.addAction(a)
            media.addDataScheme("file")
            ContextCompat.registerReceiver(app, r, media, ContextCompat.RECEIVER_EXPORTED)
            val usb = IntentFilter()
            usb.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            usb.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            ContextCompat.registerReceiver(app, r, usb, ContextCompat.RECEIVER_EXPORTED)
            receiver = r
        } catch (t: Throwable) { }
        if (Build.VERSION.SDK_INT >= 30) try {
            val sm = app.getSystemService(StorageManager::class.java)
            val cb = object : StorageManager.StorageVolumeCallback() {
                override fun onStateChanged(volume: StorageVolume) { later(350L) }
            }
            sm?.registerStorageVolumeCallback(ContextCompat.getMainExecutor(app), cb)
            callback = cb
        } catch (t: Throwable) { }
    }

    private fun storageUsb(ctx: Context): Boolean = try {
        val um = ctx.getSystemService(Context.USB_SERVICE) as? UsbManager
        um?.deviceList?.values?.any { d ->
            d.deviceClass == UsbConstants.USB_CLASS_MASS_STORAGE ||
                (0 until d.interfaceCount).any { d.getInterface(it).interfaceClass == UsbConstants.USB_CLASS_MASS_STORAGE }
        } ?: false
    } catch (t: Throwable) { false }

    /** Android names drives "SanDisk USB drive" or "SD card"; the word decides, the USB port backs it up. */
    fun looksUsb(ctx: Context, label: String): Boolean {
        val l = label.lowercase()
        if (l.contains("usb") || l.contains("drive") || l.contains("disk")) return true
        if (l.contains("sd") || l.contains("card")) return false
        return storageUsb(ctx)
    }

    /** Blocking. Drives that are plugged in but cannot be opened. */
    fun unreadable(ctx: Context): List<BadDrive> {
        val out = ArrayList<BadDrive>()
        var open = 0
        try {
            val sm = ctx.getSystemService(StorageManager::class.java) ?: return out
            for (v in sm.storageVolumes) {
                if (v.isPrimary) continue
                val label = try { v.getDescription(ctx) } catch (t: Throwable) { null } ?: "Drive"
                when (try { v.state } catch (t: Throwable) { null }) {
                    Environment.MEDIA_UNMOUNTABLE, Environment.MEDIA_NOFS -> out.add(BadDrive(label, CANT_READ))
                    Environment.MEDIA_CHECKING -> out.add(BadDrive(label, "Android is checking this drive. It opens when that is done."))
                    Environment.MEDIA_SHARED -> out.add(BadDrive(label, "It is in use by a computer over USB."))
                    Environment.MEDIA_MOUNTED, Environment.MEDIA_MOUNTED_READ_ONLY -> open++
                }
            }
        } catch (t: Throwable) { }
        // A hard disk in a format Android does not know is often not listed at all, only seen on the USB port.
        if (open == 0 && out.isEmpty() && storageUsb(ctx)) out.add(BadDrive("USB drive", CANT_READ))
        return out
    }

    private const val CANT_READ =
        "Android can't read this drive's format. Windows hard disks are often NTFS. exFAT works on phones and computers, but formatting erases the drive, so copy its files off first."

    /** Blocking. Unmounts the drive when the helper or root is on. false = the user has to do it in Android's settings. */
    fun eject(path: String): Boolean {
        if (!PrivShell.available()) return false
        val id = path.trimEnd('/').substringAfterLast('/')
        val line = PrivShell.run("sm list-volumes public").out.lines().firstOrNull { it.trim().endsWith(id) } ?: return false
        val vol = line.trim().substringBefore(' ')
        return vol.startsWith("public:") && PrivShell.run("sm unmount " + shq(vol)).ok
    }

    fun openSettings(ctx: Context): Boolean {
        for (a in arrayOf(Settings.ACTION_INTERNAL_STORAGE_SETTINGS, Settings.ACTION_MEMORY_CARD_SETTINGS)) {
            try {
                ctx.startActivity(Intent(a).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return true
            } catch (t: Throwable) { }
        }
        return false
    }
}
