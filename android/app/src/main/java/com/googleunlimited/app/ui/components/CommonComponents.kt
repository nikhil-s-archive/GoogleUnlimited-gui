package com.googleunlimited.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.ManageAccounts
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.googleunlimited.app.data.MediaConstants
import com.googleunlimited.app.model.AccountInfo
import com.googleunlimited.app.model.ActiveUploadInfo
import com.googleunlimited.app.model.DbStats
import com.googleunlimited.app.ui.theme.AccentBlue
import com.googleunlimited.app.ui.theme.AccentBlueSolid
import com.googleunlimited.app.ui.theme.AccentGreen
import com.googleunlimited.app.ui.theme.AccentGreenBg
import com.googleunlimited.app.ui.theme.BgCard
import com.googleunlimited.app.ui.theme.BgChrome
import com.googleunlimited.app.ui.theme.BgControl
import com.googleunlimited.app.ui.theme.BgNavActive
import com.googleunlimited.app.ui.theme.BgSearch
import com.googleunlimited.app.ui.theme.BgSurface
import com.googleunlimited.app.ui.theme.BorderSubtle
import com.googleunlimited.app.ui.theme.TextMuted
import com.googleunlimited.app.ui.theme.TextNavActive
import com.googleunlimited.app.ui.theme.TextPrimary
import com.googleunlimited.app.ui.theme.TextSecondary

@Composable
fun GooglePhotosTopBar(
    searchActive: Boolean,
    searchQuery: String,
    isBackupRunning: Boolean,
    activeAccount: AccountInfo?,
    onSearchToggle: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onAddFolderClick: () -> Unit,
    onBackupClick: () -> Unit,
    onAvatarClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = BgChrome,
        modifier = modifier.fillMaxWidth()
    ) {
        if (searchActive) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .height(46.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(BgSearch)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Filled.Search,
                    contentDescription = "Search",
                    tint = TextSecondary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(10.dp))
                Box(modifier = Modifier.weight(1f)) {
                    if (searchQuery.isEmpty()) {
                        Text(
                            text = "Search your photos",
                            color = TextMuted,
                            fontSize = 15.sp
                        )
                    }
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = onSearchQueryChange,
                        singleLine = true,
                        textStyle = TextStyle(color = TextPrimary, fontSize = 15.sp),
                        cursorBrush = SolidColor(AccentBlue),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                IconButton(
                    onClick = {
                        if (searchQuery.isNotEmpty()) onSearchQueryChange("") else onSearchToggle()
                    },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "Close search",
                        tint = TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(60.dp)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "Google",
                        color = Color.White,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "Photos",
                        color = TextSecondary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Normal
                    )
                }
                IconButton(onClick = onSearchToggle) {
                    Icon(
                        imageVector = Icons.Filled.Search,
                        contentDescription = "Search photos",
                        tint = TextSecondary
                    )
                }
                IconButton(onClick = onAddFolderClick) {
                    Icon(
                        imageVector = Icons.Filled.Add,
                        contentDescription = "Add folder",
                        tint = TextSecondary
                    )
                }
                Box {
                    IconButton(onClick = onBackupClick) {
                        Icon(
                            imageVector = Icons.Filled.CloudUpload,
                            contentDescription = if (isBackupRunning) "Stop backup" else "Start backup",
                            tint = if (isBackupRunning) AccentGreen else TextSecondary
                        )
                    }
                    if (isBackupRunning) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 10.dp, end = 10.dp)
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(AccentGreen)
                        )
                    }
                }
                Spacer(Modifier.width(4.dp))
                AvatarCircle(
                    email = activeAccount?.email,
                    isBackingUp = isBackupRunning,
                    onClick = onAvatarClick
                )
            }
        }
    }
}

