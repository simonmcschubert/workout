package io.github.simonmcschubert.workout

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import io.github.simonmcschubert.workout.core.Backup
import io.github.simonmcschubert.workout.core.Workout
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val app get() = application as WorkoutApp
    private var allowed by mutableStateOf(false)
    private var message by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        window.isNavigationBarContrastEnforced = false
        setContent { Content() }
    }

    override fun onStart() {
        super.onStart()
        app.visible = true
        allowed = app.mayUseBluetooth
        if (allowed) app.devices.start()
    }

    override fun onStop() {
        super.onStop()
        app.visible = false
        if (!isChangingConfigurations) app.releaseDevices()
    }

    @Composable
    private fun Content() {
        val run by app.runner.run.collectAsState()
        val settings by app.store.settings.collectAsState()
        val live = run != Run.Idle
        // Dark icons on light screens; while running, only the rest is light.
        val light = !live || (run as? Run.Running)?.live?.phase?.work == false
        LaunchedEffect(light, live) {
            val bars = WindowCompat.getInsetsController(window, window.decorView)
            bars.isAppearanceLightStatusBars = light
            bars.isAppearanceLightNavigationBars = !live
            val keepOn = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            if (live) window.addFlags(keepOn) else window.clearFlags(keepOn)
        }
        if (live) {
            BackHandler { moveTaskToBack(true) }
            LiveScreen(run, settings.zones, app.runner::stop)
            return
        }
        val screen = app.screen
        // Null until the database has answered.
        val workouts by produceState<List<Workout>?>(null) { app.store.workouts.collect { value = it } }
        val back = { app.screen = if ((screen as? Screen.Summary)?.fromHistory == true) Screen.History else Screen.Start }
        BackHandler(screen != Screen.Start, back)
        when (screen) {
            Screen.Start -> Start()
            Screen.History -> HistoryScreen(workouts, { app.screen = Screen.Summary(it.startedAt, fromHistory = true) }, back)
            Screen.Settings -> Settings(back)
            is Screen.Edit -> {
                val plans by app.store.plans.collectAsState(null)
                val plan = plans?.find { it.id == screen.id }
                if (plan != null || screen.id == null) EditScreen(app, plan, back) else Empty()
            }
            is Screen.Summary -> {
                val workout = workouts?.find { it.startedAt == screen.startedAt }
                if (workout != null) key(workout.startedAt) { Summary(workout, back) } else Empty()
            }
        }
    }

    @Composable
    private fun Empty() = Box(Modifier.fillMaxSize().background(Paper))

    @Composable
    private fun Start() {
        val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            allowed = app.mayUseBluetooth
            if (allowed) app.devices.start() else openSettings()
        }
        StartScreen(app, allowed) {
            ask.launch((BluetoothDevices.PERMISSIONS + Manifest.permission.POST_NOTIFICATIONS).toTypedArray())
        }
    }

    @Composable
    private fun Summary(workout: Workout, onClose: () -> Unit) {
        val raw = app.recorder.file(workout.startedAt)
        val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/tab-separated-values")) { to ->
            if (to != null && raw != null) app.scope.launch { write(to) { raw.readBytes() } }
        }
        SummaryScreen(app, workout, app.store.settings.collectAsState().value.zones, raw != null, { save.launch("workout-${raw!!.name}") }, onClose)
    }

    @Composable
    private fun Settings(onBack: () -> Unit) {
        val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { to ->
            if (to != null) app.scope.launch {
                val backup = app.store.backup()
                message = if (write(to) { backup.encode().toByteArray() }) "Saved ${backup.workouts.size} workouts." else "Could not write the file."
            }
        }
        val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { from ->
            if (from != null) app.scope.launch { message = restore(from) }
        }
        LaunchedEffect(Unit) { message = null }
        SettingsScreen(
            app, message,
            onBackup = { save.launch("workout-backup-${LocalDate.now()}.json") },
            onRestore = { open.launch(arrayOf("*/*")) },
            onBack = onBack,
        )
    }

    private suspend fun write(to: Uri, bytes: () -> ByteArray): Boolean = withContext(Dispatchers.IO) {
        try {
            // "wt" empties an existing file first; "w" may leave its old end behind.
            contentResolver.openOutputStream(to, "wt")?.use { it.write(bytes()) } != null
        } catch (_: IOException) {
            false
        }
    }

    private suspend fun restore(from: Uri): String {
        val text = withContext(Dispatchers.IO) {
            try {
                contentResolver.openInputStream(from)?.use { it.readBytes().decodeToString() }
            } catch (_: IOException) {
                null
            }
        } ?: return "Could not read the file."
        val backup = Backup.decode(text) ?: return "This file is not a backup of this app."
        app.store.restore(backup)
        return "Restored ${backup.workouts.size} workouts."
    }

    /** After two refusals Android no longer asks, so only the settings help. */
    private fun openSettings() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    }
}
