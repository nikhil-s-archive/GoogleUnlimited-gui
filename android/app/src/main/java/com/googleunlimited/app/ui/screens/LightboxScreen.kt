package com.googleunlimited.app.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.request.videoFrameMillis
import com.googleunlimited.app.data.MediaConstants
import com.googleunlimited.app.model.GalleryItem
import com.googleunlimited.app.ui.components.StatusBadge
import com.googleunlimited.app.ui.theme.AccentAmber
import com.googleunlimited.app.ui.theme.AccentAmberBg
import com.googleunlimited.app.ui.theme.AccentBlue
import com.googleunlimited.app.ui.theme.AccentBlueSolid
import com.googleunlimited.app.ui.theme.AccentGreen
import com.googleunlimited.app.ui.theme.AccentGreenBg
import com.googleunlimited.app.ui.theme.BgSurface
import com.googleunlimited.app.ui.theme.TextMuted
import com.googleunlimited.app.ui.theme.TextPrimary
import com.googleunlimited.app.ui.theme.TextSecondary
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LightboxScreen(
    items: List<GalleryItem>,
    initialIndex: Int,
    skippedPaths: Set<String> = emptySet(),
    onBack: () -> Unit,
    onUploadItem: (GalleryItem, String?) -> Unit,
    onToggleSkipItem: (String) -> Unit,
    onShowMessage: (String) -> Unit
) {
    if (items.isEmpty()) {
        onBack()
        return
    }
    val safeInitial = initialIndex.coerceIn(0, items.lastIndex)
    val pagerState = rememberPagerState(initialPage = safeInitial, pageCount = { items.size })
    var showInfo by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val currentItem = items[pagerState.currentPage]
    val isCurrentSkipped = currentItem.path in skippedPaths || currentItem.skipped
    val isVideo = MediaConstants.isVideo(currentItem.fileName) || currentItem.mimeType.startsWith("video/")

    fun shareItem(item: GalleryItem) {
        runCatching {
            val uri = if (item.contentUri.startsWith("content://")) {
                Uri.parse(item.contentUri)
            } else {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", File(item.path))
            }
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = item.mimeType.ifBlank { if (isVideo) "video/*" else "image/*" }
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, "Share media"))
        }.onFailure { onShowMessage("Could not share this file") }
    }

    fun playVideo(item: GalleryItem) {
        runCatching {
            val uri = if (item.contentUri.startsWith("content://")) {
                Uri.parse(item.contentUri)
            } else {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", File(item.path))
            }
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, item.mimeType.ifBlank { "video/*" })
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(intent)
        }.onFailure { onShowMessage("No video player available") }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize()
        ) { page ->
            val item = items[page]
            val pageIsVideo = MediaConstants.isVideo(item.fileName) || item.mimeType.startsWith("video/")
            var scale by remember(page) { mutableFloatStateOf(1f) }
            var offsetX by remember(page) { mutableFloatStateOf(0f) }
            var offsetY by remember(page) { mutableFloatStateOf(0f) }
            val model: Any = if (item.contentUri.startsWith("content://")) {
                item.contentUri
            } else {
                File(item.path)
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(page) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val next = (scale * zoom).coerceIn(1f, 4f)
                            scale = next
                            if (next > 1f) {
                                offsetX += pan.x
                                offsetY += pan.y
                            } else {
                                offsetX = 0f
                                offsetY = 0f
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(model)
                        .apply { if (pageIsVideo) videoFrameMillis(1000L) }
                        .build(),
                    contentDescription = item.fileName,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = offsetX
                            translationY = offsetY
                        }
                )
                if (pageIsVideo) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(Color(0xB3000000))
                            .clickable { playVideo(item) }
                    ) {
                        Icon(
                            imageVector = Icons.Filled.PlayArrow,
                            contentDescription = "Play video",
                            tint = Color.White,
                            modifier = Modifier.size(36.dp)
                        )
                    }
                }
            }
        }

        // Top translucent bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0x88000000))
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
            }
            Spacer(Modifier.width(4.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = currentItem.fileName,
                    color = Color.White,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1
                )
                Text(
                    text = "${pagerState.currentPage + 1} / ${items.size}",
                    color = TextSecondary,
                    fontSize = 11.5.sp
                )
            }
            IconButton(onClick = { showInfo = true }) {
                Icon(Icons.Filled.Info, contentDescription = "Info", tint = Color.White)
            }
        }

        // Bottom Google Photos action bar
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color(0xA6000000))
                .padding(horizontal = 24.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            LightboxAction(Icons.Filled.Share, "Share") { shareItem(currentItem) }
            if (currentItem.uploaded) {
                LightboxAction(Icons.AutoMirrored.Filled.OpenInNew, "Photos") {
                    val url = if (currentItem.mediaKey.isNotBlank()) {
                        "https://photos.google.com/photo/${currentItem.mediaKey}"
                    } else {
                        "https://photos.google.com/"
                    }
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                }
            } else {
                LightboxAction(Icons.Filled.CloudUpload, "Upload") { onUploadItem(currentItem, null) }
            }
            LightboxAction(
                icon = if (isCurrentSkipped) Icons.Filled.Restore else Icons.Filled.Block,
                label = if (isCurrentSkipped) "Unskip" else "Skip"
            ) {
                onToggleSkipItem(currentItem.path)
            }
            LightboxAction(Icons.Filled.Info, "Info") { showInfo = true }
        }
    }

    if (showInfo) {
        ModalBottomSheet(
            onDismissRequest = { showInfo = false },
            containerColor = BgSurface,
            contentColor = TextPrimary
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp)
            ) {
                Text("Details", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                Spacer(Modifier.height(10.dp))
                if (currentItem.uploaded) {
                    StatusBadge("Original Quality • Backed Up", AccentGreenBg, AccentGreen)
                } else if (isCurrentSkipped) {
                    StatusBadge("Skipped from Auto-Backup", AccentAmberBg, AccentAmber)
                } else {
                    StatusBadge("Not Backed Up Yet", AccentAmberBg, AccentAmber)
                }
                Spacer(Modifier.height(14.dp))
                InfoRow("File name", currentItem.fileName)
                InfoRow(if (currentItem.uploaded) "Backed up" else "Modified", currentItem.dateTime)
                InfoRow("Size", MediaConstants.formatBytes(currentItem.fileSize))
                if (isVideo && currentItem.durationMs > 0L) {
                    InfoRow("Duration", MediaConstants.formatDuration(currentItem.durationMs))
                }
                InfoRow("Location", currentItem.path)
                if (currentItem.mediaKey.isNotBlank()) {
                    InfoRow("Media key", currentItem.mediaKey)
                }
                if (currentItem.contentHash.isNotBlank()) {
                    InfoRow("SHA-256", "${currentItem.contentHash.take(20)}...")
                }

                Spacer(Modifier.height(14.dp))
                if (currentItem.mediaKey.isNotBlank()) {
                    OutlinedButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(currentItem.mediaKey))
                            onShowMessage("Copied media key")
                        },
                        shape = RoundedCornerShape(22.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Copy media key", color = AccentBlue)
                    }
                    Spacer(Modifier.height(8.dp))
                }
                if (!currentItem.uploaded) {
                    Button(
                        onClick = {
                            showInfo = false
                            onUploadItem(currentItem, null)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = AccentBlueSolid),
                        shape = RoundedCornerShape(22.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Upload this item now (Original Quality)", color = Color.White)
                    }
                    Spacer(Modifier.height(8.dp))
                }
                OutlinedButton(
                    onClick = { onToggleSkipItem(currentItem.path) },
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (isCurrentSkipped) "Unskip (include in auto-backup)" else "Skip from auto-backup",
                        color = if (isCurrentSkipped) AccentGreen else AccentAmber
                    )
                }
            }
        }
    }
}

@Composable
private fun LightboxAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 6.dp)
    ) {
        Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(3.dp))
        Text(label, color = Color.White, fontSize = 11.5.sp)
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Column(modifier = Modifier.padding(vertical = 5.dp)) {
        Text(label, color = TextMuted, fontSize = 11.5.sp)
        Text(value, color = TextPrimary, fontSize = 13.5.sp)
    }
}