@Composable
fun AvatarCircle(
    email: String?,
    isBackingUp: Boolean,
    onClick: () -> Unit,
    sizeDp: Int = 34
) {
    val initial = email?.firstOrNull()?.uppercaseChar()?.toString() ?: "G"
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .background(if (email != null) BgNavActive else BgControl)
            .border(
                width = 1.5.dp,
                color = if (isBackingUp) AccentGreen else AccentBlue,
                shape = CircleShape
            )
            .clickable(onClick = onClick)
    ) {
        Text(
            text = initial,
            color = TextNavActive,
            fontSize = (sizeDp * 0.44f).sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
fun StatusBadge(
    text: String,
    backgroundColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(backgroundColor)
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Text(
            text = text,
            color = contentColor,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun ActiveUploadBanner(
    info: ActiveUploadInfo,
    onSkipClick: (() -> Unit)? = null,
    onCancelClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(BgNavActive)
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Backing up ${info.fileName}",
                color = TextNavActive,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "${(info.progress * 100f).toInt()}%",
                color = TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )
            if (onSkipClick != null) {
                Spacer(Modifier.width(6.dp))
                IconButton(
                    onClick = onSkipClick,
                    modifier = Modifier.size(24.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.SkipNext,
                        contentDescription = "Skip current upload",
                        tint = TextNavActive,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            if (onCancelClick != null) {
                Spacer(Modifier.width(4.dp))
                IconButton(
                    onClick = onCancelClick,
                    modifier = Modifier.size(22.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "Cancel upload",
                        tint = TextNavActive,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
        Spacer(Modifier.height(3.dp))
        Text(
            text = "${MediaConstants.formatBytes(info.uploadedBytes)} / ${MediaConstants.formatBytes(info.totalBytes)}  •  Original Quality  •  ${info.elapsedSecs.toInt()}s",
            color = TextNavActive.copy(alpha = 0.85f),
            fontSize = 11.5.sp
        )
        Spacer(Modifier.height(6.dp))
        LinearProgressIndicator(
            progress = { info.progress.coerceIn(0f, 1f) },
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp)),
            color = AccentBlue,
            trackColor = Color(0xFF003050)
        )
    }
}

@Composable
fun StatCard(
    label: String,
    value: String,
    valueColor: Color = TextPrimary,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(BgCard)
            .border(1.dp, BorderSubtle, RoundedCornerShape(14.dp))
            .padding(14.dp)
    ) {
        Text(text = value, color = valueColor, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(2.dp))
        Text(text = label, color = TextSecondary, fontSize = 12.sp)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountMenuBottomSheet(
    activeAccount: AccountInfo?,
    stats: DbStats,
    enabledFolderCount: Int,
    isBackupRunning: Boolean,
    onDismiss: () -> Unit,
    onSignInClick: () -> Unit,
    onManageAccounts: () -> Unit,
    onManageFolders: () -> Unit,
    onOpenSettings: () -> Unit,
    onBackupNow: () -> Unit,
    onPickAndUpload: () -> Unit,
    onOpenGooglePhotosWeb: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = BgSurface,
        contentColor = TextPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
        ) {
            // Account header card
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(BgCard)
                    .padding(16.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AvatarCircle(
                        email = activeAccount?.email,
                        isBackingUp = isBackupRunning,
                        onClick = {},
                        sizeDp = 44
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = activeAccount?.email ?: "Not signed in",
                            color = TextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(4.dp))
                        StatusBadge(
                            text = "Original Quality • Selected Folders",
                            backgroundColor = AccentGreenBg,
                            contentColor = AccentGreen
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${MediaConstants.formatBytes(stats.totalBytes)} backed up",
                        color = TextSecondary,
                        fontSize = 12.5.sp
                    )
                    Text(
                        text = "${stats.totalUploads} items",
                        color = TextMuted,
                        fontSize = 12.5.sp
                    )
                }
                Spacer(Modifier.height(6.dp))
                val ratio = if (stats.totalUploads == 0L) 0f else {
                    (stats.totalBytes.toFloat() / (15f * 1024f * 1024f * 1024f)).coerceIn(0.05f, 1f)
                }
                LinearProgressIndicator(
                    progress = { ratio },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = AccentBlue,
                    trackColor = BorderSubtle
                )
                if (activeAccount == null) {
                    Spacer(Modifier.height(12.dp))
                    Surface(
                        color = AccentBlueSolid,
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onDismiss()
                                onSignInClick()
                            }
                    ) {
                        Text(
                            text = "Sign in with Google",
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            modifier = Modifier.padding(vertical = 11.dp, horizontal = 18.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            SheetActionRow(
                icon = Icons.Filled.AddPhotoAlternate,
                title = "Pick & upload photos/videos",
                subtitle = "Upload only selected items in Original Quality",
                onClick = { onDismiss(); onPickAndUpload() }
            )
            SheetActionRow(
                icon = Icons.Filled.Backup,
                title = if (isBackupRunning) "Stop backup" else "Back up selected folders now",
                subtitle = "$enabledFolderCount folder(s) enabled • Original Quality",
                onClick = { onDismiss(); onBackupNow() }
            )
            SheetActionRow(
                icon = Icons.Filled.Folder,
                title = "Selected folders",
                subtitle = "Choose which folders to back up",
                onClick = { onDismiss(); onManageFolders() }
            )
            SheetActionRow(
                icon = Icons.Filled.ManageAccounts,
                title = "Google accounts",
                subtitle = "Add, switch, or remove accounts",
                onClick = { onDismiss(); onManageAccounts() }
            )
            SheetActionRow(
                icon = Icons.Filled.Settings,
                title = "Photos settings",
                subtitle = "Backup rules, Wi-Fi, threads, engine",
                onClick = { onDismiss(); onOpenSettings() }
            )

            HorizontalDivider(
                color = BorderSubtle,
                modifier = Modifier.padding(vertical = 8.dp)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center
            ) {
                TextButton(onClick = { onDismiss(); onOpenGooglePhotosWeb() }) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = null,
                        tint = AccentBlue,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Open photos.google.com", color = AccentBlue, fontSize = 13.5.sp)
                }
            }
        }
    }
}

@Composable
private fun SheetActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = TextSecondary,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, color = TextPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
            Text(text = subtitle, color = TextMuted, fontSize = 12.sp)
        }
    }
}

@Composable
fun BackupIndicatorDot(uploaded: Boolean, modifier: Modifier = Modifier) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(20.dp)
            .clip(CircleShape)
            .background(Color(0xB3131314))
    ) {
        Icon(
            imageVector = if (uploaded) Icons.Filled.CloudDone else Icons.Filled.CloudOff,
            contentDescription = if (uploaded) "Backed up" else "Not backed up",
            tint = if (uploaded) AccentGreen else TextSecondary,
            modifier = Modifier.size(12.dp)
        )
    }
}

@Composable
fun CheckBadge(modifier: Modifier = Modifier) {
    Icon(
        imageVector = Icons.Filled.CheckCircle,
        contentDescription = "Selected",
        tint = AccentBlue,
        modifier = modifier.size(20.dp)
    )
}
