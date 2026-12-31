package io.github.simonmcschubert.workout

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** What Health Connect opens when someone taps the privacy policy of this app. */
class PrivacyActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        val dark = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(dark, dark)
        super.onCreate(savedInstanceState)
        setContent {
            AppTheme {
                Page("Privacy", onBack = ::finish) {
                    Label("Workout writes your rows to Health Connect: time, heart rate, distance, calories, power and speed. It reads nothing from there.", 17)
                    Label("The app has no internet access, no account, no analytics and no crash reports.", 17, Modifier.padding(top = 14.dp))
                    Label("Deleting a workout in the app also deletes it in Health Connect. Which other apps may read it there is your choice.", 17, Modifier.padding(top = 14.dp))
                }
            }
        }
    }
}
