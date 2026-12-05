package com.karthik.unicorn

import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Bundle
import android.os.Process
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.IntentCompat

/**
 * "Open with" > Unicorn Text Editor (docs/text-editor-design.md 5.9). Exported for ACTION_VIEW and ACTION_EDIT on
 * content:// and file:// URIs. A content URI is passed to TextEditorScreen as its path string. Standard launch
 * mode: each "Open with" is a new instance in the caller's task, and back returns to the caller.
 */
class TextEditActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        try { CrashLog.install(this) } catch (t: Throwable) { }
        super.onCreate(savedInstanceState)
        try {
            Store.init(this)
            Fs.ownPackage = this.packageName
            try { Access.init(this) } catch (t: Throwable) { }
            enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
                navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            )
            val i = this.intent
            val uri: Uri? = i?.data ?: (if (i == null) null else IntentCompat.getParcelableExtra(i, Intent.EXTRA_STREAM, Uri::class.java))
            if (uri == null) {
                toast(this, "Nothing to open")
                this.finish()
                return
            }
            val scheme = uri.scheme ?: ""
            val target: String = when (scheme) {
                "file" -> uri.path ?: ""
                "content" -> uri.toString()
                else -> ""
            }
            if (target.isEmpty()) {
                toast(this, "Nothing to open")
                this.finish()
                return
            }
            val readOnly = scheme == "content" &&
                this.checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != PackageManager.PERMISSION_GRANTED
            setContent {
                UnicornTheme(Store.settings.theme, Store.settings.accent) {
                    var preview: String? by remember { mutableStateOf<String?>(null) }
                    var hex: String? by remember { mutableStateOf<String?>(null) }
                    BackHandler(enabled = preview != null || hex != null) {
                        hex = null
                        preview = null
                    }
                    // This activity has no AppRoot, so it adds imePadding itself.
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).imePadding()) {
                        val h = hex
                        val p = preview
                        when {
                            h != null -> HexEditorScreen(h, onBack = { hex = null })
                            p != null -> WebViewerScreen(p, onBack = { preview = null })
                            else -> TextEditorScreen(
                                target, readOnly,
                                onBack = { close() },
                                onPreview = { s -> preview = s },
                                onOpenHex = { s -> hex = s },
                            )
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            toast(this, "Couldn't open this file")
            try { this.finish() } catch (x: Throwable) { }
        }
    }

    private fun close() {
        this.finish()
    }
}
