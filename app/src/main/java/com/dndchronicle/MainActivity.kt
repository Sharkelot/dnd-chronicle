package com.dndchronicle

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.dndchronicle.ui.LibraryScreen
import com.dndchronicle.ui.ModelsScreen
import com.dndchronicle.ui.RecordScreen
import com.dndchronicle.ui.SessionDetailScreen
import com.dndchronicle.ui.SettingsScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as ChronicleApp).container
        setContent {
            MaterialTheme {
                val nav = rememberNavController()
                NavHost(navController = nav, startDestination = "library") {
                    composable("library") { LibraryScreen(container, nav) }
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