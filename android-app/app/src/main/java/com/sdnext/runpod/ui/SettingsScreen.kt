package com.sdnext.runpod.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.sdnext.runpod.data.CloudType
import com.sdnext.runpod.data.GpuTier
import com.sdnext.runpod.data.ModelProfile

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    state: MainUiState,
    viewModel: MainViewModel
) {
    var draft by remember(state.config) { mutableStateOf(state.config) }
    var maxPriceText by remember(state.config) { mutableStateOf(state.config.maxUsdPerHr.toString()) }
    var idleMinText by remember(state.config) { mutableStateOf(state.config.idleShutdownMinutes.toString()) }
    var volGbText by remember(state.config) { mutableStateOf(state.config.podVolumeGb.toString()) }
    var showRunpodKey by remember { mutableStateOf(false) }
    var showHfToken by remember { mutableStateOf(false) }
    var showCivitaiToken by remember { mutableStateOf(false) }

    val saveAction = {
        val finalConfig = draft.copy(
            maxUsdPerHr = maxPriceText.toDoubleOrNull() ?: draft.maxUsdPerHr,
            idleShutdownMinutes = idleMinText.toIntOrNull() ?: draft.idleShutdownMinutes,
            podVolumeGb = volGbText.toIntOrNull() ?: draft.podVolumeGb
        )
        viewModel.saveSettings(finalConfig)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Encrypted Vault & Preferences", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(
                        "Stored locally with Android Keystore AES-256",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Button(onClick = saveAction) {
                    Icon(Icons.Default.Save, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Save")
                }
            }
        }

        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("API Keys & Auth", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(
                        value = draft.runpodApiKey,
                        onValueChange = { draft = draft.copy(runpodApiKey = it) },
                        label = { Text("RUNPOD_API_KEY (rpa_... or rp_...)") },
                        visualTransformation = if (showRunpodKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showRunpodKey = !showRunpodKey }) {
                                Icon(
                                    imageVector = if (showRunpodKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (showRunpodKey) "Hide key" else "Show key"
                                )
                            }
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "Create in RunPod Settings -> API Keys with Read+Write or All permissions.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = { viewModel.testRunPodKey(draft.runpodApiKey) },
                            enabled = !state.isTestingApiKey
                        ) {
                            if (state.isTestingApiKey) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                                Text("Testing...")
                            } else {
                                Text("Test Key")
                            }
                        }
                        state.apiKeyTestStatus?.let { status ->
                            val isOk = status.startsWith("Connected", ignoreCase = true)
                            Text(
                                text = status,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isOk) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    OutlinedTextField(
                        value = draft.hfToken,
                        onValueChange = { draft = draft.copy(hfToken = it) },
                        label = { Text("HF_TOKEN (for gated FLUX.1 / FLUX.3)") },
                        visualTransformation = if (showHfToken) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showHfToken = !showHfToken }) {
                                Icon(
                                    imageVector = if (showHfToken) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (showHfToken) "Hide token" else "Show token"
                                )
                            }
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = draft.civitaiToken,
                        onValueChange = { draft = draft.copy(civitaiToken = it) },
                        label = { Text("CIVITAI_TOKEN (optional)") },
                        visualTransformation = if (showCivitaiToken) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showCivitaiToken = !showCivitaiToken }) {
                                Icon(
                                    imageVector = if (showCivitaiToken) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (showCivitaiToken) "Hide token" else "Show token"
                                )
                            }
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = draft.gradioAuth,
                        onValueChange = { draft = draft.copy(gradioAuth = it) },
                        label = { Text("WebUI Login (user:pass -> GRADIO_AUTH)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Pod Provisioning Defaults", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

                    Text("Cloud Type", style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        CloudType.entries.forEach { ct ->
                            FilterChip(
                                selected = draft.cloudType == ct.id,
                                onClick = { draft = draft.copy(cloudType = ct.id) },
                                label = { Text(ct.label) }
                            )
                        }
                    }

                    Text("Model Profile (auto-sets Volume GB)", style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ModelProfile.entries.forEach { prof ->
                            FilterChip(
                                selected = draft.modelProfile == prof.id,
                                onClick = {
                                    draft = draft.copy(
                                        modelProfile = prof.id,
                                        podVolumeGb = prof.recommendedVolumeGb
                                    )
                                    volGbText = prof.recommendedVolumeGb.toString()
                                },
                                label = { Text("${prof.id.uppercase()} (${prof.recommendedVolumeGb}GB)") }
                            )
                        }
                    }

                    Text("GPU VRAM Tier", style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        GpuTier.entries.forEach { tier ->
                            FilterChip(
                                selected = draft.defaultGpuTier == tier.id,
                                onClick = { draft = draft.copy(defaultGpuTier = tier.id) },
                                label = { Text(tier.label) }
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = maxPriceText,
                            onValueChange = { maxPriceText = it },
                            label = { Text("Max $/hr") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = idleMinText,
                            onValueChange = { idleMinText = it },
                            label = { Text("Idle Stop (min)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = volGbText,
                            onValueChange = { volGbText = it },
                            label = { Text("Volume GB") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    OutlinedTextField(
                        value = draft.networkVolumeId,
                        onValueChange = { draft = draft.copy(networkVolumeId = it) },
                        label = { Text("RunPod Network Volume ID (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("WebUI & Landscape Display", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    SettingSwitchRow(
                        title = "Auto-Fullscreen in Landscape",
                        subtitle = "Hide nav & system bars when rotating sideways for maximum SD.Next canvas space",
                        checked = draft.autoHideBarInLandscape,
                        onCheckedChange = { draft = draft.copy(autoHideBarInLandscape = it) }
                    )
                    SettingSwitchRow(
                        title = "Desktop WebUI Layout",
                        subtitle = "Use desktop Chromium User-Agent & multi-column viewport scaling",
                        checked = draft.desktopWebUiMode,
                        onCheckedChange = { draft = draft.copy(desktopWebUiMode = it) }
                    )
                    SettingSwitchRow(
                        title = "Keep Screen On in WebUI",
                        subtitle = "Prevent sleep while monitoring live previews",
                        checked = draft.keepScreenOn,
                        onCheckedChange = { draft = draft.copy(keepScreenOn = it) }
                    )
                }
            }
        }

        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Storage & Google Drive", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    SettingSwitchRow(
                        title = "Enable In-Pod WebDAV (port 7861)",
                        subtitle = "Powers the in-app Gallery & LoRA/input uploads without Termux",
                        checked = draft.webdavEnabled,
                        onCheckedChange = { draft = draft.copy(webdavEnabled = it) }
                    )
                    OutlinedTextField(
                        value = draft.webdavPass,
                        onValueChange = { draft = draft.copy(webdavPass = it) },
                        label = { Text("WebDAV Password (user: ${draft.webdavUser})") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    SettingSwitchRow(
                        title = "Enable Google Drive Sync (rclone)",
                        subtitle = "Restores models/configs on boot & backs up outputs to Drive (pod disk still caches active models)",
                        checked = draft.driveEnabled,
                        onCheckedChange = { draft = draft.copy(driveEnabled = it) }
                    )
                    OutlinedTextField(
                        value = draft.driveRoot,
                        onValueChange = { draft = draft.copy(driveRoot = it) },
                        label = { Text("Google Drive Root Folder (DRIVE_ROOT)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = draft.rcloneConfigB64,
                        onValueChange = { draft = draft.copy(rcloneConfigB64 = it) },
                        label = { Text("RCLONE_CONFIG_B64 or raw rclone.conf") },
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = draft.deployScriptUrl,
                        onValueChange = { draft = draft.copy(deployScriptUrl = it) },
                        label = { Text("Pod Bootstrap Script URL (deploy-sdnext.sh)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        item {
            Button(
                onClick = saveAction,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Save, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Save Settings")
            }
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
