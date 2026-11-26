package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.example.data.AppDatabase
import com.example.data.TelemetryRepository
import com.example.telemetry.TelemetryMonitor
import com.example.ui.TelemetryApp
import com.example.ui.TelemetryViewModel
import com.example.ui.theme.MyApplicationTheme

class MainActivity : ComponentActivity() {

    @Suppress("UNCHECKED_CAST")
    private val viewModel: TelemetryViewModel by viewModels {
        object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                val database = AppDatabase.getDatabase(applicationContext)
                val repository = TelemetryRepository(database.telemetryDao())
                val monitor = TelemetryMonitor(applicationContext)
                return TelemetryViewModel(repository, monitor, applicationContext) as T
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MyApplicationTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    TelemetryApp(viewModel = viewModel)
                }
            }
        }
    }
}
