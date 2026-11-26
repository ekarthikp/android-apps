package com.karthik.unicorn

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

// check:allow qsTile startActivityAndCollapse startActivity

/** Quick settings tile: tapping it opens the app. */
class QuickTile : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        try {
            val tile: Tile = qsTile ?: return
            tile.state = Tile.STATE_INACTIVE
            tile.label = "Unicorn Explorer"
            tile.updateTile()
        } catch (t: Throwable) { }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        super.onClick()
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                val pi = PendingIntent.getActivity(
                    this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                startActivityAndCollapse(pi)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        } catch (t: Throwable) {
            try { startActivity(intent) } catch (e: Throwable) { }
        }
    }
}
