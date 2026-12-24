package com.googleunlimited.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.googleunlimited.app.data.MediaConstants
import com.googleunlimited.app.model.AppSettings
import com.googleunlimited.app.ui.theme.AccentGreen
import com.googleunlimited.app.ui.theme.AccentGreenBg
import com.googleunlimited.app.ui.theme.BgCard
import com.googleunlimited.app.ui.theme.BgChrome
import com.googleunlimited.app.ui.theme.BgSurface
import com.googleunlimited.app.ui.theme.BorderSubtle
import com.googleunlimited.app.ui.theme.TextMuted
import com.googleunlimited.app.ui.theme.TextPrimary
import com.googleunlimited.app.ui.theme.TextSecondary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    engineSummary: String,
    onBack: () -> Unit,
    onUpdateSettings: (AppSettings) -> Unit
) {
    var minKbText by remember(settings.minFileSizeBytes) { mutableStateOf((settings.minFileSizeBytes / 1024L).toString()) }
    var sweepMinsText by remember(settings.sweepIntervalMins) { mutableStateOf(settings.sweepIntervalMins.toString()) }
    var threadsText by remember(settings.uploadThreads) { mutableStateOf(settings.uploadThreads.toString()) }
    var defaultAlbum by remember(settings.defaultAlbum) { mutableStateOf(settings.defaultAlbum) }
    var excludePattern by remember(settings.excludePattern) { mutableStateOf(settings.excludePattern) }
    var proxyUrl by remember(settings.proxyUrl) { mutableStateOf(settings.proxyUrl) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgSurface)
    ) {
        TopAppBar(
            colors = TopAppBarDefaults.topAppBarColors(containerColor = BgChrome),
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = TextPrimary)
                }
            },
            title = { Text("Settings", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold) }
        )

        LazyColumn(
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(AccentGreenBg)
                        .padding(16.dp)
                ) {
                    Text(
                        text = "Backup quality: Original quality (locked)",
                        color = AccentGreen,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "--saver and --use-quota are permanently blocked. Photos, RAW images, and videos upload uncompressed.",
                        color = TextPrimary,
                        fontSize = 12.5.sp
                    )
                }
            }

            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(BgCard)
                        .border(1.dp, BorderSubtle, RoundedCornerShape(14.dp))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Backup behavior", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)

                    SettingsToggleRow(
                        title = "Auto-backup all photos & videos",
                        subtitle = "Automatically back up every photo & video on this device (off = selected folders only)",
                        checked = settings.backupAllMedia,
                        onCheckedChange = { onUpdateSettings(settings.copy(backupAllMedia = it)) }
                    )
                    SettingsToggleRow(
                        title = "Real-time new media detection",
                        subtitle = "Use Android MediaStore trigger to back up new photos & videos automatically",
                        checked = settings.realtimeContentTrigger,
                        onCheckedChange = { onUpdateSettings(settings.copy(realtimeContentTrigger = it)) }
                    )
                    SettingsToggleRow(
                        title = "Back up on Wi-Fi only",
                        subtitle = "Avoid using mobile data",
                        checked = settings.wifiOnly,
                        onCheckedChange = { onUpdateSettings(settings.copy(wifiOnly = it)) }
                    )
                    SettingsToggleRow(
                        title = "Back up while charging only",
                        subtitle = "Wait until device is plugged in",
                        checked = settings.chargingOnly,
                        onCheckedChange = { onUpdateSettings(settings.copy(chargingOnly = it)) }
                    )
                    SettingsToggleRow(
                        title = "Auto-start background backup",
                        subtitle = "Re-arm automatically after reboot and run periodic safety sweeps",
                        checked = settings.autoStartWatch,
                        onCheckedChange = { onUpdateSettings(settings.copy(autoStartWatch = it)) }
                    )
                    SettingsToggleRow(
                        title = "Set date from filename",
                        subtitle = "Pass --date-from-filename",
                        checked = settings.dateFromFilename,
                        onCheckedChange = { onUpdateSettings(settings.copy(dateFromFilename = it)) }
                    )
                    SettingsToggleRow(
                        title = "Pair Live Photos",
                        subtitle = "Pass --pair-live-photos",
                        checked = settings.pairLivePhotos,
                        onCheckedChange = { onUpdateSettings(settings.copy(pairLivePhotos = it)) }
                    )
                    SettingsToggleRow(
                        title = "Delete local file after verified upload",
                        subtitle = "Disabled by default for safety",
                        checked = settings.deleteAfterUpload,
                        onCheckedChange = { onUpdateSettings(settings.copy(deleteAfterUpload = it)) }
                    )
                }
            }

            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(BgCard)
                        .border(1.dp, BorderSubtle, RoundedCornerShape(14.dp))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Parameters", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)

                    OutlinedTextField(
                        value = minKbText,
                        onValueChange = { raw ->
                            minKbText = raw
                            raw.toLongOrNull()?.let { kb ->
                                onUpdateSettings(settings.copy(minFileSizeBytes = kb.coerceAtLeast(0L) * 1024L))
                            }
                        },
                        label = { Text("Minimum file size (KB)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = sweepMinsText,
                        onValueChange = { raw ->
                            sweepMinsText = raw
                            raw.toIntOrNull()?.let { mins ->
                                onUpdateSettings(settings.copy(sweepIntervalMins = mins.coerceIn(0, 240)))
                            }
                        },
                        label = { Text("Periodic sweep interval (min, min 15, 0 = off)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = threadsText,
                        onValueChange = { raw ->
                            threadsText = raw
                            raw.toIntOrNull()?.let { t ->
                                onUpdateSettings(settings.copy(uploadThreads = t.coerceIn(1, 16)))
                            }
                        },
                        label = { Text("Upload threads (1–16)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = defaultAlbum,
                        onValueChange = {
                            defaultAlbum = it
                            onUpdateSettings(settings.copy(defaultAlbum = it))
                        },
                        label = { Text("Default album (optional or AUTO)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = excludePattern,
                        onValueChange = {
                            excludePattern = it
                            onUpdateSettings(settings.copy(excludePattern = it))
                        },
                        label = { Text("Exclude directory pattern") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = proxyUrl,
                        onValueChange = {
                            proxyUrl = it
                            onUpdateSettings(settings.copy(proxyUrl = it))
                        },
                        label = { Text("Proxy URL (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(BgCard)
                        .padding(16.dp)
                ) {
                    Text(
                        text = "Upload engine • ${MediaConstants.SUPPORTED_EXTENSIONS.size} formats supported",
                        color = TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(engineSummary, color = TextSecondary, fontSize = 12.5.sp)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Database schema: gphotos.db (uploads, retry_queue, logs) — compatible with desktop GoogleUnlimited.",
                        color = TextMuted,
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = TextPrimary, fontSize = 14.sp)
            Text(subtitle, color = TextMuted, fontSize = 12.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedTrackColor = AccentGreen)
        )
    }
}
