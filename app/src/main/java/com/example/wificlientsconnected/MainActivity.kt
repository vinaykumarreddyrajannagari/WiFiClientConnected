package com.example.wificlientsconnected

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Switch
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.wificlientsconnected.ui.theme.WifiClientsConnectedTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            WifiClientsConnectedTheme {
                DeviceListScreen()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceListScreen() {
    val context = LocalContext.current
    val scanner = remember { NetworkScanner(context.applicationContext) }
    val scope = rememberCoroutineScope()

    var devices by remember { mutableStateOf<List<Device>>(emptyList()) }
    var scanning by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }

    val known = remember { KnownDevices(context.applicationContext) }
    var notify by remember { mutableStateOf(known.notificationsEnabled) }

    fun setNotify(enabled: Boolean) {
        notify = enabled
        known.notificationsEnabled = enabled
        if (enabled) NewDeviceWorker.schedule(context.applicationContext)
        else NewDeviceWorker.cancel(context.applicationContext)
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> setNotify(granted) }

    fun startScan() {
        if (!scanner.isOnWifi()) {
            error = "Not connected to Wi-Fi."
            return
        }
        error = null
        devices = emptyList()
        scanning = true
        job?.cancel()
        job = scope.launch {
            scanner.scan()
                .catch { error = "Scan failed: ${it.message}" }
                .onCompletion {
                    scanning = false
                    // Mark everything the user just saw as known (first scan sets the baseline).
                    if (devices.isNotEmpty()) known.record(devices)
                }
                .collect { devices = it }
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = { TopAppBar(title = { Text("Devices on Wi-Fi") }) },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Button(onClick = ::startScan, enabled = !scanning) {
                    Text(if (scanning) "Scanning…" else "Scan network")
                }
                if (scanning) CircularProgressIndicator(modifier = Modifier.padding(4.dp))
                Text("${devices.size} found", style = MaterialTheme.typography.bodyMedium)
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Notify when a new device joins", style = MaterialTheme.typography.bodyLarge)
                Switch(
                    checked = notify,
                    onCheckedChange = { on ->
                        if (on && Build.VERSION.SDK_INT >= 33 &&
                            !NewDeviceWorker.hasNotificationPermission(context)
                        ) permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        else setNotify(on)
                    },
                )
            }

            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(devices, key = { it.ip }) { DeviceRow(it) }
            }
        }
    }
}

@Composable
fun DeviceRow(device: Device) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            val tags = listOfNotNull(
                "this device".takeIf { device.isThisDevice },
                "router".takeIf { device.isGateway },
            ).joinToString(" · ")
            Text(device.hostname ?: "Unknown device", style = MaterialTheme.typography.titleMedium)
            Text(device.ip, style = MaterialTheme.typography.bodyMedium)
            device.mac?.let {
                Text(
                    "MAC $it" + (device.vendor?.let { v -> " · $v" } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (tags.isNotEmpty()) {
                Text(tags, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}
