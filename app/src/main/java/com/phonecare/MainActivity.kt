package com.phonecare

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phonecare.permissions.PermissionManager
import com.phonecare.sync.BootReceiver
import com.phonecare.sync.MonitoringService

class MainActivity : ComponentActivity() {

    private var permissionTick by mutableStateOf(0)

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        permissionTick++
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        BootReceiver.scheduleSync(this)

        setContent {
            MaterialTheme {
                var refresh by remember { mutableStateOf(0) }
                val snapshot = remember(refresh, permissionTick) {
                    DeviceInfo.getSnapshot(this@MainActivity)
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFF070B14))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "PHONE CARE",
                            color = Color(0xFF4DA3FF),
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold
                        )

                        DashboardCard(title = "Device") {
                            InfoRow("Name", snapshot.model)
                            InfoRow("System", snapshot.androidVersion)
                            InfoRow("Battery", "${snapshot.batteryPercent}% ${if (snapshot.charging) "(Charging)" else ""}")
                            InfoRow("RAM", "${snapshot.ramUsedMb} MB / ${snapshot.ramTotalMb} MB")
                            InfoRow("Storage", String.format("%.1f GB / %.1f GB", snapshot.storageUsedGb, snapshot.storageTotalGb))
                            InfoRow("Network", if (snapshot.networkConnected) "Connected ✅" else "Offline ❌")
                        }

                        DashboardCard(title = "Permissions (One-Time Setup)") {
                            val missing = PermissionManager.getMissingPermissions(this@MainActivity)
                            PermissionManager.requiredPermissions.forEach { item ->
                                val granted = PermissionManager.isGranted(this@MainActivity, item.permission)
                                InfoRow(
                                    label = item.title,
                                    value = if (granted) "Granted ✅" else "Not granted ❌"
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            if (missing.isNotEmpty()) {
                                Button(
                                    onClick = {
                                        permissionLauncher.launch(
                                            missing.map { it.permission }.toTypedArray()
                                        )
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Grant Missing Permissions (${missing.size})")
                                }
                            } else {
                                Text(
                                    "All permissions granted. No prompts will repeat.",
                                    color = Color(0xFF66E08A)
                                )
                            }
                        }

                        DashboardCard(title = "Background Monitoring") {
                            Text(
                                "Foreground service shows a permanent notification. WorkManager syncs every 15 minutes and restores after reboot.",
                                color = Color(0xFFB0C4DE),
                                fontSize = 13.sp
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = { MonitoringService.start(this@MainActivity) },
                                    modifier = Modifier.weight(1f)
                                ) { Text("Start") }
                                OutlinedButton(
                                    onClick = { MonitoringService.stop(this@MainActivity) },
                                    modifier = Modifier.weight(1f)
                                ) { Text("Stop") }
                            }
                        }

                        OutlinedButton(
                            onClick = { refresh++ },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Refresh Device Info")
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun DashboardCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF101A2E), RoundedCornerShape(16.dp))
            .padding(14.dp)
    ) {
        Text(
            text = title,
            color = Color(0xFF4DA3FF),
            fontWeight = FontWeight.SemiBold,
            fontSize = 16.sp
        )
        Spacer(Modifier.height(8.dp))
        content()
    }
}

@Composable
fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = Color(0xFF8AA0BC))
        Text(value, color = Color.White, fontWeight = FontWeight.Medium)
    }
}
