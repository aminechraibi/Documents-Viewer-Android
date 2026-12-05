package com.example

import android.content.Context
import android.content.ContextWrapper
import android.content.res.AssetManager
import android.content.res.Configuration
import android.content.res.Resources
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.core.model.AppLanguage
import com.example.core.model.UserPreferences
import com.example.features.favorites.FavoritesScreen
import com.example.features.favorites.FavoritesViewModel
import com.example.features.home.HomeScreen
import com.example.features.home.HomeViewModel
import com.example.features.settings.SettingsScreen
import com.example.features.settings.SettingsViewModel
import com.example.features.viewer.ViewerScreen
import com.example.features.viewer.ViewerViewModel
import com.example.ui.theme.DocumentsViewerTheme
import kotlinx.serialization.Serializable
import java.util.Locale

@Serializable
object HomeRoute

@Serializable
object FavoritesRoute

@Serializable
object SettingsRoute

@Serializable
data class ViewerRoute(
    val uriString: String,
    val intentFlags: Int = 0
)

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Readium EpubNavigatorFragment is dynamically attached via EpubNavigatorFactory (no zero-arg constructor).
        // Stripping stale fragment manager state prevents Fragment$InstantiationException after process death.
        savedInstanceState?.remove("android:support:fragments")
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as DocumentsViewerApplication
        setContent {
            val prefs by app.container.preferencesRepository.preferencesFlow
                .collectAsStateWithLifecycle(initialValue = UserPreferences())
            DocumentsViewerRoot(
                app = app,
                preferences = prefs
            )
        }
    }
}

private class LocalizedActivityContextWrapper(
    base: Context,
    private val configContext: Context
) : ContextWrapper(base) {
    override fun getResources(): Resources = configContext.resources
    override fun getAssets(): AssetManager = configContext.assets
}

