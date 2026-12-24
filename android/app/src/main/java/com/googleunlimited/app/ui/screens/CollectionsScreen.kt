package com.googleunlimited.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.ManageAccounts
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Screenshot
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.googleunlimited.app.data.CollectionFilter
import com.googleunlimited.app.data.MediaConstants
import com.googleunlimited.app.model.FolderStats
import com.googleunlimited.app.model.SelectedFolder
import com.googleunlimited.app.ui.theme.AccentBlue
import com.googleunlimited.app.ui.theme.AccentGreen
import com.googleunlimited.app.ui.theme.BgCard
import com.googleunlimited.app.ui.theme.BgNavActive
import com.googleunlimited.app.ui.theme.BgSurface
import com.googleunlimited.app.ui.theme.BorderSubtle
import com.googleunlimited.app.ui.theme.TextMuted
import com.googleunlimited.app.ui.theme.TextNavActive
import com.googleunlimited.app.ui.theme.TextPrimary
import com.googleunlimited.app.ui.theme.TextSecondary

/**
 * Mirrors the Google Photos Android "Collections" tab:
 *   - 2-column quick collections (Folders, Screenshots, Videos, RAW & GIFs, Recently added)
 *   - "On this device" horizontal folder cards (ONLY user-selected folders + "+ Add folder")
 *   - Quick shortcuts for Accounts & Settings
 */
@Composable
fun CollectionsScreen(
    selectedFolders: List<SelectedFolder>,
    folderStats: Map<String, FolderStats>,
    screenshotsCount: Int,
    videosCount: Int,
    rawAndGifsCount: Int,
    recentCount: Int,
    onOpenCollection: (CollectionFilter, String) -> Unit,
    onManageFolders: () -> Unit,
    onManageAccounts: () -> Unit,
    onOpenSettings: () -> Unit,
    onAddFolderClick: () -> Unit,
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
            Text(
                text = "Collections",
                color = TextPrimary,
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Browse media across your selected folders",
                color = TextMuted,
                fontSize = 13.sp
            )
        }

        // Quick 2-column Google Photos pill cards
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CollectionChipCard(
                        icon = Icons.Filled.Folder,
                        title = "Folders",
                        subtitle = "${selectedFolders.count { it.enabled }} enabled",
                        onClick = onManageFolders,
                        modifier = Modifier.weight(1f)
                    )
                    CollectionChipCard(
                        icon = Icons.Filled.Screenshot,
                        title = "Screenshots",
                        subtitle = "$screenshotsCount items",
                        onClick = { onOpenCollection(CollectionFilter.Screenshots, "Screenshots") },
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CollectionChipCard(
                        icon = Icons.Filled.PlayCircle,
                        title = "Videos",
                        subtitle = "$videosCount items",
                        onClick = { onOpenCollection(CollectionFilter.Videos, "Videos") },
                        modifier = Modifier.weight(1f)
                    )
                    CollectionChipCard(
                        icon = Icons.Filled.Movie,
                        title = "RAW & GIFs",
                        subtitle = "$rawAndGifsCount items",
                        onClick = { onOpenCollection(CollectionFilter.RawAndGifs, "RAW & GIFs") },
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CollectionChipCard(
                        icon = Icons.Filled.Schedule,
                        title = "Recently added",
                        subtitle = "$recentCount items",
                        onClick = { onOpenCollection(CollectionFilter.RecentlyAdded, "Recently added") },
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.weight(1f))
                }
            }
        }

        // "On this device" section
        item {
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "On this device",
                    color = TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Manage",
                    color = AccentBlue,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onManageFolders)
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                )
            }
        }

        item {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(selectedFolders, key = { it.path }) { folder ->
                    val stats = folderStats[folder.path]
                    DeviceFolderCard(
                        folder = folder,
                        stats = stats,
                        onClick = {
                            onOpenCollection(
                                CollectionFilter.Folder(folder.path, folder.displayName),
                                folder.displayName
                            )
                        }
                    )
                }
                item(key = "add_folder_card") {
                    Column(
                        modifier = Modifier
                            .width(136.dp)
                            .height(112.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(BgCard)
                            .border(1.dp, BorderSubtle, RoundedCornerShape(16.dp))
                            .clickable(onClick = onAddFolderClick)
                            .padding(14.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(BgNavActive)
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = "Add folder", tint = TextNavActive)
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "Add folder",
                            color = AccentBlue,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }

        // Utilities / Setup shortcuts
        item {
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Setup & controls",
                color = TextPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CollectionChipCard(
                    icon = Icons.Filled.ManageAccounts,
                    title = "Google accounts",
                    subtitle = "In-app login, switch or remove",
                    onClick = onManageAccounts,
                    modifier = Modifier.fillMaxWidth()
                )
                CollectionChipCard(
                    icon = Icons.Filled.Settings,
                    title = "Backup settings",
                    subtitle = "Original Quality locked • Wi-Fi, threads, engine",
                    onClick = onOpenSettings,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun CollectionChipCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(BgCard)
            .border(1.dp, BorderSubtle, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = TextNavActive,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                color = TextMuted,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun DeviceFolderCard(
    folder: SelectedFolder,
    stats: FolderStats?,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .width(150.dp)
            .height(112.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(BgCard)
            .border(1.dp, BorderSubtle, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Filled.Folder,
                contentDescription = null,
                tint = AccentBlue,
                modifier = Modifier.size(24.dp)
            )
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (folder.enabled) AccentGreen else TextMuted)
            )
        }
        Column {
            Text(
                text = folder.displayName,
                color = TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = if (stats != null) {
                    "${stats.count} • ${MediaConstants.formatBytes(stats.totalBytes)}"
                } else {
                    if (folder.enabled) "Selected" else "Paused"
                },
                color = TextSecondary,
                fontSize = 11.5.sp,
                maxLines = 1
            )
        }
    }
}
