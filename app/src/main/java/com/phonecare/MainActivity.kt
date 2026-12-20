package com.phonecare

import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.phonecare.consent.Scope
import com.phonecare.media.MediaSessionService
import com.phonecare.permissions.PermissionManager
import com.phonecare.sync.BootReceiver
import com.phonecare.sync.DeviceSyncWorker
import com.phonecare.sync.MonitoringService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private var permissionTick by mutableStateOf(0)

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        permissionTick++
    }

    private fun hasCameraAndMic(): Boolean {
        val camOk = ContextCompat.checkSelfPermission(
            this, android.Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        val micOk = ContextCompat.checkSelfPermission(
            this, android.Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        return camOk && micOk
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        BootReceiver.scheduleSync(this)

        val deviceId = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ANDROID_ID
        ) ?: "unknown_device"

        setContent {
            MaterialTheme {
                var refresh by remember { mutableStateOf(0) }
                val snapshot = remember(refresh, permissionTick) {
                    DeviceInfo.getSnapshot(this@MainActivity)
                }

                val auth = remember { FirebaseAuth.getInstance() }
                var user by remember { mutableStateOf(auth.currentUser) }
                var email by remember { mutableStateOf("") }
                var password by remember { mutableStateOf("") }
                var statusMsg by remember { mutableStateOf("") }
                var busy by remember { mutableStateOf(false) }
                var lastSync by remember { mutableStateOf<Long?>(null) }
                val scope = rememberCoroutineScope()

                var cameraGranted by remember { mutableStateOf(false) }
                var micGranted by remember { mutableStateOf(false) }
                var pendingRequest by remember { mutableStateOf<String?>(null) }

                LaunchedEffect(user, deviceId) {
                    val currentUser = user ?: return@LaunchedEffect
                    val db = FirebaseFirestore.getInstance()
                    val reqRef = db.collection("devices").document(currentUser.uid)
                        .collection("requests").document(deviceId)
                    val grantRef = db.collection("devices").document(currentUser.uid)
                        .collection("grants").document(deviceId)

                    val regReq = reqRef.addSnapshotListener { snap, _ ->
                        if (snap != null && snap.exists()) {
                            val status = snap.getString("status") ?: ""
                            val reqScope = snap.getString("scope")
                            if ((status == "pending" || status == "sent") && reqScope != null) {
                                pendingRequest = reqScope
                            }
                        }
                    }

                    val regGrant = grantRef.addSnapshotListener { snap, _ ->
                        if (snap != null && snap.exists()) {
                            val revoked = snap.getBoolean("revoked") == true
                            val perm = snap.getBoolean("permanent") == true
                            cameraGranted = perm && !revoked && (snap.getBoolean("camera") == true)
                            micGranted = perm && !revoked && (snap.getBoolean("mic") == true)
                        } else {
                            cameraGranted = false
                            micGranted = false
                        }
                    }

                    try {
                        kotlinx.coroutines.awaitCancellation()
                    } finally {
                        regReq.remove()
                        regGrant.remove()
                    }
                }

                LaunchedEffect(pendingRequest, cameraGranted, micGranted, user) {
                    val req = pendingRequest ?: return@LaunchedEffect
                    val currentUser = user ?: return@LaunchedEffect

                    val canStart = when (req) {
                        "CAMERA_LIVE" -> cameraGranted
                        "MIC_LIVE" -> micGranted
                        else -> false
                    }
                    if (canStart) {
                        if (!hasCameraAndMic()) {
                            statusMsg = "Grant Camera + Microphone permissions first"
                            pendingRequest = null
                            return@LaunchedEffect
                        }
                        val endAt = System.currentTimeMillis() + 5 * 60_000L
                        val sc = if (req == "CAMERA_LIVE") Scope.CAMERA_LIVE else Scope.MIC_LIVE
                        MediaSessionService.start(
                            this@MainActivity, sc, endAt,
                            currentUser.email ?: "owner",
                            deviceId
                        )
                        FirebaseFirestore.getInstance()
                            .collection("devices").document(currentUser.uid)
                            .collection("requests").document(deviceId)
                            .update("status", "approved")
                        pendingRequest = null
                    }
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

                        DashboardCard(title = "Cloud Account (Firebase)") {
                            if (user == null) {
                                OutlinedTextField(
                                    value = email,
                                    onValueChange = { email = it },
                                    label = { Text("Email") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(Modifier.height(6.dp))
                                OutlinedTextField(
                                    value = password,
                                    onValueChange = { password = it },
                                    label = { Text("Password (min 6 chars)") },
                                    singleLine = true,
                                    visualTransformation = PasswordVisualTransformation(),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = {
                                            if (!busy) {
                                                busy = true
                                                statusMsg = "Signing in..."
                                                scope.launch {
                                                    try {
                                                        auth.signInWithEmailAndPassword(email.trim(), password).await()
                                                        user = auth.currentUser
                                                        statusMsg = "Signed in ✅"
                                                    } catch (e: Exception) {
                                                        statusMsg = "Sign in failed: ${e.message}"
                                                    } finally { busy = false }
                                                }
                                            }
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) { Text("Sign In") }

                                    OutlinedButton(
                                        onClick = {
                                            if (!busy) {
                                                busy = true
                                                statusMsg = "Creating account..."
                                                scope.launch {
                                                    try {
                                                        auth.createUserWithEmailAndPassword(email.trim(), password).await()
                                                        user = auth.currentUser
                                                        statusMsg = "Account created ✅"
                                                    } catch (e: Exception) {
                                                        statusMsg = "Sign up failed: ${e.message}"
                                                    } finally { busy = false }
                                                }
                                            }
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) { Text("Sign Up") }
                                }
                            } else {
                                InfoRow("Email", user?.email ?: "")
                                InfoRow("UID", (user?.uid ?: "").take(10) + "...")
                                Spacer(Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = {
                                            if (!busy) {
                                                busy = true
                                                statusMsg = "Syncing to Firestore..."
                                                val currentUser = user
                                                scope.launch {
                                                    try {
                                                        if (currentUser != null) {
                                                            val req = OneTimeWorkRequestBuilder<DeviceSyncWorker>().build()
                                                            WorkManager.getInstance(this@MainActivity).enqueue(req)

                                                            withContext(Dispatchers.IO) {
                                                                val snap = DeviceInfo.getSnapshot(this@MainActivity)
                                                                val doc = mapOf(
                                                                    "deviceId" to deviceId,
                                                                    "ownerUid" to currentUser.uid,
                                                                    "model" to snap.model,
                                                                    "androidVersion" to snap.androidVersion,
                                                                    "batteryPercent" to snap.batteryPercent,
                                                                    "charging" to snap.charging,
                                                                    "ramUsedMb" to snap.ramUsedMb,
                                                                    "ramTotalMb" to snap.ramTotalMb,
                                                                    "storageUsedGb" to snap.storageUsedGb,
                                                                    "storageTotalGb" to snap.storageTotalGb,
                                                                    "networkConnected" to snap.networkConnected,
                                                                    "lastSync" to System.currentTimeMillis()
                                                                )
                                                                FirebaseFirestore.getInstance()
                                                                    .collection("devices")
                                                                    .document(currentUser.uid)
                                                                    .collection("phones")
                                                                    .document(deviceId)
                                                                    .set(doc)
                                                                    .await()
                                                            }
                                                            lastSync = System.currentTimeMillis()
                                                            statusMsg = "Synced to Firestore ✅"
                                                        }
                                                    } catch (e: Exception) {
                                                        statusMsg = "Sync failed: ${e.message}"
                                                    } finally { busy = false }
                                                }
                                            }
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) { Text("Sync Now") }

                                    OutlinedButton(
                                        onClick = {
                                            auth.signOut()
                                            user = null
                                            statusMsg = "Signed out"
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) { Text("Sign Out") }
                                }
                            }
                            if (statusMsg.isNotEmpty()) {
                                Spacer(Modifier.height(6.dp))
                                Text(statusMsg, color = Color(0xFFB0C4DE), fontSize = 12.sp)
                            }
                        }

                        val req = pendingRequest
                        if (req != null) {
                            DashboardCard(title = "Incoming Session Request") {
                                Text("Owner requests: $req", color = Color.White)
                                Spacer(Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = {
                                            if (!hasCameraAndMic()) {
                                                statusMsg = "Grant Camera + Microphone permissions first"
                                                pendingRequest = null
                                            } else {
                                                val isCam = req == "CAMERA_LIVE"
                                                val sc = if (isCam) Scope.CAMERA_LIVE else Scope.MIC_LIVE
                                                val endAt = System.currentTimeMillis() + 5 * 60_000L
                                                val currentUser = user
                                                if (currentUser != null) {
                                                    FirebaseFirestore.getInstance()
                                                        .collection("devices").document(currentUser.uid)
                                                        .collection("requests").document(deviceId)
                                                        .update("status", "approved")
                                                    FirebaseFirestore.getInstance()
                                                        .collection("devices").document(currentUser.uid)
                                                        .collection("grants").document(deviceId)
                                                        .set(mapOf(
                                                            "camera" to isCam,
                                                            "mic" to !isCam,
                                                            "permanent" to true,
                                                            "revoked" to false,
                                                            "ownerUid" to currentUser.uid
                                                        ))
                                                }
                                                MediaSessionService.start(
                                                    this@MainActivity, sc, endAt,
                                                    currentUser?.email ?: "owner",
                                                    deviceId
                                                )
                                                pendingRequest = null
                                            }
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) { Text("Approve (Permanent)") }

                                    OutlinedButton(
                                        onClick = {
                                            val currentUser = user
                                            if (currentUser != null) {
                                                FirebaseFirestore.getInstance()
                                                    .collection("devices").document(currentUser.uid)
                                                    .collection("requests").document(deviceId)
                                                    .update("status", "denied")
                                            }
                                            pendingRequest = null
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) { Text("Deny") }
                                }
                            }
                        }

                        DashboardCard(title = "Standing Access (One-Time Approval)") {
                            InfoRow("Camera Access", if (cameraGranted) "Granted (Permanent) ✅" else "Not granted ❌")
                            InfoRow("Microphone Access", if (micGranted) "Granted (Permanent) ✅" else "Not granted ❌")
                            Spacer(Modifier.height(8.dp))
                            if (cameraGranted || micGranted) {
                                OutlinedButton(
                                    onClick = {
                                        val currentUser = user
                                        if (currentUser != null) {
                                            FirebaseFirestore.getInstance()
                                                .collection("devices").document(currentUser.uid)
                                                .collection("grants").document(deviceId)
                                                .update("revoked", true)
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text("Revoke All Standing Access") }
                            } else {
                                Text(
                                    "Approve once when owner requests Camera/Mic. No more prompts unless you revoke.",
                                    color = Color(0xFFB0C4DE),
                                    fontSize = 12.sp
                                )
                            }
                        }

                        DashboardCard(title = "Device") {
                            InfoRow("Name", snapshot.model)
                            InfoRow("Device ID", deviceId.take(8) + "...")
                            InfoRow("System", snapshot.androidVersion)
                            InfoRow("Battery", "${snapshot.batteryPercent}% ${if (snapshot.charging) "(Charging)" else ""}")
                            InfoRow("RAM", "${snapshot.ramUsedMb} MB / ${snapshot.ramTotalMb} MB")
                            InfoRow("Storage", String.format("%.1f GB / %.1f GB", snapshot.storageUsedGb, snapshot.storageTotalGb))
                            InfoRow("Network", if (snapshot.networkConnected) "Connected ✅" else "Offline ❌")
                            InfoRow(
                                "Last sync",
                                lastSync?.let {
                                    java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
                                        .format(java.util.Date(it))
                                } ?: "Never (tap Sync Now)"
                            )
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
