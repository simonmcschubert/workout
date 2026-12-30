package io.github.simonmcschubert.workout

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.delay

private val Ink = Color(0xFF121A1C)
private val Muted = Color(0xFF5A6568)
private val Paper = Color(0xFFEEF2F1)

class MainActivity : ComponentActivity() {
    private val app get() = application as WorkoutApp
    private var allowed by mutableStateOf(false)
    private var message by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent { Screen() }
    }

    override fun onStart() {
        super.onStart()
        app.screenVisible = true
        allowed = BluetoothDevices.PERMISSIONS.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        if (allowed) app.devices.start()
    }

    override fun onStop() {
        super.onStop()
        app.screenVisible = false
        if (!isChangingConfigurations && app.recorder.state.value.startedAt == null) app.devices.stop()
    }

    @Composable
    private fun Screen() {
        val devices by app.devices.state.collectAsState()
        val recorder by app.recorder.state.collectAsState()
        val recording = recorder.startedAt != null
        val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answers ->
            allowed = BluetoothDevices.PERMISSIONS.all { answers[it] == true }
            if (allowed) app.devices.start() else openSettings()
        }

        Column(Modifier.fillMaxSize().background(Paper).safeDrawingPadding().padding(20.dp)) {
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Label("Test recording", 28, weight = FontWeight.Bold)
                when {
                    !allowed -> Label("The app needs Bluetooth to reach the PM5 and the chest strap.", 18, color = Muted)
                    !devices.bluetoothOn -> Label("Bluetooth is off. Turn it on in the quick settings.", 18, weight = FontWeight.Bold)
                    else -> Devices(devices)
                }
                for (problem in listOfNotNull(devices.problem, recorder.problem, message)) Label(problem, 18, weight = FontWeight.Bold)
                if (!recording) Files(recorder.files)
            }
            if (recording) Elapsed(recorder)
            when {
                !allowed -> BigButton("Allow Bluetooth") {
                    ask.launch((BluetoothDevices.PERMISSIONS + Manifest.permission.POST_NOTIFICATIONS).toTypedArray())
                }
                recording -> BigButton("Stop and save") { RecordingService.stop(this@MainActivity) }
                else -> BigButton("Start recording") {
                    message = null
                    RecordingService.start(this@MainActivity)
                }
            }
        }
    }

    @Composable
    private fun Devices(state: DevicesState) {
        val general = state.general
        val additional = state.additional
        Device(state, Kind.PM5) {
            if (general != null && additional != null) {
                Value("Distance", String.format(Locale.ROOT, "%.1f m", general.distanceDm / 10.0))
                Value("Time", clock(general.elapsedMs))
                Value("Pace", if (additional.paceMs > 0) clock(additional.paceMs) + " /500 m" else "none")
                Value("Strokes per minute", additional.strokeRate.toString())
                Value("Heart rate at the PM5", additional.heartRate?.let { "$it bpm" } ?: "none")
                Value("PM5 state", "${general.workoutType} / ${general.workoutState} / ${general.rowingState}")
            }
        }
        Device(state, Kind.STRAP) {
            state.heartRate?.let { Value("Heart rate", if (it.contact == false) "${it.bpm} bpm, no skin contact" else "${it.bpm} bpm") }
        }
    }

    @Composable
    private fun Device(state: DevicesState, kind: Kind, values: @Composable () -> Unit) {
        val link = state.links.getValue(kind)
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.White).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Label(kind.label, 22, weight = FontWeight.Bold)
            val status = when (link) {
                Link.Searching -> if (kind == Kind.PM5) "Searching. On the PM5, open Connect." else "Searching. Wear the strap, so that it turns on."
                is Link.Connecting -> "Connecting to ${link.name}"
                is Link.Connected -> "Connected to ${link.name}"
                is Link.Lost -> "Lost ${link.name}, reconnecting"
            }
            Label(status, 17, color = Muted)
            values()
            for (found in state.found.filter { it.kind == kind }) {
                SmallButton("Connect ${found.name}") { app.devices.choose(found) }
            }
            if (link != Link.Searching) SmallButton("Use another one") { app.devices.forget(kind) }
        }
    }

    @Composable
    private fun Elapsed(state: RecorderState) {
        var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
        LaunchedEffect(Unit) {
            while (true) {
                now = SystemClock.elapsedRealtime()
                delay(500)
            }
        }
        Label(
            "Recording ${clock(now - (state.startedAt ?: now))}, ${state.packets} packets",
            20, Modifier.padding(vertical = 12.dp), FontWeight.Bold,
        )
    }

    @Composable
    private fun Files(files: List<File>) {
        if (files.isEmpty()) return
        var saving by remember { mutableStateOf<File?>(null) }
        val save = rememberLauncherForActivityResult(CreateDocument("text/tab-separated-values")) { uri ->
            val file = saving
            if (uri != null && file != null) copy(file, uri)
        }
        Label("Recordings", 22, Modifier.padding(top = 10.dp), FontWeight.Bold)
        for (file in files) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Label("${file.nameWithoutExtension}\n${file.length() / 1024} KB", 17, modifier = Modifier.weight(1f))
                SmallButton("Save to files") {
                    saving = file
                    save.launch("workout-${file.name}")
                }
            }
        }
    }

    private fun copy(file: File, to: Uri) {
        message = try {
            val out = contentResolver.openOutputStream(to) ?: throw IOException("no access")
            out.use { target -> file.inputStream().use { it.copyTo(target) } }
            "Saved ${file.name}."
        } catch (e: IOException) {
            "Could not save the file: ${e.message}"
        }
    }

    /** After two refusals Android no longer asks, so only the settings help. */
    private fun openSettings() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    }
}

@Composable
private fun Label(
    text: String,
    size: Int,
    modifier: Modifier = Modifier,
    weight: FontWeight = FontWeight.Normal,
    color: Color = Ink,
) = BasicText(
    text, modifier,
    TextStyle(color = color, fontSize = size.sp, lineHeight = (size * 1.3).sp, fontWeight = weight, fontFeatureSettings = "tnum"),
)

@Composable
private fun Value(name: String, value: String) = Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
    Label(name, 18, color = Muted)
    Label(value, 18, weight = FontWeight.SemiBold)
}

@Composable
private fun BigButton(text: String, onClick: () -> Unit) = Box(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Ink)
        .clickable(role = Role.Button, onClick = onClick).heightIn(min = 76.dp),
    Alignment.Center,
) { Label(text, 24, weight = FontWeight.Bold, color = Color.White) }

@Composable
private fun SmallButton(text: String, onClick: () -> Unit) = Box(
    Modifier.clip(RoundedCornerShape(10.dp)).background(Paper)
        .clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 14.dp),
    Alignment.Center,
) { Label(text, 17, weight = FontWeight.SemiBold) }

private fun clock(ms: Long): String {
    val seconds = ms / 1000
    return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
}
