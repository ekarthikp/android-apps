package com.kk.moveburst

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class MainActivity : ComponentActivity() {

    private lateinit var vm: MoveBurstViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
        )
        vm = ViewModelProvider(this)[MoveBurstViewModel::class.java]
        setContent { MoveBurstTheme { AppRoot(vm) } }
    }

    override fun onPause() {
        super.onPause()
        // Auto-pause a running workout when the user switches apps (not on rotation).
        if (!isChangingConfigurations) vm.onAppBackgrounded()
    }
}

@Composable
fun MoveBurstTheme(content: @Composable () -> Unit) {
    val scheme = darkColorScheme(
        primary = Palette.Accent,
        onPrimary = Color.White,
        background = Palette.Bg,
        onBackground = Color.White,
        surface = Palette.CardBg,
        onSurface = Color.White,
        surfaceContainerHigh = Palette.CardBg,
    )
    MaterialTheme(colorScheme = scheme, content = content)
}

@Composable
fun AppRoot(vm: MoveBurstViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    Scaffold(containerColor = Palette.Bg, contentColor = Color.White) { inner ->
        val workout = state.workout
        val done = state.done
        when {
            !state.loaded -> Box(Modifier.fillMaxSize())
            state.screen == Screen.WORKOUT && workout != null -> WorkoutScreen(workout, vm, inner)
            state.screen == Screen.DONE && done != null -> DoneScreen(done, state.stats, vm, inner)
            else -> HomeScreen(state, vm, inner)
        }
    }
}
