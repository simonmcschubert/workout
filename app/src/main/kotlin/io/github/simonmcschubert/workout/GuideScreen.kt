package io.github.simonmcschubert.workout

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.simonmcschubert.workout.core.Kind
import io.github.simonmcschubert.workout.core.Plan

/** The first steps: allow Bluetooth, connect both devices once. Every step can be skipped. */
@Composable
fun GuideScreen(app: WorkoutApp, guide: Screen.Guide, allowed: Boolean, onAllow: () -> Unit, onBack: () -> Unit) {
    val devices by app.devices.state.collectAsState()
    fun go(step: Int) {
        app.screen = guide.copy(step = step)
    }
    fun finish() {
        app.store.guided = true
        app.screen = Screen.Start
    }
    val before = remember { allowed }
    LaunchedEffect(allowed) { if (allowed && !before && guide.step == 0) go(1) }
    Column(Modifier.fillMaxSize().background(Night).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp)) {
                if (guide.step > 0) IconButton(Icons.Back, "Back", onBack) else if (guide.again) IconButton(Icons.Close, "Close", onBack)
            }
            Row(
                Modifier.weight(1f).semantics { contentDescription = "Step ${guide.step + 1} of $STEPS" },
                Arrangement.spacedBy(4.dp),
            ) {
                for (i in 0..<STEPS) Spacer(Modifier.weight(1f).height(8.dp).background(if (i <= guide.step) Light else Raised, RoundedCornerShape(3.dp)))
            }
            Spacer(Modifier.size(48.dp))
        }
        when (guide.step) {
            0 -> Step(
                Icons.Bluetooth, "Row with one clear screen",
                "Workout sets up your Concept2, shows time, power and heart rate, and keeps every row on this phone. It needs Bluetooth for that.",
                if (allowed) "Next" else "Allow Bluetooth", { if (allowed) go(1) else onAllow() },
                if (allowed) null else "Not now", ::finish,
            )
            1 -> Device(
                app, devices, Kind.PM5, "Connect your PM5",
                "Wake the monitor with its Menu button. If there are several, compare the serial number on its back.",
                "I don't have one here",
            ) { go(2) }
            2 -> Device(
                app, devices, Kind.STRAP, "Put on your heart rate strap",
                "Slightly wet, it shows up here. Any Bluetooth strap works.",
                "Row without heart rate",
            ) { go(3) }
            else -> Step(null, "Ready to row", "Connected devices are remembered. Pick a workout and tap Start.", "Choose a workout", ::finish)
        }
    }
}

private const val STEPS = 4

@Composable
private fun ColumnScope.Device(app: WorkoutApp, devices: DevicesState, kind: Kind, title: String, text: String, skip: String, onNext: () -> Unit) {
    val on = devices.connected(kind)
    KeepSearching(app)
    Step(
        if (kind == Kind.PM5) Icons.Monitor else Icons.Heart, title, text,
        if (on) "Next" else null, onNext, if (on) null else skip, onNext,
    ) {
        Column(Modifier.padding(top = 20.dp)) {
            if (devices.bluetoothOn) Group({ DeviceLines(app, devices, kind, side = 18.dp) }) else BluetoothOff()
        }
    }
}

@Composable
private fun ColumnScope.Step(
    icon: ImageVector?,
    title: String,
    text: String,
    main: String?,
    onMain: () -> Unit,
    other: String? = null,
    onOther: () -> Unit = {},
    more: @Composable () -> Unit = {},
) {
    BoxWithConstraints(Modifier.weight(1f)) {
        // At the bottom, near the thumb; with large text it scrolls.
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(horizontal = 20.dp), Arrangement.SpaceBetween) {
            Box(Modifier.fillMaxWidth().padding(vertical = 40.dp).heightIn(min = 180.dp), Alignment.Center) {
                if (icon != null) Icon(icon, size = 132.dp) else PlanShape(Plan.BUILT_IN[0], 130.dp, Modifier.padding(horizontal = 60.dp))
            }
            Column(Modifier.padding(bottom = 16.dp)) {
                Label(title, 34, Modifier.semantics { heading() }, FontWeight.Bold)
                Label(text, 19, Modifier.padding(top = 10.dp), color = Color(0xFFC3CDCF))
                more()
            }
        }
    }
    Column(Modifier.padding(20.dp, 8.dp, 20.dp, 16.dp), Arrangement.spacedBy(10.dp)) {
        if (main != null) BigButton(main, Modifier.fillMaxWidth(), onClick = onMain)
        if (other != null) BigButton(other, Modifier.fillMaxWidth(), main = false, onClick = onOther)
    }
}
