package com.phonecare

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.phonecare.consent.ConsentStore

/** Minimal shell so the APK installs: shows active access with Revoke, and the audit log. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = ConsentStore(this)
        setContent {
            MaterialTheme {
                var tick by remember { mutableStateOf(0) }
                Column(Modifier.padding(16.dp)) {
                    Text("PHONE CARE", style = MaterialTheme.typography.headlineSmall)
                    Text("Active access", style = MaterialTheme.typography.titleMedium)
                    val access = remember(tick) { store.activeAccess() }
                    if (access.isEmpty()) Text("No one has access to this device.")
                    access.forEach { g ->
                        Text("${g.controllerName}: ${g.scope}")
                        Button(onClick = { store.revoke(g.pairingId, g.scope); tick++ }) { Text("Revoke") }
                    }
                    Text("Audit log", style = MaterialTheme.typography.titleMedium)
                    remember(tick) { store.auditLog().takeLast(10) }.forEach { Text(it.second) }
                }
            }
        }
    }
}
