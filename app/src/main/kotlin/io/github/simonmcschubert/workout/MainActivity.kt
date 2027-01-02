package io.github.simonmcschubert.workout

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.Settings
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import io.github.simonmcschubert.workout.core.Live
import io.github.simonmcschubert.workout.core.Workout
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val app get() = application as WorkoutApp
    private var allowed by mutableStateOf(false)
    private val messages = SnackbarHostState()

    override fun onCreate(savedInstanceState: Bundle?) {
        val dark = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(dark, dark)
        super.onCreate(savedInstanceState)
        window.isNavigationBarContrastEnforced = false
        setContent { AppTheme { Content() } }
    }

    override fun onStart() {
        super.onStart()
        app.visible++
        allowed = app.mayUseBluetooth
        if (allowed) app.devices.start()
        // Access may have changed in the settings, and what failed before may work now.
        app.syncHealth()
    }

    override fun onStop() {
        super.onStop()
        app.visible--
        if (!isChangingConfigurations) app.releaseDevices()
    }

    @Composable
    private fun Content() {
        val run by app.runner.run.collectAsState()
        val settings by app.store.settings.collectAsState()
        val live = run != Run.Idle
        // The rest is light at the top, everything else is dark.
        val rest = (run as? Run.Running)?.live?.phase?.work == false
        LaunchedEffect(rest, live) {
            WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = rest
            val keepOn = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            if (live) window.addFlags(keepOn) else window.clearFlags(keepOn)
        }
        // Null until the database has answered. Not while rowing: every save would read the whole history again.
        val workouts by produceState<List<Workout>?>(null, live) { if (!live) app.store.workouts.collect { value = it } }
        val notInHealth by produceState(emptySet<Long>(), live) { if (!live) app.store.notInHealth.collect { value = it } }
        val history = rememberLazyListState()
        var changed by remember { mutableStateOf(false) }
        var leaving by remember { mutableStateOf<Screen?>(null) }

        fun go(to: Screen) {
            if (changed) leaving = to else app.screen = to
        }
        fun back() {
            parent(app.screen)?.let(::go)
        }
        BackHandler(live || parent(app.screen) != null) {
            when {
                !live -> back()
                (run as? Run.Running)?.live?.stage.let { it == null || it == Live.Stage.READY } -> app.runner.stop()
                else -> moveTaskToBack(true)
            }
        }

        Column(Modifier.fillMaxSize().background(Night).imePadding()) {
            Box(Modifier.weight(1f)) {
                AnimatedContent(if (live) Screen.Live else app.screen, transitionSpec = { change(initialState, targetState) }) { screen ->
                    when (screen) {
                        Screen.Live -> LiveScreen(
                            lastKnown(run.takeIf { live }) ?: run, settings.zones, settings.unit, app.runner::stop, app.runner::startAlone,
                        )
                        Screen.Start -> StartScreen(app, allowed, allow())
                        Screen.History -> HistoryScreen(
                            workouts, if (app.health.state == HealthConnect.State.OFF) emptySet() else notInHealth, settings.unit, history,
                            { app.screen = Screen.Summary(it.startedAt, fromHistory = true) }, { app.screen = Screen.Start },
                        )
                        Screen.Settings -> Settings()
                        Screen.Zones -> ZonesScreen(app, ::back)
                        is Screen.Guide -> GuideScreen(app, screen, allowed, allow(), ::back)
                        is Screen.Edit -> {
                            val plans by app.store.plans.collectAsState(null)
                            val plan = lastKnown(plans?.find { it.id == screen.id })
                            if (plan != null || screen.id == null) {
                                EditScreen(app, plan, { changed = it }, ::back) { app.screen = Screen.Start }
                            }
                        }
                        is Screen.Summary -> {
                            val workout = lastKnown(workouts?.find { it.startedAt == screen.startedAt })
                            if (workout != null) Summary(workout, workout.startedAt !in notInHealth, screen.fromHistory, ::back)
                        }
                    }
                }
                SnackbarHost(messages, Modifier.align(Alignment.BottomCenter).padding(20.dp, 0.dp, 20.dp, 96.dp)) {
                    Label(
                        it.visuals.message, 17,
                        Modifier.fillMaxWidth().background(Light, RoundedCornerShape(16.dp)).padding(18.dp, 15.dp), FontWeight.Medium, Ink,
                    )
                }
            }
            val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
            if (!live && app.screen !is Screen.Guide && !typing) Tabs(app.screen, ::go)
        }
        leaving?.let { to ->
            Ask("Discard your changes?", "This workout is not saved yet.", "Discard", { leaving = null }, "Keep editing") {
                changed = false
                app.screen = to
            }
        }
    }

    /** Where Back leads; null where it leaves the app. */
    private fun parent(screen: Screen): Screen? = when (screen) {
        Screen.Start, Screen.Live -> null
        Screen.History, Screen.Settings, is Screen.Edit -> Screen.Start
        Screen.Zones -> Screen.Settings
        is Screen.Summary -> if (screen.fromHistory) Screen.History else Screen.Start
        is Screen.Guide -> if (screen.step > 0) screen.copy(step = screen.step - 1) else if (screen.again) Screen.Settings else null
    }

    private fun depth(screen: Screen): Int = when (screen) {
        Screen.Start, Screen.History, Screen.Settings, Screen.Live -> 0
        is Screen.Guide -> 1 + screen.step
        else -> 1
    }

    /** Deeper screens come from the right and leave to the right; neighbors only fade. */
    private fun change(from: Screen, to: Screen): ContentTransform {
        val way = if (from == Screen.Live || to == Screen.Live) 0 else (depth(to) - depth(from)).coerceIn(-1, 1)
        return (fadeIn(tween(200)) + slideInHorizontally(tween(260)) { way * it / 8 }) togetherWith
            (fadeOut(tween(120)) + slideOutHorizontally(tween(260)) { -way * it / 8 })
    }

    /** Keeps showing what was there while its screen slides away. */
    @Composable
    private fun <T : Any> lastKnown(value: T?): T? {
        var last by remember { mutableStateOf(value) }
        if (value != null && value != last) last = value
        return value ?: last
    }

    @Composable
    private fun Tabs(screen: Screen, onOpen: (Screen) -> Unit) {
        val tabs = listOf(
            Triple(Screen.Start, "Workouts", Icons.Workouts), Triple(Screen.History, "History", Icons.History), Triple(Screen.Settings, "Settings", Icons.Settings),
        )
        val current = generateSequence(screen, ::parent).first { s -> tabs.any { it.first == s } }
        NavigationBar(containerColor = Surface) {
            for ((tab, name, icon) in tabs) {
                NavigationBarItem(
                    tab == current, { onOpen(tab) }, { Icon(icon) },
                    label = { Label(name, 14, weight = FontWeight.Medium) },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = Light, selectedTextColor = Light, indicatorColor = Raised, unselectedIconColor = Dim, unselectedTextColor = Dim,
                    ),
                )
            }
        }
    }

    /** Asks for the permissions. After two refusals Android no longer does, so only its settings help. */
    @Composable
    private fun allow(): () -> Unit {
        val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            allowed = app.mayUseBluetooth
            if (allowed) app.devices.start() else if (!shouldShowRequestPermissionRationale(Manifest.permission.BLUETOOTH_SCAN)) openSettings()
        }
        return { ask.launch((BluetoothDevices.PERMISSIONS + Manifest.permission.POST_NOTIFICATIONS).toTypedArray()) }
    }

    /** Asks for access to Health Connect. After two refusals, and to take access back, Android's settings are the place. */
    @Composable
    private fun allowHealth(onAllowed: () -> Unit = {}): () -> Unit {
        val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answers ->
            app.syncHealth()
            if (answers.any { it.value }) onAllowed()
            if (answers.isNotEmpty() && answers.none { (permission, given) -> given || shouldShowRequestPermissionRationale(permission) }) openSettings()
        }
        return { if (app.health.state == HealthConnect.State.ON) openSettings() else ask.launch(HealthConnect.ALL.toTypedArray()) }
    }

    @Composable
    private fun Summary(workout: Workout, inHealth: Boolean, fromHistory: Boolean, onClose: () -> Unit) {
        val raw = remember(workout.startedAt) { app.recorder.name(workout.startedAt) }
        val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/tab-separated-values")) { to ->
            if (to != null && raw != null) app.scope.launch { say(if (write(to) { it.write(app.recorder.read(workout.startedAt)) }) "Raw data saved" else "Could not save the file") }
        }
        val settings by app.store.settings.collectAsState()
        val sync: () -> Unit = {
            app.scope.launch { say(if (app.syncHealth(workout.startedAt)) "Synced to Health Connect" else "Could not sync to Health Connect") }
        }
        val allowSync = allowHealth(sync)
        SummaryScreen(
            app, workout, settings.zones, settings.unit, raw?.let { { save.launch("workout-$it") } }, inHealth, allowHealth(),
            onSync = { if (app.health.state == HealthConnect.State.OFF) allowSync() else sync() },
            fromHistory, onClose,
        )
    }

    @Composable
    private fun Settings() {
        val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { to ->
            if (to != null) app.scope.launch {
                var count = 0
                val saved = write(to) {
                    val backup = app.store.backup()
                    count = backup.workouts.size
                    backup.write(it)
                }
                say(if (saved) "Saved $count workouts" else "Could not save the file")
            }
        }
        val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { from ->
            if (from != null) app.scope.launch { say(restore(from)) }
        }
        SettingsScreen(
            app, allowed, allow(),
            onHealth = allowHealth(),
            onBackup = { save.launch("workout-backup-${LocalDate.now()}.json") },
            onRestore = { open.launch(arrayOf("*/*")) },
        )
    }

    private suspend fun say(message: String) {
        messages.currentSnackbarData?.dismiss()
        messages.showSnackbar(message)
    }

    /** Returns whether all of it was written. If not, the file is removed: half a backup must not look like one. */
    private suspend fun write(to: Uri, content: suspend (OutputStream) -> Unit): Boolean = withContext(Dispatchers.IO) {
        var opened = false
        var done = false
        try {
            // "wt" empties an existing file first; "w" may leave its old end behind.
            contentResolver.openOutputStream(to, "wt")?.use {
                opened = true
                content(it)
                it.flush()
                if (it is FileOutputStream) sync(it.fd)
            }
            done = opened
        } catch (e: IOException) {
            Log.w("Workout", "saving a file", e)
        } finally {
            // What could not even be opened may be an older file that is still whole.
            if (!done && (opened || isEmpty(to))) runCatching { DocumentsContract.deleteDocument(contentResolver, to) }
        }
        done
    }

    /** Android reports a full storage only here. Until then it takes everything and then loses the end. */
    private fun sync(file: FileDescriptor) {
        try {
            Os.fsync(file)
        } catch (e: ErrnoException) {
            // An app that passes the file on, such as a cloud, may not know this.
            if (e.errno != OsConstants.EINVAL && e.errno != OsConstants.ENOSYS) throw IOException(e)
        }
    }

    private fun isEmpty(file: Uri) = runCatching { contentResolver.openInputStream(file)?.use { it.read() } == -1 }.getOrDefault(false)

    private suspend fun restore(from: Uri): String {
        val backup = try {
            app.store.restore { contentResolver.openInputStream(from) ?: throw IOException("no answer") }
        } catch (_: IOException) {
            return "Could not read the file"
        } ?: return "This file is not a backup of this app"
        app.addTraces()
        app.syncHealth()
        return "Restored ${backup.workouts.size} workouts"
    }

    private fun openSettings() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    }
}
