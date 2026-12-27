package com.precisevolumedial.app.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.precisevolumedial.app.R
import com.precisevolumedial.app.ui.equalizer.EqualizerScreen
import com.precisevolumedial.app.ui.equalizer.ProfileSearchScreen
import com.precisevolumedial.app.ui.settings.OverrideScreen
import com.precisevolumedial.app.ui.settings.SettingsScreen
import com.precisevolumedial.app.ui.settings.SettingsViewModel
import com.precisevolumedial.app.ui.theme.PreciseVolumeDialTheme
import com.precisevolumedial.app.ui.theme.Spacing
import com.precisevolumedial.app.ui.update.UpdateDialog
import com.precisevolumedial.app.ui.volume.VolumeScreen
import com.precisevolumedial.app.update.UpdateManager

private enum class Destination(val route: String, val label: Int, val icon: ImageVector?) {
    Volume("volume", R.string.nav_volume, Icons.AutoMirrored.Filled.VolumeUp),
    Equalizer("equalizer", R.string.nav_equalizer, Icons.Filled.Tune),
    Profiles("profiles", R.string.search_title, null),
    Settings("settings", R.string.nav_settings, Icons.Filled.Settings),
    Override("override", R.string.override_title, null),
}

@Composable
fun PreciseVolumeDialApp(updates: UpdateManager) {
    // Activity-scoped so theme and dial preferences stay in sync across destinations.
    val settingsVm: SettingsViewModel = viewModel(factory = AppViewModelProvider.Factory)
    val settings by settingsVm.settings.collectAsStateWithLifecycle()

    PreciseVolumeDialTheme(themeMode = settings.themeMode) {
        UpdateDialog(updates)
        val navController = rememberNavController()
        val backStack by navController.currentBackStackEntryAsState()
        val currentDestination = backStack?.destination
        val bottomDestinations = listOf(Destination.Volume, Destination.Equalizer, Destination.Settings)
        val showBottomBar = currentDestination?.route in (bottomDestinations + Destination.Override).map { it.route }

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                if (showBottomBar) {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                        bottomDestinations.forEach { dest ->
                            NavigationBarItem(
                                selected = currentDestination?.hierarchy?.any { it.route == dest.route || (dest == Destination.Settings && it.route == Destination.Override.route) } == true,
                                onClick = {
                                    navController.navigate(dest.route) {
                                        popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = { Icon(dest.icon!!, contentDescription = null) },
                                label = { Text(stringResource(dest.label)) },
                            )
                        }
                    }
                }
            },
        ) { padding ->
            NavHost(
                navController = navController,
                startDestination = Destination.Volume.route,
                // Small gap between the content and the bottom bar.
                modifier = Modifier.fillMaxSize().padding(padding).padding(bottom = if (showBottomBar) Spacing.s + Spacing.xs else 0.dp),
            ) {
                composable(Destination.Volume.route) {
                    VolumeScreen(settings = settings)
                }
                composable(Destination.Equalizer.route) {
                    EqualizerScreen(onFindProfile = { navController.navigate(Destination.Profiles.route) })
                }
                composable(Destination.Profiles.route) { ProfileSearchScreen(onBack = { navController.popBackStack() }) }
                composable(Destination.Settings.route) { SettingsScreen(onOpenOverride = { navController.navigate(Destination.Override.route) }) }
                composable(Destination.Override.route) { OverrideScreen(onBack = { navController.popBackStack() }) }
            }
        }
    }
}
