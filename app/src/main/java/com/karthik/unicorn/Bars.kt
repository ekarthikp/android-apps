package com.karthik.unicorn

import android.graphics.Color as AndroidColor
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect

/** Status and navigation bar icons follow the page: dark on light themes, light on dark ones. */
fun ComponentActivity.themeBars(dark: Boolean) {
    val s = if (dark) SystemBarStyle.dark(AndroidColor.TRANSPARENT) else SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
    enableEdgeToEdge(statusBarStyle = s, navigationBarStyle = s)
    if (Build.VERSION.SDK_INT >= 29) try { this.window.isNavigationBarContrastEnforced = false } catch (t: Throwable) { }
}

/** The app's theme around a whole activity. */
@Composable
fun ThemedActivity(a: ComponentActivity, content: @Composable () -> Unit) {
    UnicornTheme {
        val dark = LocalLook.current.dark
        LaunchedEffect(dark) { a.themeBars(dark) }
        content()
    }
}
