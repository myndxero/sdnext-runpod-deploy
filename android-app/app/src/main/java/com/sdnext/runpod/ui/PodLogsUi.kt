package com.sdnext.runpod.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.VerticalAlignBottom
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.sdnext.runpod.data.PodLogFilter
import com.sdnext.runpod.data.PodLogLine

private val TerminalBg = Color(0xFF060A12)
private val TerminalHeaderBg = Color(0xFF0F172A)
private val WarnAmber = Color(0xFFFBBF24)
private val SysCyan = Color(0xFF38BDF8)

@Composable
fun MiniBootLogBox(
    lines: List<PodLogLine>,
    isStreaming: Boolean,
    logStatus: String?,
    logError: String?,
    onExpandFullLogs: () -> Unit,
    onReconnect: () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 170.dp
) {
    val tailLines = remember(lines) { lines.takeLast(80) }
    val listState = rememberLazyListState()

    LaunchedEffect(tailLines.size) {
        if (tailLines.isNotEmpty()) {
            listState.scrollToItem(tailLines.lastIndex)
        }
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = TerminalBg,
        tonalElevation = 2.dp
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(TerminalHeaderBg)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    logError != null -> MaterialTheme.colorScheme.error
                                    isStreaming -> MaterialTheme.colorScheme.tertiary
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                    )
                    Text(
                        text = logError ?: (logStatus ?: "Live Pod Logs"),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (logError != null) MaterialTheme.colorScheme.error else Color(0xFFCBD5E1),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onReconnect, modifier = Modifier.size(28.dp)) {
                        Icon(
                            Icons.Default.Refresh,
                            contentDescription = "Reconnect Logs",
                            tint = Color(0xFF94A3B8),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    TextButton(
                        onClick = onExpandFullLogs,
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Icon(Icons.Default.OpenInFull, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Full Logs", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(height)
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            ) {
                if (tailLines.isEmpty()) {
                    Text(
                        text = logError
                            ?: "Waiting for container/system log lines...\n(Tap 'Full Logs' to inspect sdnext.log via WebDAV if needed.)",
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp
                        ),
                        color = Color(0xFF64748B)
                    )
                } else {
                    SelectionContainer {
                        LazyColumn(
                            state = listState,
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            items(tailLines, key = { it.id }) { entry ->
                                LogLineRow(entry)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PodLogDialog(
    state: MainUiState,
    viewModel: MainViewModel
) {
    val clipboard = LocalClipboardManager.current
    var autoScroll by remember { mutableStateOf(true) }
    val listState = rememberLazyListState()
    val targetPod = state.pods.firstOrNull { it.id == state.logPodId } ?: state.activePod

    val visibleLines = remember(state.logLines, state.logFilter) {
        when (state.logFilter) {
            PodLogFilter.ALL -> state.logLines
            PodLogFilter.CONTAINER -> state.logLines.filter { it.source != "system" }
            PodLogFilter.SYSTEM -> state.logLines.filter { it.source == "system" }
            PodLogFilter.SDNEXT_FILE -> emptyList()
        }
    }

    LaunchedEffect(visibleLines.size, autoScroll, state.logFilter) {
        if (autoScroll && visibleLines.isNotEmpty() && state.logFilter != PodLogFilter.SDNEXT_FILE) {
            listState.scrollToItem(visibleLines.lastIndex)
        }
    }

    Dialog(
        onDismissRequest = { viewModel.closePodLogs() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .fillMaxHeight(0.88f),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            Icons.Default.Terminal,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Column {
                            Text(
                                text = targetPod?.let { "Pod Logs • ${it.name.ifBlank { it.id }}" } ?: "Pod Logs",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val sub = buildString {
                                if (state.logPodId.isNotBlank()) append("ID: ${state.logPodId} • ")
                                append(if (state.isLogStreaming) "LIVE" else "Paused")
                                if (targetPod != null) append(" • ${targetPod.desiredStatus}")
                            }
                            Text(
                                text = sub,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (state.isLogStreaming) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = {
                            val textToCopy = if (state.logFilter == PodLogFilter.SDNEXT_FILE) {
                                state.sdnextFileLog
                            } else {
                                visibleLines.joinToString("\n") { entry ->
                                    listOfNotNull(
                                        entry.timestamp.takeIf { it.isNotBlank() },
                                        "[${entry.source}]",
                                        entry.message
                                    ).joinToString(" ")
                                }
                            }
                            if (textToCopy.isNotBlank()) {
                                clipboard.setText(AnnotatedString(textToCopy))
                                viewModel.emitToast("Copied logs to clipboard")
                            }
                        }) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "Copy Logs")
                        }
                        IconButton(onClick = { viewModel.reconnectLogs() }) {
                            Icon(Icons.Default.Refresh, contentDescription = "Refresh / Reconnect")
                        }
                        IconButton(onClick = { viewModel.closePodLogs() }) {
                            Icon(Icons.Default.Close, contentDescription = "Close")
                        }
                    }
                }

                // Filter chips + Auto-scroll
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PodLogFilter.entries.forEach { f ->
                        FilterChip(
                            selected = state.logFilter == f,
                            onClick = { viewModel.setLogFilter(f) },
                            label = { Text(f.label) }
                        )
                    }
                    FilterChip(
                        selected = autoScroll,
                        onClick = { autoScroll = !autoScroll },
                        leadingIcon = {
                            Icon(Icons.Default.VerticalAlignBottom, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = { Text("Auto-scroll") }
                    )
                }

                if (state.logError != null && state.logFilter != PodLogFilter.SDNEXT_FILE) {
                    Surface(
                        color = MaterialTheme.colorScheme.error.copy(alpha = 0.16f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = state.logError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                // Log body
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(TerminalBg)
                        .padding(10.dp)
                ) {
                    if (state.logFilter == PodLogFilter.SDNEXT_FILE) {
                        if (state.isLoadingSdnextFileLog) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator()
                            }
                        } else {
                            SelectionContainer {
                                Text(
                                    text = state.sdnextFileLog.ifBlank { "Tap Refresh to load /workspace/sdnext/sdnext.log over WebDAV (port 7861)." },
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        lineHeight = 16.sp
                                    ),
                                    color = Color(0xFFE2E8F0),
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .verticalScroll(rememberScrollState())
                                )
                            }
                        }
                    } else if (visibleLines.isEmpty()) {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = state.logStatus ?: "Waiting for RunPod log lines...",
                                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                                color = Color(0xFF94A3B8)
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "RunPod holds SSE headers until the pod emits its first line. For sdnext.log directly, switch to the sdnext.log tab.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF64748B)
                            )
                        }
                    } else {
                        SelectionContainer {
                            LazyColumn(
                                state = listState,
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                                modifier = Modifier.fillMaxSize()
                            ) {
                                items(visibleLines, key = { it.id }) { entry ->
                                    LogLineRow(entry)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LogLineRow(entry: PodLogLine) {
    val msg = entry.message
    val lower = msg.lowercase()
    val lineColor = when {
        lower.contains("exited with code") ||
            lower.contains("[error") ||
            lower.contains("error:") ||
            lower.contains("traceback") ||
            lower.contains("fatal") ||
            lower.contains("failed") -> MaterialTheme.colorScheme.error
        lower.contains("[warn") || lower.contains("warning") -> WarnAmber
        entry.source == "system" -> SysCyan
        else -> Color(0xFFE2E8F0)
    }
    val prefix = buildString {
        if (entry.timestamp.isNotBlank()) {
            append(entry.timestamp)
            append(' ')
        }
        if (entry.source == "system") {
            append("[SYS] ")
        }
    }
    Text(
        text = "$prefix$msg",
        style = MaterialTheme.typography.bodySmall.copy(
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            lineHeight = 15.sp
        ),
        color = lineColor
    )
}
