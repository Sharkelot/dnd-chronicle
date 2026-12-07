package com.scribegoblin

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.ExperimentalMaterial3AdaptiveNavigationSuiteApi
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.runtime.getValue
import androidx.navigation.NavController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.scribegoblin.ui.ScribeGoblinTheme
import com.scribegoblin.ui.LibraryScreen
import com.scribegoblin.ui.ModelsScreen
import com.scribegoblin.ui.RecordScreen
import com.scribegoblin.ui.SessionDetailScreen
import com.scribegoblin.ui.SettingsScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as ScribeGoblinApp).container
        setContent {
            ScribeGoblinTheme {
                val nav = rememberNavController()
                val backStackEntry by nav.currentBackStackEntryAsState()
                val currentRoute = backStackEntry?.destination?.route

                // Top-level destinations live in the navigation suite (bottom bar on compact
                // windows, side rail on medium/expanded); record and session detail stay
                // pushed screens with their own back navigation.
                @OptIn(ExperimentalMaterial3AdaptiveNavigationSuiteApi::class)
                NavigationSuiteScaffold(
                    navigationSuiteItems = {
                        item(
                            selected = currentRoute == HOME_ROUTE,
                            onClick = { nav.goToTopLevel(HOME_ROUTE) },
                            icon = { Icon(Icons.Default.MenuBook, contentDescription = "Library") },
                            label = { Text("Library") },
                        )
                        item(
                            selected = currentRoute == "models",
                            onClick = { nav.goToTopLevel("models") },
                            icon = { Icon(Icons.Default.Download, contentDescription = "Models") },
                            label = { Text("Models") },
                        )
                        item(
                            selected = currentRoute == "settings",
                            onClick = { nav.goToTopLevel("settings") },
                            icon = { Icon(Icons.Default.Settings, contentDescription = "Settings") },
                            label = { Text("Settings") },
                        )
                    },
                ) {
                    NavHost(navController = nav, startDestination = HOME_ROUTE) {
                        composable(HOME_ROUTE) { LibraryScreen(container, nav) }
                        composable("record/{sessionId}") { entry ->
                            RecordScreen(
                                container,
                                entry.arguments?.getString("sessionId")?.toLongOrNull() ?: 0,
                                nav,
                            )
                        }
                        composable("session/{sessionId}") { entry ->
                            SessionDetailScreen(
                                container,
                                entry.arguments?.getString("sessionId")?.toLongOrNull() ?: 0,
                                nav,
                            )
                        }
                        composable("models") { ModelsScreen(container, nav) }
                        composable("settings") { SettingsScreen(container, nav) }
                    }
                }
            }
        }
    }
}

private const val HOME_ROUTE = "library"

private fun NavController.goToTopLevel(route: String) {
    navigate(route) {
        popUpTo(HOME_ROUTE) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}