package com.example.wristchord.presentation

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import com.example.wristchord.presentation.ui.ChordScreen
import com.example.wristchord.presentation.ui.SavedSongsScreen
import com.example.wristchord.presentation.ui.SearchScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            WristChordApp()
        }
    }
}

@Composable
fun WristChordApp() {
    val navController = rememberSwipeDismissableNavController()

    // Using the plain Material3 MaterialTheme here. If your project's
    // `theme` package already defines a WristChordTheme wrapper (Android
    // Studio's Wear template usually generates one), swap this for that
    // to pick up your app's custom color scheme/typography instead.
    MaterialTheme {
        // AppScaffold registers the app with the system's rotary-input
        // (bezel/crown) dispatch. Without it, touch still works (it's
        // direct hit-testing) but physical rotary input may never reach
        // any screen's scroll handling at all — a likely cause if the
        // bezel does nothing while touch scrolling works fine.
        AppScaffold {
            SwipeDismissableNavHost(
                navController = navController,
                startDestination = "saved"
            ) {
                composable("saved") {
                    SavedSongsScreen(
                        onSongSelected = { tabId, transposeSemitones ->
                            navController.navigate("chord/$tabId/$transposeSemitones")
                        },
                        onSearchInstead = { navController.navigate("search") }
                    )
                }
                composable("search") {
                    SearchScreen(onTabSelected = { tabId ->
                        // Ad-hoc searches (not saved) always start untransposed.
                        navController.navigate("chord/$tabId/0")
                    })
                }
                composable(
                    route = "chord/{tabId}/{transposeSemitones}"
                ) { backStackEntry ->
                    val tabId = backStackEntry.arguments?.getString("tabId")?.toLongOrNull() ?: return@composable
                    val transposeSemitones = backStackEntry.arguments?.getString("transposeSemitones")?.toIntOrNull() ?: 0
                    ChordScreen(tabId = tabId, transposeSemitones = transposeSemitones)
                }
            }
        }
    }
}