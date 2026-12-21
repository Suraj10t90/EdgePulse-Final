package io.edgepulse

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import io.edgepulse.telemetry.TelemetryEngine
import io.edgepulse.ui.AppRoot
import io.edgepulse.ui.LaunchAnimation
import io.edgepulse.ui.MainViewModel
import io.edgepulse.ui.theme.EdgePulseTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()
    private var engineLease: TelemetryEngine.Lease? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The interface is always dark, so the system bar icons are always light.
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT), navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))
        // Only a fresh launch plays the animation, not a rotation or a return from the background.
        val coldStart = savedInstanceState == null
        setContent {
            var launching by rememberSaveable { mutableStateOf(coldStart) }
            EdgePulseTheme {
                Box(Modifier.fillMaxSize()) {
                    AppRoot(viewModel, launching = launching)
                    if (launching) LaunchAnimation(onFinished = { launching = false })
                }
            }
        }
    }

    // Live readings are produced only while the screen is visible or a recording is running.
    override fun onStart() {
        super.onStart()
        engineLease = (application as EdgePulseApp).container.engine.acquire()
    }

    override fun onStop() {
        engineLease?.release()
        engineLease = null
        super.onStop()
    }
}
