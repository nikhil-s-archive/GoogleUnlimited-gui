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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Login
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.googleunlimited.app.model.AccountInfo
import com.googleunlimited.app.ui.components.AvatarCircle
import com.googleunlimited.app.ui.components.StatusBadge
import com.googleunlimited.app.ui.theme.AccentBlue
import com.googleunlimited.app.ui.theme.AccentBlueSolid
import com.googleunlimited.app.ui.theme.AccentGreen
import com.googleunlimited.app.ui.theme.AccentGreenBg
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
fun AccountsScreen(
    accounts: List<AccountInfo>,
    engineSummary: String,
    accountMessage: Pair<Boolean, String>?,
    onBack: () -> Unit,
    onOpenInAppLogin: () -> Unit,
    onSetActive: (String) -> Unit,
    onRemoveAccount: (String) -> Unit
) {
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
            title = { Text("Google accounts", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold) }
        )

        LazyColumn(
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(BgCard)
                        .border(1.dp, BorderSubtle, RoundedCornerShape(16.dp))
                        .padding(16.dp)
                ) {
                    Text(
                        text = "In-app Google sign-in",
                        color = TextPrimary,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Sign in inside the app to automatically capture your oauth_token cookie and store it encrypted in Android Keystore.",
                        color = TextSecondary,
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = onOpenInAppLogin,
                        colors = ButtonDefaults.buttonColors(containerColor = AccentBlueSolid),
                        shape = RoundedCornerShape(22.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Filled.Login, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Add Google account", color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                    if (accountMessage != null) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = accountMessage.second,
                            color = if (accountMessage.first) AccentGreen else AccentRed,
                            fontSize = 12.5.sp
                        )
                    }
                }
            }

            if (accounts.isEmpty()) {
                item {
                    Text(
                        text = "No Google accounts connected yet.",
                        color = TextMuted,
                        fontSize = 13.5.sp,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                }
            } else {
                items(accounts, key = { it.email }) { acc ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(BgCard)
                            .border(1.dp, BorderSubtle, RoundedCornerShape(14.dp))
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AvatarCircle(
                            email = acc.email,
                            isBackingUp = acc.active,
                            onClick = {},
                            sizeDp = 38
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(acc.email, color = TextPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(3.dp))
                            if (acc.active) {
                                StatusBadge("Active", AccentGreenBg, AccentGreen)
                            } else {
                                Text(acc.source, color = TextMuted, fontSize = 11.5.sp)
                            }
                        }
                        if (!acc.active) {
                            OutlinedButton(
                                onClick = { onSetActive(acc.email) },
                                shape = RoundedCornerShape(18.dp)
                            ) {
                                Text("Use", color = AccentBlue, fontSize = 12.sp)
                            }
                        }
                        IconButton(onClick = { onRemoveAccount(acc.email) }) {
                            Icon(Icons.Filled.DeleteOutline, contentDescription = "Remove", tint = AccentRed)
                        }
                    }
                }
            }

            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(BgCard)
                        .padding(14.dp)
                ) {
                    Text("Upload engine status", color = TextPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(3.dp))
                    Text(engineSummary, color = TextSecondary, fontSize = 12.sp)
                }
            }
        }
    }
}
