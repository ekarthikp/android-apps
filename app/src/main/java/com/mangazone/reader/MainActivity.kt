package com.mangazone.reader

import android.graphics.Color
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mangazone.reader.data.repo.AppSettings
import com.mangazone.reader.ui.AppRoot
import com.mangazone.reader.ui.components.LocalImageConfig
import com.mangazone.reader.ui.components.imageConfig
import com.mangazone.reader.ui.reader.ReaderKeys
import com.mangazone.reader.ui.theme.MangaZoneTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The app is always dark, so status and navigation bar icons stay light.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        val container = (application as MangaZoneApp).container
        setContent {
            val settings by container.settings.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
            MangaZoneTheme(amoled = settings.amoledBlack) {
                CompositionLocalProvider(LocalImageConfig provides settings.imageConfig()) {
                    AppRoot()
                }
            }
        }
    }

    private fun isVolumeKey(keyCode: Int) =
        keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (ReaderKeys.enabled && isVolumeKey(keyCode)) {
            ReaderKeys.events.tryEmit(if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) 1 else -1)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (ReaderKeys.enabled && isVolumeKey(keyCode)) return true
        return super.onKeyUp(keyCode, event)
    }
}
