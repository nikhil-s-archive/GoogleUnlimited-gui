package com.googleunlimited.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Login
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.googleunlimited.app.data.DeviceBucket
import com.googleunlimited.app.data.MediaConstants
import com.googleunlimited.app.model.AccountInfo
import com.googleunlimited.app.model.SelectedFolder
import com.googleunlimited.app.ui.components.StatusBadge
import com.googleunlimited.app.ui.theme.AccentBlue
import com.googleunlimited.app.ui.theme.AccentBlueSolid
import com.googleunlimited.app.ui.theme.AccentGreen
import com.googleunlimited.app.ui.theme.AccentGreenBg
import com.googleunlimited.app.ui.theme.BgCard
import com.googleunlimited.app.ui.theme.BgChrome
import com.googleunlimited.app.ui.theme.BgNavActive
import com.googleunlimited.app.ui.theme.BorderOutline
import com.googleunlimited.app.ui.theme.BorderSubtle
import com.googleunlimited.app.ui.theme.TextMuted
import com.googleunlimited.app.ui.theme.TextNavActive
import com.googleunlimited.app.ui.theme.TextPrimary
import com.googleunlimited.app.ui.theme.TextSecondary

/**
 * First-run setup flow matching Google Photos onboarding:
 *   Step 0: Welcome (Original Quality • Background Auto-Backup)
 *   Step 1: In-app Google Account login (WebView auto-captures oauth_token)
 *   Step 2: Choose "Auto-backup ALL photos & videos" (default ON) or select specific folders
 */