@Composable
fun DocumentsViewerRoot(
    app: DocumentsViewerApplication,
    preferences: UserPreferences
) {
    val baseContext = LocalContext.current
    val activityResultOwner = LocalActivityResultRegistryOwner.current
    val backPressedOwner = LocalOnBackPressedDispatcherOwner.current

    val localizedConfig = remember(baseContext, preferences.language) {
        val locale = Locale.forLanguageTag(preferences.language.code)
        Configuration(baseContext.resources.configuration).apply {
            setLocale(locale)
            setLayoutDirection(locale)
        }
    }
    val localizedContext = remember(baseContext, localizedConfig) {
        val configCtx = baseContext.createConfigurationContext(localizedConfig)
        LocalizedActivityContextWrapper(base = baseContext, configContext = configCtx)
    }
    val layoutDir = if (preferences.language == AppLanguage.ARABIC) {
        LayoutDirection.Rtl
    } else {
        LayoutDirection.Ltr
    }

    val providedValues = remember(
        localizedContext,
        localizedConfig,
        layoutDir,
        activityResultOwner,
        backPressedOwner
    ) {
        buildList {
            add(LocalContext provides localizedContext)
            add(LocalConfiguration provides localizedConfig)
            add(LocalLayoutDirection provides layoutDir)
            if (activityResultOwner != null) {
                add(LocalActivityResultRegistryOwner provides activityResultOwner)
            }
            if (backPressedOwner != null) {
                add(LocalOnBackPressedDispatcherOwner provides backPressedOwner)
            }
        }.toTypedArray()
    }

    CompositionLocalProvider(*providedValues) {
        DocumentsViewerTheme(
            themeMode = preferences.themeMode,
            useDynamicColor = preferences.useDynamicColor
        ) {
            val navController = rememberNavController()
            val backStackEntry by navController.currentBackStackEntryAsState()
            val currentDestination = backStackEntry?.destination
            val showBottomOrRailNav = currentDestination?.hasRoute<ViewerRoute>() != true

            val openUriInViewer: (Uri) -> Unit = { uri ->
                navController.navigate(ViewerRoute(uriString = uri.toString(), intentFlags = 0))
            }

            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val useNavigationRail = maxWidth >= 600.dp

                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    containerColor = MaterialTheme.colorScheme.background,
                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                    bottomBar = {
                        if (showBottomOrRailNav && !useNavigationRail) {
                            NavigationBar(
                                modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars)
                            ) {
                                NavigationBarItem(
                                    selected = currentDestination?.hasRoute<HomeRoute>() == true,
                                    onClick = {
                                        navController.navigate(HomeRoute) {
                                            popUpTo(HomeRoute) { saveState = true }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    },
                                    icon = {
                                        Icon(
                                            if (currentDestination?.hasRoute<HomeRoute>() == true) Icons.Filled.Home else Icons.Outlined.Home,
                                            contentDescription = stringResource(R.string.nav_home)
                                        )
                                    },
                                    label = { Text(stringResource(R.string.nav_home)) },
                                    modifier = Modifier.testTag("nav_home")
                                )
                                NavigationBarItem(
                                    selected = currentDestination?.hasRoute<FavoritesRoute>() == true,
                                    onClick = {
                                        navController.navigate(FavoritesRoute) {
                                            popUpTo(HomeRoute) { saveState = true }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    },
                                    icon = {
                                        Icon(
                                            if (currentDestination?.hasRoute<FavoritesRoute>() == true) Icons.Filled.Star else Icons.Outlined.StarOutline,
                                            contentDescription = stringResource(R.string.nav_favorites)
                                        )
                                    },
                                    label = { Text(stringResource(R.string.nav_favorites)) },
                                    modifier = Modifier.testTag("nav_favorites")
                                )
                                NavigationBarItem(
                                    selected = currentDestination?.hasRoute<SettingsRoute>() == true,
                                    onClick = {
                                        navController.navigate(SettingsRoute) {
                                            popUpTo(HomeRoute) { saveState = true }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    },
                                    icon = {
                                        Icon(
                                            if (currentDestination?.hasRoute<SettingsRoute>() == true) Icons.Filled.Settings else Icons.Outlined.Settings,
                                            contentDescription = stringResource(R.string.nav_settings)
                                        )
                                    },
                                    label = { Text(stringResource(R.string.nav_settings)) },
                                    modifier = Modifier.testTag("nav_settings")
                                )
                            }
                        }
                    }
                ) { innerPadding ->
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        if (showBottomOrRailNav && useNavigationRail) {
                            NavigationRail {
                                NavigationRailItem(
                                    selected = currentDestination?.hasRoute<HomeRoute>() == true,
                                    onClick = {
                                        navController.navigate(HomeRoute) {
                                            popUpTo(HomeRoute) { saveState = true }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    },
                                    icon = { Icon(Icons.Filled.Home, contentDescription = stringResource(R.string.nav_home)) },
                                    label = { Text(stringResource(R.string.nav_home)) }
                                )
                                NavigationRailItem(
                                    selected = currentDestination?.hasRoute<FavoritesRoute>() == true,
                                    onClick = {
                                        navController.navigate(FavoritesRoute) {
                                            popUpTo(HomeRoute) { saveState = true }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    },
                                    icon = { Icon(Icons.Filled.Star, contentDescription = stringResource(R.string.nav_favorites)) },
                                    label = { Text(stringResource(R.string.nav_favorites)) }
                                )
                                NavigationRailItem(
                                    selected = currentDestination?.hasRoute<SettingsRoute>() == true,
                                    onClick = {
                                        navController.navigate(SettingsRoute) {
                                            popUpTo(HomeRoute) { saveState = true }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    },
                                    icon = { Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.nav_settings)) },
                                    label = { Text(stringResource(R.string.nav_settings)) }
                                )
                            }
                        }

                        NavHost(
                            navController = navController,
                            startDestination = HomeRoute,
                            modifier = Modifier.weight(1f)
                        ) {
                            composable<HomeRoute> {
                                val vm: HomeViewModel = viewModel(factory = HomeViewModel.Factory(app.container))
                                HomeScreen(viewModel = vm, onOpenUri = openUriInViewer)
                            }
                            composable<FavoritesRoute> {
                                val vm: FavoritesViewModel = viewModel(factory = FavoritesViewModel.Factory(app.container))
                                FavoritesScreen(viewModel = vm, onOpenUri = openUriInViewer)
                            }
                            composable<SettingsRoute> {
                                val vm: SettingsViewModel = viewModel(factory = SettingsViewModel.Factory(app.container))
                                SettingsScreen(
                                    viewModel = vm,
                                    onLanguageSelected = { /* Reactive preferencesFlow updates CompositionLocal immediately */ }
                                )
                            }
                            composable<ViewerRoute> { entry ->
                                val route: ViewerRoute = entry.toRoute()
                                val vm: ViewerViewModel = viewModel(factory = ViewerViewModel.Factory(app, app.container))
                                LaunchedEffect(route.uriString) {
                                    vm.openUri(route.uriString, route.intentFlags)
                                }
                                ViewerScreen(
                                    viewModel = vm,
                                    onBack = { navController.popBackStack() },
                                    onReopenUri = { newUri ->
                                        vm.openUri(newUri.toString(), 0)
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
