@file:OptIn(ExperimentalLayoutApi::class)

package com.mangazone.reader.ui

import android.net.Uri
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.mangazone.reader.R
import com.mangazone.reader.ui.detail.DetailScreen
import com.mangazone.reader.ui.discover.DiscoverScreen
import com.mangazone.reader.ui.library.LibraryScreen
import com.mangazone.reader.ui.reader.ReaderScreen
import com.mangazone.reader.ui.settings.SettingsScreen
import com.mangazone.reader.ui.sources.SourceEditScreen
import com.mangazone.reader.ui.sources.SourcesScreen
import com.mangazone.reader.ui.theme.MZ

object Routes {
    const val DISCOVER = "discover"
    const val SOURCES = "sources"
    const val LIBRARY = "library"
    const val SETTINGS = "settings"
    const val DETAIL = "detail/{mangaId}"
    const val READER = "reader/{mangaId}/{chapterId}"
    const val SOURCE_EDIT = "source_edit?id={id}"

    fun detail(mangaId: String) = "detail/$mangaId"
    fun reader(mangaId: String, chapterId: String) = "reader/$mangaId/$chapterId"
    fun sourceEdit(id: String?) = if (id == null) "source_edit" else "source_edit?id=${Uri.encode(id)}"
}

private data class Tab(val route: String, val label: String, val icon: Int)

private val tabs = listOf(
    Tab(Routes.DISCOVER, "Discover", R.drawable.ic_compass),
    Tab(Routes.SOURCES, "Sources", R.drawable.ic_globe),
    Tab(Routes.LIBRARY, "Library", R.drawable.ic_bookmark),
    Tab(Routes.SETTINGS, "Settings", R.drawable.ic_sliders),
)

private fun NavHostController.switchTab(route: String) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

@Composable
fun AppRoot() {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val destination = entry?.destination
    val showBar = tabs.any { it.route == destination?.route }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            if (showBar) {
                NavigationBar {
                    tabs.forEach { tab ->
                        NavigationBarItem(
                            selected = destination?.hierarchy?.any { it.route == tab.route } == true,
                            onClick = { nav.switchTab(tab.route) },
                            icon = { Icon(painterResource(tab.icon), contentDescription = null) },
                            label = { Text(tab.label) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MZ.Rose,
                                selectedTextColor = MZ.Rose,
                                indicatorColor = MZ.Rose.copy(alpha = 0.16f),
                            ),
                        )
                    }
                }
            }
        },
    ) { inner ->
        NavHost(
            navController = nav,
            startDestination = Routes.DISCOVER,
            modifier = Modifier
                .padding(inner)
                .consumeWindowInsets(inner),
        ) {
            composable(Routes.DISCOVER) {
                DiscoverScreen(
                    onOpenManga = { nav.navigate(Routes.detail(it)) },
                    onResume = { mangaId, chapterId -> nav.navigate(Routes.reader(mangaId, chapterId)) },
                    onOpenSources = { nav.switchTab(Routes.SOURCES) },
                )
            }
            composable(Routes.SOURCES) {
                SourcesScreen(
                    onAdd = { nav.navigate(Routes.sourceEdit(null)) },
                    onEdit = { nav.navigate(Routes.sourceEdit(it)) },
                )
            }
            composable(Routes.LIBRARY) {
                LibraryScreen(
                    onOpenManga = { nav.navigate(Routes.detail(it)) },
                    onResume = { mangaId, chapterId -> nav.navigate(Routes.reader(mangaId, chapterId)) },
                )
            }
            composable(Routes.SETTINGS) {
                SettingsScreen()
            }
            composable(
                Routes.DETAIL,
                arguments = listOf(navArgument("mangaId") { type = NavType.StringType }),
            ) {
                DetailScreen(
                    onBack = { nav.popBackStack() },
                    onRead = { mangaId, chapterId -> nav.navigate(Routes.reader(mangaId, chapterId)) },
                )
            }
            composable(
                Routes.READER,
                arguments = listOf(
                    navArgument("mangaId") { type = NavType.StringType },
                    navArgument("chapterId") { type = NavType.StringType },
                ),
            ) {
                ReaderScreen(onBack = { nav.popBackStack() })
            }
            composable(
                Routes.SOURCE_EDIT,
                arguments = listOf(
                    navArgument("id") {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    },
                ),
            ) {
                SourceEditScreen(onDone = { nav.popBackStack() })
            }
        }
    }
}