@Composable
fun SetupOnboardingScreen(
    activeAccount: AccountInfo?,
    backupAllMedia: Boolean,
    wifiOnly: Boolean,
    selectedFolders: List<SelectedFolder>,
    deviceBuckets: List<DeviceBucket>,
    hasMediaPermission: Boolean,
    onRequestMediaPermission: () -> Unit,
    onOpenInAppLogin: () -> Unit,
    onToggleBackupAllMedia: (Boolean) -> Unit,
    onToggleWifiOnly: (Boolean) -> Unit,
    onToggleBucket: (DeviceBucket) -> Unit,
    onPickSafFolder: () -> Unit,
    onFinishSetup: () -> Unit
) {
    var step by remember { mutableIntStateOf(0) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgChrome)
            .padding(horizontal = 22.dp, vertical = 20.dp)
    ) {
        // Step progress dots
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp, bottom = 20.dp),
            horizontalArrangement = Arrangement.Center
        ) {
            repeat(3) { idx ->
                Box(
                    modifier = Modifier
                        .padding(horizontal = 4.dp)
                        .height(5.dp)
                        .width(if (idx == step) 28.dp else 10.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(if (idx <= step) AccentBlue else BorderSubtle)
                )
            }
        }

        when (step) {
            0 -> {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(84.dp)
                            .clip(CircleShape)
                            .background(BgNavActive)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.PhotoLibrary,
                            contentDescription = null,
                            tint = TextNavActive,
                            modifier = Modifier.size(40.dp)
                        )
                    }
                    Spacer(Modifier.height(24.dp))
                    Text(
                        text = "Welcome to Google Photos",
                        color = TextPrimary,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "Back up only the folders you choose in highest Original Quality with SHA-256 deduplication and Google Photos navigation.",
                        color = TextSecondary,
                        fontSize = 14.5.sp,
                        lineHeight = 21.sp,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(20.dp))
                    StatusBadge(
                        text = "Original Quality Locked • No Quota Flags",
                        backgroundColor = AccentGreenBg,
                        contentColor = AccentGreen
                    )
                }

                Button(
                    onClick = { step = 1 },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlueSolid),
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                ) {
                    Text("Get started", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(6.dp))
                TextButton(
                    onClick = onFinishSetup,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) {
                    Text("Skip setup for now", color = TextMuted, fontSize = 13.5.sp)
                }
            }

            1 -> {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(76.dp)
                            .clip(CircleShape)
                            .background(if (activeAccount != null) AccentGreenBg else BgNavActive)
                    ) {
                        Icon(
                            imageVector = if (activeAccount != null) Icons.Filled.Check else Icons.Filled.Login,
                            contentDescription = null,
                            tint = if (activeAccount != null) AccentGreen else TextNavActive,
                            modifier = Modifier.size(34.dp)
                        )
                    }
                    Spacer(Modifier.height(22.dp))
                    Text(
                        text = if (activeAccount != null) "Google account connected" else "Sign in with Google",
                        color = TextPrimary,
                        fontSize = 23.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = if (activeAccount != null) {
                            "Signed in as ${activeAccount.email}. Your token is stored encrypted in Android Keystore."
                        } else {
                            "Use the built-in secure Google login screen. Your oauth_token is captured automatically — no browser DevTools needed."
                        },
                        color = TextSecondary,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(24.dp))
                    Button(
                        onClick = onOpenInAppLogin,
                        colors = ButtonDefaults.buttonColors(containerColor = AccentBlueSolid),
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Login,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (activeAccount != null) "Add another account" else "Open in-app Google sign-in",
                            color = Color.White,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(onClick = { step = 0 }) {
                        Text("Back", color = TextSecondary)
                    }
                    Button(
                        onClick = {
                            if (!hasMediaPermission) onRequestMediaPermission()
                            step = 2
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = BgNavActive),
                        shape = RoundedCornerShape(22.dp)
                    ) {
                        Text(
                            text = if (activeAccount != null) "Next: Choose folders" else "Skip for now",
                            color = TextNavActive,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            else -> {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Automatic background backup",
                        color = TextPrimary,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Back up every photo and video automatically in the background in Original Quality — even when the app is closed.",
                        color = TextSecondary,
                        fontSize = 13.5.sp,
                        lineHeight = 19.sp
                    )
                    Spacer(Modifier.height(14.dp))

                    if (!hasMediaPermission) {
                        OutlinedButton(
                            onClick = onRequestMediaPermission,
                            border = androidx.compose.foundation.BorderStroke(1.dp, AccentBlue),
                            shape = RoundedCornerShape(22.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Allow photo & video access", color = AccentBlue)
                        }
                        Spacer(Modifier.height(10.dp))
                    }

                    // Primary toggle: Auto-backup ALL photos & videos (default ON)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (backupAllMedia) BgNavActive else BgCard)
                            .border(
                                1.dp,
                                if (backupAllMedia) AccentBlue else BorderSubtle,
                                RoundedCornerShape(14.dp)
                            )
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Back up all photos & videos",
                                color = TextPrimary,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Auto-detects new Camera, Screenshots & Downloads media",
                                color = TextSecondary,
                                fontSize = 12.sp
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Switch(
                            checked = backupAllMedia,
                            onCheckedChange = onToggleBackupAllMedia,
                            colors = SwitchDefaults.colors(checkedTrackColor = AccentGreen)
                        )
                    }

                    Spacer(Modifier.height(8.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(BgCard)
                            .border(1.dp, BorderSubtle, RoundedCornerShape(14.dp))
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Wi-Fi only", color = TextPrimary, fontSize = 14.sp)
                            Text("Avoid using mobile data for background uploads", color = TextMuted, fontSize = 11.5.sp)
                        }
                        Switch(
                            checked = wifiOnly,
                            onCheckedChange = onToggleWifiOnly,
                            colors = SwitchDefaults.colors(checkedTrackColor = AccentGreen)
                        )
                    }

                    if (!backupAllMedia) {
                        Spacer(Modifier.height(12.dp))
                        OutlinedButton(
                            onClick = onPickSafFolder,
                            border = androidx.compose.foundation.BorderStroke(1.dp, BorderOutline),
                            shape = RoundedCornerShape(22.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Folder,
                                contentDescription = null,
                                tint = AccentBlue,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("Browse custom folder...", color = AccentBlue)
                        }

                        Spacer(Modifier.height(10.dp))

                        val selectedPaths = selectedFolders.map { it.path }.toSet()
                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(deviceBuckets, key = { it.path }) { bucket ->
                                val isSelected = bucket.path in selectedPaths
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(if (isSelected) BgNavActive else BgCard)
                                        .border(
                                            1.dp,
                                            if (isSelected) AccentBlue else BorderSubtle,
                                            RoundedCornerShape(14.dp)
                                        )
                                        .clickable { onToggleBucket(bucket) }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(
                                        checked = isSelected,
                                        onCheckedChange = { onToggleBucket(bucket) },
                                        colors = CheckboxDefaults.colors(
                                            checkedColor = AccentBlue,
                                            checkmarkColor = BgChrome,
                                            uncheckedColor = TextMuted
                                        )
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = bucket.displayName,
                                            color = TextPrimary,
                                            fontSize = 14.5.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                        Text(
                                            text = "${bucket.count} items • ${MediaConstants.formatBytes(bucket.totalBytes)}",
                                            color = TextSecondary,
                                            fontSize = 12.sp
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                }

                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = { step = 1 }) {
                        Text("Back", color = TextSecondary)
                    }
                    Button(
                        onClick = onFinishSetup,
                        colors = ButtonDefaults.buttonColors(containerColor = AccentBlueSolid),
                        shape = RoundedCornerShape(24.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CloudDone,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = when {
                                backupAllMedia -> "Enable auto-backup"
                                selectedFolders.isEmpty() -> "Finish"
                                else -> "Start (${selectedFolders.size})"
                            },
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}
