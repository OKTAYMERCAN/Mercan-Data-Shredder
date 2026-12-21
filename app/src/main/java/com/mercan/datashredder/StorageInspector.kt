package com.mercan.datashredder

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.os.Build
import android.os.Environment
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/**
 * Read-only inventory of Android capabilities.
 *
 * This intentionally does not infer UFS/eMMC type or claim hardware sanitize support:
 * Android exposes no universal public API for either.
 */
@Composable
fun StorageInspectorCard() {
    val context = LocalContext.current
    val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
    val encryption = encryptionLabel(dpm.storageEncryptionStatus)
    val sdk = Build.VERSION.SDK_INT
    val release = Build.VERSION.RELEASE ?: "unknown"
    val manufacturer = Build.MANUFACTURER.orEmpty().ifBlank { "unknown" }
    val model = Build.MODEL.orEmpty().ifBlank { "unknown" }
    val device = Build.DEVICE.orEmpty().ifBlank { "unknown" }
    val securityPatch = if (Build.VERSION.SDK_INT >= 23) Build.VERSION.SECURITY_PATCH else "unknown"
    val storageState = Environment.getExternalStorageState()

    Card {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("UNIVERSAL DEVICE INSPECTOR", color = MaterialTheme.colorScheme.primary)
            Text("$manufacturer $model", style = MaterialTheme.typography.titleMedium)
            InspectorRow("Android", "$release (API $sdk)")
            InspectorRow("Device identifier", device)
            InspectorRow("Security patch", securityPatch)
            InspectorRow("Reported encryption", encryption)
            InspectorRow("Shared storage", storageState)
            InspectorRow("Clear", "SAF / app-accessible files")
            InspectorRow("Hardware Purge", "Not exposed by a universal Android API")
            Text(
                "Read-only inspection. Storage controller type and hardware sanitize capability are not assumed. Purge remains unavailable until a documented, device-supported interface is detected and verified.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun InspectorRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

private fun encryptionLabel(status: Int): String = when (status) {
    DevicePolicyManager.ENCRYPTION_STATUS_ACTIVE -> "Active"
    DevicePolicyManager.ENCRYPTION_STATUS_INACTIVE -> "Inactive"
    DevicePolicyManager.ENCRYPTION_STATUS_UNSUPPORTED -> "Unsupported"
    DevicePolicyManager.ENCRYPTION_STATUS_ACTIVATING -> "Activating"
    else -> "Unknown / not reported"
}
