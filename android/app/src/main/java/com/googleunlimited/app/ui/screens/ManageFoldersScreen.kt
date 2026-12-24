package com.googleunlimited.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.googleunlimited.app.data.DeviceBucket
import com.googleunlimited.app.data.MediaConstants
import com.googleunlimited.app.model.FolderStats
import com.googleunlimited.app.model.SelectedFolder
import com.googleunlimited.app.ui.theme.AccentBlue
import com.googleunlimited.app.ui.theme.AccentBlueSolid
import com.googleunlimited.app.ui.theme.AccentGreen
import com.googleunlimited.app.ui.theme.AccentRed
import com.googleunlimited.app.ui.theme.BgCard
import com.googleunlimited.app.ui.theme.BgChrome
import com.googleunlimited.app.ui.theme.BgSurface
import com.googleunlimited.app.ui.theme.BorderSubtle
import com.googleunlimited.app.ui.theme.TextMuted
import com.googleunlimited.app.ui.theme.TextPrimary
import com.googleunlimited.app.ui.theme.TextSecondary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManageFoldersScreen(
    selectedFolders: List<SelectedFolder>,
    folderStats: Map<String, FolderStats>,
    deviceBuckets: List<DeviceBucket>,
    hasMediaPermission: Boolean,
    onBack: () -> Unit,
    onRequestPermission: () -> Unit,
    onPickSafFolder: () -> Unit,
    onAddBucket: (DeviceBucket) -> Unit,
    onToggleEnabled: (String) -> Unit,
    onUpdateAlbum: (String, String) -> Unit,
    onRemoveFolder: (String) -> Unit
) {
    var showBucketPicker by remember { mutableStateOf(false) }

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
            title = { Text("Selected folders", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold) },
            actions = {
                IconButton(onClick = {
                    if (!hasMediaPermission) onRequestPermission()
                    showBucketPicker = true
                }) {
                    Icon(Icons.Filled.Add, contentDescription = "Add folder", tint = AccentBlue)
                }
            }
        )

        LazyColumn(
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Text(
                    text = "Only checked folders below are watched and backed up in Original Quality.",
                    color = TextSecondary,
                    fontSize = 13.sp
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            if (!hasMediaPermission) onRequestPermission()
                            showBucketPicker = true
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = AccentBlueSolid),
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Pick device folder", color = Color.White, fontSize = 13.sp)
                    }
                    OutlinedButton(
                        onClick = onPickSafFolder,
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Custom folder", color = AccentBlue, fontSize = 13.sp)
                    }
                }
            }

            if (selectedFolders.isEmpty()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(BgCard)
                            .padding(20.dp)
                    ) {
                        Text(
                            text = "No folders selected yet.",
                            color = TextPrimary,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Tap \"Pick device folder\" or \"Custom folder\" above to begin.",
                            color = TextMuted,
                            fontSize = 13.sp
                        )
                    }
                }
            } else {
                items(selectedFolders, key = { it.path }) { folder ->
                    val stats = folderStats[folder.path]
                    var albumDraft by remember(folder.path, folder.album) { mutableStateOf(folder.album) }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(BgCard)
                            .border(1.dp, BorderSubtle, RoundedCornerShape(14.dp))
                            .padding(14.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Filled.Folder,
                                contentDescription = null,
                                tint = if (folder.enabled) AccentBlue else TextMuted,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = folder.displayName,
                                    color = TextPrimary,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (stats != null) {
                                        "${stats.count} items • ${MediaConstants.formatBytes(stats.totalBytes)}"
                                    } else {
                                        folder.path
                                    },
                                    color = TextSecondary,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Switch(
                                checked = folder.enabled,
                                onCheckedChange = { onToggleEnabled(folder.path) },
                                colors = SwitchDefaults.colors(checkedTrackColor = AccentGreen)
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = albumDraft,
                                onValueChange = {
                                    albumDraft = it
                                    onUpdateAlbum(folder.path, it)
                                },
                                label = { Text("Album (optional or AUTO)", fontSize = 11.sp) },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(8.dp))
                            IconButton(onClick = { onRemoveFolder(folder.path) }) {
                                Icon(Icons.Filled.DeleteOutline, contentDescription = "Remove folder", tint = AccentRed)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showBucketPicker) {
        val existing = selectedFolders.map { it.path }.toSet()
        ModalBottomSheet(
            onDismissRequest = { showBucketPicker = false },
            containerColor = BgSurface,
            contentColor = TextPrimary
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp)
            ) {
                Text("Select device folders", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                if (deviceBuckets.isEmpty()) {
                    Text(
                        text = if (hasMediaPermission) "No media folders found." else "Grant media access permission to list folders.",
                        color = TextMuted,
                        fontSize = 13.5.sp,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(deviceBuckets, key = { it.path }) { bucket ->
                            val alreadyAdded = bucket.path in existing
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(BgCard)
                                    .clickable(enabled = !alreadyAdded) {
                                        onAddBucket(bucket)
                                        showBucketPicker = false
                                    }
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Filled.Folder, contentDescription = null, tint = AccentBlue)
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(bucket.displayName, color = TextPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                                    Text(
                                        "${bucket.count} items • ${MediaConstants.formatBytes(bucket.totalBytes)}",
                                        color = TextSecondary,
                                        fontSize = 12.sp
                                    )
                                }
                                if (alreadyAdded) {
                                    Text("Added", color = AccentGreen, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
