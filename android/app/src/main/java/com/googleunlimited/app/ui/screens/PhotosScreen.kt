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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.request.videoFrameMillis
import com.googleunlimited.app.data.MediaConstants
import com.googleunlimited.app.model.ActiveUploadInfo
import com.googleunlimited.app.model.GalleryGroup
import com.googleunlimited.app.model.GalleryItem
import com.googleunlimited.app.ui.components.ActiveUploadBanner
import com.googleunlimited.app.ui.components.BackupIndicatorDot
import com.googleunlimited.app.ui.theme.AccentBlue
import com.googleunlimited.app.ui.theme.AccentBlueSolid
import com.googleunlimited.app.ui.theme.BgCard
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
    hasSelectedFolders: Boolean,
    isScanning: Boolean,
    onGridColumnsChange: (Int) -> Unit,
    onItemClick: (Int) -> Unit,
    onAddFolderClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val backedUpCount = allItems.count { it.uploaded }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(BgSurface)
    ) {
        if (activeUpload != null) {
            ActiveUploadBanner(
                info = activeUpload,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }

        // Compact header with count and Google Photos-style density slider
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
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
                        "Scanning selected folders..."
                    } else {
                        "${allItems.size} items • $backedUpCount backed up"
                    },
                    color = TextMuted,
                    fontSize = 12.sp
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(18.dp))
                    .background(BgCard)
                    .border(1.dp, BorderSubtle, RoundedCornerShape(18.dp))
                    .padding(horizontal = 10.dp, vertical = 2.dp)
            ) {
                Text(text = "${gridColumns}×", color = TextSecondary, fontSize = 11.5.sp)
                Slider(
                    value = gridColumns.toFloat(),
                    onValueChange = { onGridColumnsChange(it.toInt().coerceIn(2, 6)) },
                    valueRange = 2f..6f,
                    steps = 3,
                    modifier = Modifier.width(84.dp),
                    colors = SliderDefaults.colors(
                        thumbColor = AccentBlue,
                        activeTrackColor = AccentBlue,
                        inactiveTrackColor = BgControlHover
                    )
                )
            }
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
                        text = if (!hasSelectedFolders) "No folders selected yet" else "No media found",
                        color = TextPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = if (!hasSelectedFolders) {
                            "Tap + to choose device folders to view and back up in Original Quality."
                        } else {
                            "Add photos or videos to your selected folders, or clear your search filter."
                        },
                        color = TextSecondary,
                        fontSize = 13.5.sp,
                        textAlign = TextAlign.Center
                    )
                    if (!hasSelectedFolders) {
                        Spacer(Modifier.height(18.dp))
                        Button(
                            onClick = onAddFolderClick,
                            colors = ButtonDefaults.buttonColors(containerColor = AccentBlueSolid),
                            shape = RoundedCornerShape(22.dp)
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Select folders", color = Color.White, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        } else {
            // Map each item to its flat index for the swipeable Lightbox
            val flatIndexByKey = HashMap<String, Int>(allItems.size * 2)
            allItems.forEachIndexed { idx, item -> flatIndexByKey[item.path] = idx }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 92.dp)
            ) {
                for (group in groups) {
                    item(key = "hdr_${group.dateKey}") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = group.heading,
                                color = TextPrimary,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Medium
                            )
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
                                    MediaGridTile(
                                        item = item,
                                        onClick = { onItemClick(globalIdx) },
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
}

@Composable
private fun MediaGridTile(
    item: GalleryItem,
    onClick: () -> Unit,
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
            .clip(RoundedCornerShape(4.dp))
            .background(BgCard)
            .clickable(onClick = onClick)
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

        // Fallback icon for unsupported RAW previews or missing files
        if (isRaw) {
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

        BackupIndicatorDot(
            uploaded = item.uploaded,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(5.dp)
        )
    }
}
