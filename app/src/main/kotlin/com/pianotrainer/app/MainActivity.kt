package com.pianotrainer.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.pianotrainer.app.ui.editor.EditorScreen
import com.pianotrainer.app.ui.library.LibraryScreen
import com.pianotrainer.app.ui.record.RecordScreen
import com.pianotrainer.app.ui.score.ScoreScreen
import com.pianotrainer.app.ui.settings.CalibrationScreen
import com.pianotrainer.app.ui.settings.SettingsScreen
import com.pianotrainer.app.ui.song.SongScreen
import com.pianotrainer.app.ui.theme.PianoTheme

class MainActivity : ComponentActivity() {
    /** A file shared to the app with "Open with", waiting to be imported by the library screen. */
    private val pendingImport = mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIntent(intent)
        setContent {
            PianoTheme {
                val nav = rememberNavController()
                NavHost(navController = nav, startDestination = "library") {
                    composable("library") {
                        LibraryScreen(
                            pendingImport = pendingImport.value,
                            onPendingImportHandled = { pendingImport.value = null },
                            onOpenSong = { id -> nav.navigate("song/$id") },
                            onOpenSettings = { nav.navigate("settings") },
                            onOpenEditor = { id -> nav.navigate("editor/$id") },
                            onOpenSheet = { id -> nav.navigate("sheet/$id") },
                            onRecord = { nav.navigate("record") },
                        )
                    }
                    composable("record") {
                        RecordScreen(
                            onBack = { nav.popBackStack() },
                            onOpenSettings = { nav.navigate("settings") },
                            // Back from the finished sheet goes to the library, not to an empty recorder.
                            onSaved = { id -> nav.navigate("sheet/$id") { popUpTo("library") } },
                        )
                    }
                    composable("sheet/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { entry ->
                        val id = entry.arguments!!.getLong("id")
                        ScoreScreen(songId = id, onBack = { nav.popBackStack() }, onPractice = { nav.navigate("song/$id") })
                    }
                    composable("editor/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { entry ->
                        EditorScreen(songId = entry.arguments!!.getLong("id"), onBack = { nav.popBackStack() })
                    }
                    composable("song/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { entry ->
                        SongScreen(
                            songId = entry.arguments!!.getLong("id"),
                            onBack = { nav.popBackStack() },
                            onOpenSettings = { nav.navigate("settings") },
                        )
                    }
                    composable("settings") {
                        SettingsScreen(onBack = { nav.popBackStack() }, onCalibrate = { nav.navigate("calibrate") })
                    }
                    composable("calibrate") {
                        CalibrationScreen(onBack = { nav.popBackStack() })
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW) intent.data?.let { pendingImport.value = it }
    }
}
