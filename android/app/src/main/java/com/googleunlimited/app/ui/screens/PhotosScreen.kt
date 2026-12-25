package com.googleunlimited.app.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.request.videoFrameMillis
import com.googleunlimited.app.data.MediaConstants
import com.googleunlimited.app.model.ActiveUploadInfo
import com.googleunlimited.app.model.GalleryGroup
import com.googleunlimited.app.model.GalleryItem
import com.googleunlimited.app.model.MediaSortOrder
import com.googleunlimited.app.model.MediaStatusFilter
import com.googleunlimited.app.ui.components.ActiveUploadBanner
import com.googleunlimited.app.ui.components.BackupIndicatorDot
import com.googleunlimited.app.ui.theme.AccentAmber
import com.googleunlimited.app.ui.theme.AccentAmberBg
import com.googleunlimited.app.ui.theme.AccentBlue
import com.googleunlimited.app.ui.theme.AccentBlueSolid
import com.googleunlimited.app.ui.theme.AccentGreen
import com.googleunlimited.app.ui.theme.AccentGreenBg
import com.googleunlimited.app.ui.theme.BgCard
import com.googleunlimited.app.ui.theme.BgChrome
import com.googleunlimited.app.ui.theme.BgControlHover
import com.googleunlimited.app.ui.theme.BgNavActive
import com.googleunlimited.app.ui.theme.BgSurface
import com.googleunlimited.app.ui.theme.BorderSubtle
import com.googleunlimited.app.ui.theme.TextMuted
import com.googleunlimited.app.ui.theme.TextNavActive
import com.googleunlimited.app.ui.theme.TextPrimary
import com.googleunlimited.app.ui.theme.TextSecondary
import java.io.File

