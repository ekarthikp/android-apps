package com.ekarthikp.taipeitalk

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.ekarthikp.taipeitalk.ui.AppRoot
import com.ekarthikp.taipeitalk.ui.AppTheme
import com.ekarthikp.taipeitalk.zen.BlockActivity

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handle(intent)
        setContent { AppTheme { AppRoot(vm) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onResume() {
        super.onResume()
        vm.onResume()
    }

    private fun handle(intent: Intent?) {
        when (intent?.getStringExtra(EXTRA_ACTION)) {
            ACTION_ZEN_REVIEW -> vm.startZenReview()
        }
        intent?.removeExtra(EXTRA_ACTION)
        // Screenshot tour for CI. Ignored on real phones.
        val shot = intent?.getStringExtra("shot")
        if (shot != null && isEmulator()) {
            if (shot == "block") {
                startActivity(Intent(this, BlockActivity::class.java).putExtra(BlockActivity.EXTRA_PKG, "com.google.android.youtube"))
            } else {
                vm.demo(shot)
            }
        }
        intent?.removeExtra("shot")
    }

    private fun isEmulator(): Boolean =
        Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish") ||
            Build.FINGERPRINT.startsWith("generic") || Build.PRODUCT.startsWith("sdk_gphone")

    companion object {
        const val EXTRA_ACTION = "action"
        const val ACTION_ZEN_REVIEW = "zen_review"
    }
}
