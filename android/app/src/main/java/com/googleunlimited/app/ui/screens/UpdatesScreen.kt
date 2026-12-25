package com.googleunlimited.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.googleunlimited.app.data.MediaConstants
import com.googleunlimited.app.model.ActiveUploadInfo
import com.googleunlimited.app.model.DbStats
import com.googleunlimited.app.model.LogFilter
import com.googleunlimited.app.model.LogRecord
import com.googleunlimited.app.model.RetryRecord
import com.googleunlimited.app.model.SessionCounts
import com.googleunlimited.app.ui.components.ActiveUploadBanner
import com.googleunlimited.app.ui.components.StatCard
import com.googleunlimited.app.ui.theme.AccentAmber
import com.googleunlimited.app.ui.theme.AccentBlue
import com.googleunlimited.app.ui.theme.AccentBlueSolid
import com.googleunlimited.app.ui.theme.AccentGreen
import com.googleunlimited.app.ui.theme.AccentRed
import com.googleunlimited.app.ui.theme.BgCard
import com.googleunlimited.app.ui.theme.BgChrome
import com.googleunlimited.app.ui.theme.BgNavActive
import com.googleunlimited.app.ui.theme.BgSurface
import com.googleunlimited.app.ui.theme.BorderSubtle
import com.googleunlimited.app.ui.theme.TextMuted
import com.googleunlimited.app.ui.theme.TextNavActive
import com.googleunlimited.app.ui.theme.TextPrimary
import com.googleunlimited.app.ui.theme.TextSecondary

@Composable
fun UpdatesScreen(
    stats: DbStats,
    enabledFolderCount: Int,
    statusText: String,
    session: SessionCounts,
    activeUpload: ActiveUploadInfo?,
    retries: List<RetryRecord>,
    logs: List<LogRecord>,
    logFilter: LogFilter,
    onScanAndSync: () -> Unit,
    onForceRescan: () -> Unit,
    onRetryPending: () -> Unit,
    onClearRetries: () -> Unit,
    onRefresh: () -> Unit,
    onLogFilterChange: (LogFilter) -> Unit,
    onClearLogs: () -> Unit,
    onSkipCurrentUpload: () -> Unit = {},
    onCancelActiveUpload: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(BgSurface),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(text = "Updates", color = TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "$statusText • Session: ${session.uploaded} up, ${session.skipped} skip, ${session.failed} fail",
                        color = TextMuted,
                        fontSize = 12.sp
                    )
                }
                IconButton(onClick = onRefresh) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Refresh", tint = TextSecondary)
                }
            }
        }

        if (activeUpload != null) {
            item {
                ActiveUploadBanner(
                    info = activeUpload,
                    onSkipClick = onSkipCurrentUpload,
                    onCancelClick = onCancelActiveUpload
                )
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatCard(
                        label = "Backed up",
                        value = stats.totalUploads.toString(),
                        valueColor = AccentBlue,
                        modifier = Modifier.weight(1f)
                    )
                    StatCard(
                        label = "Total size",
                        value = MediaConstants.formatBytes(stats.totalBytes),
                        valueColor = AccentGreen,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatCard(
                        label = "Selected folders",
                        value = enabledFolderCount.toString(),
                        valueColor = TextPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    StatCard(
                        label = "Pending retries",
                        value = stats.pendingRetries.toString(),
                        valueColor = if (stats.pendingRetries > 0L) AccentRed else TextSecondary,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onScanAndSync,
                    enabled = enabledFolderCount > 0,
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlueSolid),
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Text("Scan & sync", color = Color.White, fontSize = 13.sp)
                }
                OutlinedButton(
                    onClick = onForceRescan,
                    enabled = enabledFolderCount > 0,
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Text("Force re-scan", color = AccentBlue, fontSize = 13.sp)
                }
                OutlinedButton(
                    onClick = onRetryPending,
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Text("Retry pending", color = TextPrimary, fontSize = 13.sp)
                }
                if (retries.isNotEmpty()) {
                    OutlinedButton(
                        onClick = onClearRetries,
                        shape = RoundedCornerShape(20.dp)
                    ) {
                        Text("Clear retries", color = AccentRed, fontSize = 13.sp)
                    }
                }
            }
        }

        if (retries.isNotEmpty()) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(BgCard)
                        .border(1.dp, BorderSubtle, RoundedCornerShape(14.dp))
                        .padding(14.dp)
                ) {
                    Text(
                        text = "Pending retries (${retries.size})",
                        color = AccentAmber,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(6.dp))
                    retries.take(10).forEach { r ->
                        Text(
                            text = "${MediaConstants.shortFolderName(r.path)} • attempt ${r.attempts}/3 • ${r.lastAttempt ?: "-"}",
                            color = TextSecondary,
                            fontSize = 12.sp
                        )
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
                Text(
                    text = "Activity log",
                    color = TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
                IconButton(onClick = onClearLogs) {
                    Icon(
                        imageVector = Icons.Filled.DeleteOutline,
                        contentDescription = "Clear logs",
                        tint = AccentRed,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                for (filter in LogFilter.entries) {
                    FilterChip(
                        selected = filter == logFilter,
                        onClick = { onLogFilterChange(filter) },
                        label = { Text(filter.label, fontSize = 12.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = BgNavActive,
                            selectedLabelColor = TextNavActive
                        )
                    )
                }
            }
        }

        if (logs.isEmpty()) {
            item {
                Text(
                    text = "No activity logs yet.",
                    color = TextMuted,
                    fontSize = 13.5.sp,
                    modifier = Modifier.padding(vertical = 12.dp)
                )
            }
        } else {
            items(logs, key = { it.id }) { entry ->
                val levelColor = when (entry.level) {
                    "OK" -> AccentGreen
                    "WARN" -> AccentAmber
                    "ERROR" -> AccentRed
                    else -> TextSecondary
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(BgChrome)
                        .padding(horizontal = 12.dp, vertical = 9.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "[${entry.level}]",
                            color = levelColor,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = entry.timestamp,
                            color = TextMuted,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = entry.message,
                        color = TextPrimary,
                        fontSize = 12.5.sp
                    )
                }
            }
        }
    }
}