@Composable
fun PhotosScreen(
    title: String = "Photos",
    groups: List<GalleryGroup>,
    allItems: List<GalleryItem>,
    gridColumns: Int,
    activeUpload: ActiveUploadInfo?,
    autoBackupEnabled: Boolean,
    statusFilter: MediaStatusFilter,
    sortOrder: MediaSortOrder,
    selectedPaths: Set<String>,
    isScanning: Boolean,
    onGridColumnsChange: (Int) -> Unit,
    onStatusFilterChange: (MediaStatusFilter) -> Unit,
    onSortOrderChange: (MediaSortOrder) -> Unit,
    onToggleAutoBackup: (Boolean) -> Unit,
    onItemClick: (Int) -> Unit,
    onToggleSelectItem: (String) -> Unit,
    onToggleSelectGroup: (List<GalleryItem>) -> Unit,
    onSelectAll: (List<GalleryItem>) -> Unit,
    onSelectNotBackedUp: (List<GalleryItem>) -> Unit,
    onClearSelection: () -> Unit,
    onUploadSelected: (albumOverride: String?) -> Unit,
    onSkipSelected: () -> Unit,
    onUnskipSelected: () -> Unit,
    onPickAndUploadClick: () -> Unit,
    onSkipCurrentUpload: () -> Unit,
    onCancelActiveUpload: () -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val isSelectionMode = selectedPaths.isNotEmpty()
    val backedUpCount = remember(allItems) { allItems.count { it.uploaded } }
    val selectedItems = remember(allItems, selectedPaths) {
        allItems.filter { it.path in selectedPaths }
    }
    val selectedTotalBytes = remember(selectedItems) {
        selectedItems.fold(0L) { acc, item -> acc + item.fileSize }
    }
    val selectionHasSkipped = remember(selectedItems) {
        selectedItems.any { it.skipped }
    }
    val selectionAllSkipped = remember(selectedItems) {
        selectedItems.isNotEmpty() && selectedItems.all { it.skipped }
    }

    var showSortMenu by remember { mutableStateOf(false) }
    var showAlbumDialog by remember { mutableStateOf(false) }
    var albumDraft by remember { mutableStateOf("") }

    fun shareSelected() {
        if (selectedItems.isEmpty()) return
        runCatching {
            val uris = ArrayList<Uri>(selectedItems.size)
            for (item in selectedItems) {
                val uri = if (item.contentUri.startsWith("content://")) {
                    Uri.parse(item.contentUri)
                } else {
                    FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        File(item.path)
                    )
                }
                uris.add(uri)
            }
            val intent = if (uris.size == 1) {
                Intent(Intent.ACTION_SEND).apply {
                    type = "*/*"
                    putExtra(Intent.EXTRA_STREAM, uris[0])
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            } else {
                Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                    type = "*/*"
                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
            context.startActivity(Intent.createChooser(intent, "Share ${uris.size} item(s)"))
        }.onFailure {
            onShowMessage("Could not share selected items")
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(BgSurface)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Contextual Multi-Select Bar (replaces header while selecting)
            if (isSelectionMode) {
                Surface(
                    color = BgNavActive,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onClearSelection) {
                            Icon(Icons.Filled.Close, contentDescription = "Clear selection", tint = TextNavActive)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${selectedPaths.size} selected",
                                color = Color.White,
                                fontSize = 15.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = MediaConstants.formatBytes(selectedTotalBytes),
                                color = TextNavActive,
                                fontSize = 11.5.sp
                            )
                        }
                        TextButton(onClick = { onSelectNotBackedUp(allItems) }) {
                            Text("Unbacked", color = AccentAmber, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }
                        IconButton(onClick = { onSelectAll(allItems) }) {
                            Icon(Icons.Filled.SelectAll, contentDescription = "Select all", tint = TextNavActive)
                        }
                    }
                }
            } else {
                // Normal header + Auto-backup status pill + Pick & Upload button
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = title,
                                color = TextPrimary,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (isScanning) {
                                    "Scanning device media..."
                                } else {
                                    "${allItems.size} items • $backedUpCount backed up • Long-press to select"
                                },
                                color = TextMuted,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(18.dp))
                                .background(BgCard)
                                .border(1.dp, BorderSubtle, RoundedCornerShape(18.dp))
                                .padding(horizontal = 8.dp, vertical = 1.dp)
                        ) {
                            Text(text = "${gridColumns}×", color = TextSecondary, fontSize = 11.sp)
                            Slider(
                                value = gridColumns.toFloat(),
                                onValueChange = { onGridColumnsChange(it.toInt().coerceIn(2, 6)) },
                                valueRange = 2f..6f,
                                steps = 3,
                                modifier = Modifier.width(68.dp),
                                colors = SliderDefaults.colors(
                                    thumbColor = AccentBlue,
                                    activeTrackColor = AccentBlue,
                                    inactiveTrackColor = BgControlHover
                                )
                            )
                        }
                    }

                    Spacer(Modifier.height(8.dp))

                    // Auto-backup mode pill + Pick & Upload button
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (autoBackupEnabled) AccentGreenBg else BgCard)
                                .border(
                                    1.dp,
                                    if (autoBackupEnabled) AccentGreen.copy(alpha = 0.45f) else BorderSubtle,
                                    RoundedCornerShape(16.dp)
                                )
                                .clickable { onToggleAutoBackup(!autoBackupEnabled) }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (autoBackupEnabled) Icons.Filled.CloudDone else Icons.Filled.CloudOff,
                                contentDescription = null,
                                tint = if (autoBackupEnabled) AccentGreen else TextSecondary,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (autoBackupEnabled) "Auto-backup ON" else "Auto-backup OFF • Manual",
                                color = if (autoBackupEnabled) AccentGreen else TextSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .background(BgNavActive)
                                .clickable(onClick = onPickAndUploadClick)
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Filled.AddPhotoAlternate,
                                contentDescription = "Pick and upload",
                                tint = TextNavActive,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = "Pick & upload",
                                color = TextNavActive,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    Spacer(Modifier.height(6.dp))

                    // Status filter chips + sort button
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            for (filter in MediaStatusFilter.entries) {
                                FilterChip(
                                    selected = filter == statusFilter,
                                    onClick = { onStatusFilterChange(filter) },
                                    label = { Text(filter.label, fontSize = 11.5.sp) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = BgNavActive,
                                        selectedLabelColor = TextNavActive
                                    )
                                )
                            }
                        }
                        Box {
                            IconButton(
                                onClick = { showSortMenu = true },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Sort,
                                    contentDescription = "Sort order",
                                    tint = TextSecondary,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                            DropdownMenu(
                                expanded = showSortMenu,
                                onDismissRequest = { showSortMenu = false },
                                containerColor = BgCard
                            ) {
                                for (order in MediaSortOrder.entries) {
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = if (order == sortOrder) "✓ ${order.label}" else order.label,
                                                color = if (order == sortOrder) AccentBlue else TextPrimary,
                                                fontSize = 13.5.sp
                                            )
                                        },
                                        onClick = {
                                            onSortOrderChange(order)
                                            showSortMenu = false
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (activeUpload != null) {
                ActiveUploadBanner(
                    info = activeUpload,
                    onSkipClick = onSkipCurrentUpload,
                    onCancelClick = onCancelActiveUpload,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                )
            }

            if (allItems.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(72.dp)
                                .clip(CircleShape)
                                .background(BgNavActive)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.PhotoLibrary,
                                contentDescription = null,
                                tint = TextNavActive,
                                modifier = Modifier.size(34.dp)
                            )
                        }
                        Spacer(Modifier.height(16.dp))
                        Text(
                            text = when (statusFilter) {
                                MediaStatusFilter.NOT_BACKED_UP -> "Everything is backed up!"
                                MediaStatusFilter.SKIPPED -> "No skipped items"
                                else -> "No media found"
                            },
                            color = TextPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Tap \"Pick & upload\" to choose specific photos or videos from your device in Original Quality.",
                            color = TextSecondary,
                            fontSize = 13.5.sp,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(18.dp))
                        Button(
                            onClick = onPickAndUploadClick,
                            colors = ButtonDefaults.buttonColors(containerColor = AccentBlueSolid),
                            shape = RoundedCornerShape(22.dp)
                        ) {
                            Icon(Icons.Filled.AddPhotoAlternate, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Pick photos & videos", color = Color.White, fontWeight = FontWeight.SemiBold)
                        }
                        if (statusFilter != MediaStatusFilter.ALL) {
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = { onStatusFilterChange(MediaStatusFilter.ALL) },
                                shape = RoundedCornerShape(22.dp)
                            ) {
                                Text("Show all items", color = AccentBlue)
                            }
                        }
                    }
                }
            } else {
                val flatIndexByKey = HashMap<String, Int>(allItems.size * 2)
                allItems.forEachIndexed { idx, item -> flatIndexByKey[item.path] = idx }

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = if (isSelectionMode) 112.dp else 92.dp)
                ) {
                    for (group in groups) {
                        item(key = "hdr_${group.dateKey}") {
                            val groupAllSelected = group.items.isNotEmpty() &&
                                group.items.all { it.path in selectedPaths }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (isSelectionMode) {
                                            onToggleSelectGroup(group.items)
                                        }
                                    }
                                    .padding(start = 12.dp, end = 16.dp, top = 14.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (isSelectionMode) {
                                        Icon(
                                            imageVector = if (groupAllSelected) {
                                                Icons.Filled.CheckCircle
                                            } else {
                                                Icons.Filled.RadioButtonUnchecked
                                            },
                                            contentDescription = "Select day",
                                            tint = if (groupAllSelected) AccentBlue else TextMuted,
                                            modifier = Modifier
                                                .size(22.dp)
                                                .clickable { onToggleSelectGroup(group.items) }
                                        )
                                        Spacer(Modifier.width(8.dp))
                                    }
                                    Text(
                                        text = group.heading,
                                        color = TextPrimary,
                                        fontSize = 14.5.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                                Text(
                                    text = "${group.items.size}",
                                    color = TextMuted,
                                    fontSize = 12.sp
                                )
                            }
                        }

                        val rows = group.items.chunked(gridColumns.coerceAtLeast(1))
                        for ((rowIdx, rowItems) in rows.withIndex()) {
                            item(key = "row_${group.dateKey}_$rowIdx") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 2.dp, vertical = 1.5.dp),
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    for (item in rowItems) {
                                        val globalIdx = flatIndexByKey[item.path] ?: 0
                                        val selected = item.path in selectedPaths
                                        MediaGridTile(
                                            item = item,
                                            isSelectionMode = isSelectionMode,
                                            isSelected = selected,
                                            onClick = {
                                                if (isSelectionMode) {
                                                    onToggleSelectItem(item.path)
                                                } else {
                                                    onItemClick(globalIdx)
                                                }
                                            },
                                            onLongClick = {
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                onToggleSelectItem(item.path)
                                            },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    repeat((gridColumns - rowItems.size).coerceAtLeast(0)) {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Floating Bottom Selection Action Bar (Upload | To album | Share)
        AnimatedVisibility(
            visible = isSelectionMode,
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Surface(
                color = BgChrome,
                shape = RoundedCornerShape(28.dp),
                shadowElevation = 8.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, BorderSubtle, RoundedCornerShape(28.dp))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SelectionActionItem(
                        icon = Icons.Filled.CloudUpload,
                        label = "Upload (${selectedPaths.size})",
                        tint = AccentBlue,
                        highlight = true,
                        onClick = { onUploadSelected(null) }
                    )
                    SelectionActionItem(
                        icon = Icons.Filled.CreateNewFolder,
                        label = "Album",
                        tint = TextPrimary,
                        highlight = false,
                        onClick = {
                            albumDraft = ""
                            showAlbumDialog = true
                        }
                    )
                    if (!selectionAllSkipped) {
                        SelectionActionItem(
                            icon = Icons.Filled.Block,
                            label = "Skip",
                            tint = AccentAmber,
                            highlight = false,
                            onClick = onSkipSelected
                        )
                    }
                    if (selectionHasSkipped) {
                        SelectionActionItem(
                            icon = Icons.Filled.Restore,
                            label = "Unskip",
                            tint = AccentGreen,
                            highlight = false,
                            onClick = onUnskipSelected
                        )
                    }
                    SelectionActionItem(
                        icon = Icons.Filled.Share,
                        label = "Share",
                        tint = TextPrimary,
                        highlight = false,
                        onClick = { shareSelected() }
                    )
                }
            }
        }
    }

    if (showAlbumDialog) {
        AlertDialog(
            onDismissRequest = { showAlbumDialog = false },
            containerColor = BgCard,
            titleContentColor = TextPrimary,
            textContentColor = TextSecondary,
            title = { Text("Upload ${selectedPaths.size} item(s) to album") },
            text = {
                Column {
                    Text(
                        text = "Enter an album name (leave empty to upload without an album).",
                        fontSize = 13.sp,
                        color = TextSecondary
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = albumDraft,
                        onValueChange = { albumDraft = it },
                        label = { Text("Album name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showAlbumDialog = false
                        onUploadSelected(albumDraft.trim().ifBlank { null })
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlueSolid)
                ) {
                    Text("Upload", color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { showAlbumDialog = false }) {
                    Text("Cancel", color = TextSecondary)
                }
            }
        )
    }
}

@Composable
private fun SelectionActionItem(
    icon: ImageVector,
    label: String,
    tint: Color,
    highlight: Boolean,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(22.dp))
            .background(if (highlight) AccentBlueSolid else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = if (highlight) 16.dp else 12.dp, vertical = 9.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (highlight) Color.White else tint,
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            color = if (highlight) Color.White else tint,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MediaGridTile(
    item: GalleryItem,
    isSelectionMode: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val isVideo = MediaConstants.isVideo(item.fileName) || item.mimeType.startsWith("video/")
    val isRaw = MediaConstants.isRaw(item.fileName)
    val isGif = MediaConstants.isGif(item.fileName)
    val model: Any = if (item.contentUri.startsWith("content://")) {
        item.contentUri
    } else {
        File(item.path)
    }

    Box(
        modifier = modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(if (isSelected) 12.dp else 4.dp))
            .background(if (isSelected) BgNavActive else BgCard)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .scale(if (isSelected) 0.86f else 1f)
                .clip(RoundedCornerShape(if (isSelected) 10.dp else 4.dp))
                .then(
                    if (isSelected) Modifier.border(2.dp, AccentBlue, RoundedCornerShape(10.dp))
                    else Modifier
                )
        ) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(model)
                    .crossfade(120)
                    .apply {
                        if (isVideo) videoFrameMillis(1000L)
                    }
                    .build(),
                contentDescription = item.fileName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }

        if (isSelectionMode) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(5.dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(if (isSelected) AccentBlue else Color(0x99131314))
            ) {
                Icon(
                    imageVector = if (isSelected) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                    contentDescription = if (isSelected) "Selected" else "Not selected",
                    tint = if (isSelected) BgChrome else Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }
        } else if (isRaw) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(5.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0xC0131314))
                    .padding(horizontal = 5.dp, vertical = 2.dp)
            ) {
                Text(
                    text = MediaConstants.extensionOf(item.fileName).uppercase(),
                    color = TextPrimary,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        } else if (isGif) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(5.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0xC0131314))
                    .padding(horizontal = 5.dp, vertical = 2.dp)
            ) {
                Text(text = "GIF", color = TextPrimary, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        if (isVideo) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(5.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xC0131314))
                    .padding(horizontal = 5.dp, vertical = 2.dp)
            ) {
                val dur = MediaConstants.formatDuration(item.durationMs)
                if (dur.isNotEmpty()) {
                    Text(text = dur, color = Color.White, fontSize = 9.5.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.width(2.dp))
                }
                Icon(
                    imageVector = Icons.Filled.PlayArrow,
                    contentDescription = "Video",
                    tint = Color.White,
                    modifier = Modifier.size(12.dp)
                )
            }
        }

        if (item.skipped) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(5.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(AccentAmberBg)
                    .padding(horizontal = 5.dp, vertical = 2.dp)
            ) {
                Text(
                    text = "SKIPPED",
                    color = AccentAmber,
                    fontSize = 8.5.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        BackupIndicatorDot(
            uploaded = item.uploaded,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(5.dp)
        )
    }
}
