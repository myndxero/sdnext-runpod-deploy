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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sdnext.runpod.data.GpuTier
import com.sdnext.runpod.data.MainTab
import com.sdnext.runpod.data.ModelProfile
import com.sdnext.runpod.data.RunPodPod

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PodsScreen(
    state: MainUiState,
    viewModel: MainViewModel
) {
    var confirmTerminatePod by remember { mutableStateOf<RunPodPod?>(null) }
    var quickUrl by remember(state.config.manualWebUiUrl) { mutableStateOf(state.config.manualWebUiUrl) }

    confirmTerminatePod?.let { pod ->
        AlertDialog(
            onDismissRequest = { confirmTerminatePod = null },
            title = { Text("Terminate Pod?") },
            text = { Text("This permanently deletes pod ${pod.name} (${pod.id}) and its container disk.") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.terminatePod(pod.id)
                    confirmTerminatePod = null
                }) {
                    Text("Terminate", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmTerminatePod = null }) { Text("Cancel") }
            }
        )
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
                    Text(
                        "SD.Next RunPod Studio",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "Provision GPU pods & launch embedded WebUI",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = { viewModel.refreshPods(false) }) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh Pods")
                }
            }
        }

        if (state.statusBanner != null) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                state.statusBanner,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f)
                            )
                            if (state.isProvisioning) {
                                TextButton(onClick = { viewModel.cancelProvisioning() }) {
                                    Text("Cancel")
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }

        if (state.config.runpodApiKey.isBlank()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Connect RunPod Account", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Add your RunPod API Key in Settings to browse live GPUs and launch pods in one tap, or paste an existing pod WebUI URL below.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { viewModel.selectTab(MainTab.SETTINGS) }) {
                                Text("Open Settings")
                            }
                        }
                        OutlinedTextField(
                            value = quickUrl,
                            onValueChange = { quickUrl = it },
                            label = { Text("Direct Pod WebUI URL (optional)") },
                            placeholder = { Text("https://<pod-id>-7860.proxy.runpod.net") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (quickUrl.isNotBlank()) {
                            OutlinedButton(onClick = {
                                viewModel.updateConfig({ it.copy(manualWebUiUrl = quickUrl.trim()) })
                                viewModel.selectTab(MainTab.WEBUI)
                            }) {
                                Icon(Icons.Default.OpenInBrowser, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Connect to URL")
                            }
                        }
                    }
                }
            }
        } else {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("One-Tap GPU Provisioner", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

                        val selectedProfile = ModelProfile.fromId(state.config.modelProfile)
                        Text(
                            "Model Profile • ~${selectedProfile.approxDiskGb} GB models • ${state.config.podVolumeGb} GB Pod Disk",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (state.config.podVolumeGb < selectedProfile.approxDiskGb + 20) {
                            Text(
                                "Warning: ${state.config.podVolumeGb} GB may be tight for ${selectedProfile.id.uppercase()} (recommended >= ${selectedProfile.recommendedVolumeGb} GB in Settings).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            ModelProfile.entries.forEach { prof ->
                                FilterChip(
                                    selected = state.config.modelProfile == prof.id,
                                    onClick = {
                                        viewModel.updateConfig({
                                            it.copy(
                                                modelProfile = prof.id,
                                                podVolumeGb = prof.recommendedVolumeGb
                                            )
                                        })
                                    },
                                    label = { Text("${prof.id.uppercase()} (${prof.recommendedVolumeGb}GB)") }
                                )
                            }
                        }

                        Text("GPU VRAM Tier", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            GpuTier.entries.forEach { tier ->
                                FilterChip(
                                    selected = state.config.defaultGpuTier == tier.id,
                                    onClick = { viewModel.updateConfig({ it.copy(defaultGpuTier = tier.id) }) },
                                    label = { Text(tier.label) }
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { viewModel.provisionBestOrSelectedGpu(null) },
                                enabled = !state.isProvisioning,
                                modifier = Modifier.weight(1f)
                            ) {
                                if (state.isProvisioning) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                } else {
                                    Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                                }
                                Spacer(Modifier.width(6.dp))
                                Text(if (state.isProvisioning) "Deploying..." else "Auto-Launch Best GPU")
                            }
                            OutlinedButton(
                                onClick = { viewModel.refreshAvailableGpus() },
                                enabled = !state.isLoadingGpus
                            ) {
                                Icon(Icons.Default.Memory, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (state.isLoadingGpus) "Checking..." else "Browse GPUs")
                            }
                        }
                    }
                }
            }
        }

        if (state.gpus.isNotEmpty()) {
            item {
                Text(
                    "Available GPUs (<= $${String.format("%.2f", state.config.maxUsdPerHr)}/hr)",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            items(state.gpus.take(10), key = { "${it.id}-${it.cloudType}" }) { gpu ->
                Card {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(gpu.displayName, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            Text(
                                "${gpu.memoryInGb} GB VRAM • $${String.format("%.2f", gpu.pricePerHr)}/hr • ${gpu.cloudType} • ${gpu.stockStatus}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Button(
                            onClick = { viewModel.provisionBestOrSelectedGpu(gpu) },
                            enabled = !state.isProvisioning
                        ) {
                            Text("Deploy")
                        }
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Your RunPod Pods", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (state.isLoadingPods) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                }
            }
        }

        if (state.pods.isEmpty() && state.config.runpodApiKey.isNotBlank() && !state.isLoadingPods) {
            item {
                Text(
                    "No pods found. Tap 'Auto-Launch Best GPU' above to spin up SD.Next.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        items(state.pods, key = { it.id }) { pod ->
            val busy = state.podActionInFlightId == pod.id
            val isActive = state.activePod?.id == pod.id
            Card {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(pod.name.ifBlank { pod.id }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(
                                "${pod.gpuDisplayName} • $${String.format("%.2f", pod.costPerHr)}/hr • ID: ${pod.id}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Surface(
                            color = if (pod.isRunning) MaterialTheme.colorScheme.tertiary.copy(alpha = 0.2f)
                            else MaterialTheme.colorScheme.surfaceVariant,
                            shape = MaterialTheme.shapes.small
                        ) {
                            Text(
                                pod.desiredStatus,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (pod.isRunning) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    if (pod.isRunning) {
                        val utilText = pod.gpuUtilPercent?.let { "GPU ${it}%" } ?: "GPU active"
                        val memText = pod.memoryUtilPercent?.let { " • VRAM ${it}%" } ?: ""
                        val mins = pod.uptimeSeconds / 60
                        val secs = pod.uptimeSeconds % 60
                        val uptimeStr = if (mins > 0) "${mins}m ${secs}s" else "${secs}s"
                        val webUiBadge = if (isActive) {
                            when (state.webUiProbe) {
                                com.sdnext.runpod.data.WebUiProbeState.READY,
                                com.sdnext.runpod.data.WebUiProbeState.AUTH_REQUIRED -> " • WebUI READY"
                                com.sdnext.runpod.data.WebUiProbeState.BOOTING -> " • WebUI Booting..."
                                com.sdnext.runpod.data.WebUiProbeState.UNREACHABLE -> " • Proxy connecting..."
                                com.sdnext.runpod.data.WebUiProbeState.IDLE -> ""
                            }
                        } else ""
                        Text(
                            "Uptime: $uptimeStr • $utilText$memText$webUiBadge",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (webUiBadge.contains("READY")) MaterialTheme.colorScheme.tertiary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (isActive && state.bootWarning != null) {
                        Surface(
                            color = MaterialTheme.colorScheme.error.copy(alpha = 0.16f),
                            shape = MaterialTheme.shapes.small
                        ) {
                            Text(
                                state.bootWarning,
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(8.dp)
                            )
                        }
                    } else if (isActive && state.currentPhaseSummary != null) {
                        Text(
                            "Activity: ${state.currentPhaseSummary}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    if (isActive && (pod.isRunning || state.logPodId == pod.id)) {
                        MiniBootLogBox(
                            lines = state.logLines,
                            isStreaming = state.isLogStreaming,
                            logStatus = state.logStatus,
                            logError = state.logError,
                            onExpandFullLogs = { viewModel.openPodLogs(pod.id) },
                            onReconnect = { viewModel.reconnectLogs() },
                            height = 135.dp
                        )
                    }

                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (pod.isRunning) {
                            Button(onClick = { viewModel.openPodInWebUi(pod.id) }) {
                                Icon(Icons.Default.OpenInBrowser, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Open SD.Next UI")
                            }
                            OutlinedButton(
                                onClick = { viewModel.openPodLogs(pod.id) }
                            ) {
                                Icon(Icons.Default.Terminal, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Logs")
                            }
                            OutlinedButton(
                                onClick = { viewModel.stopPod(pod.id) },
                                enabled = !busy
                            ) {
                                Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Stop")
                            }
                        } else {
                            Button(
                                onClick = { viewModel.resumePod(pod.id) },
                                enabled = !busy
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Start")
                            }
                            OutlinedButton(
                                onClick = { viewModel.openPodLogs(pod.id) }
                            ) {
                                Icon(Icons.Default.Terminal, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Logs")
                            }
                        }
                        AssistChip(
                            onClick = { confirmTerminatePod = pod },
                            enabled = !busy,
                            label = { Text("Terminate", color = MaterialTheme.colorScheme.error) },
                            leadingIcon = {
                                Icon(
                                    Icons.Default.DeleteForever,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        )
                    }
                }
            }
        }
    }
}
