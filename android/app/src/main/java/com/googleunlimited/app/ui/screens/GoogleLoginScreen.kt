package com.googleunlimited.app.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.googleunlimited.app.ui.theme.AccentBlue
import com.googleunlimited.app.ui.theme.AccentBlueSolid
import com.googleunlimited.app.ui.theme.AccentGreen
import com.googleunlimited.app.ui.theme.AccentGreenBg
import com.googleunlimited.app.ui.theme.BgChrome
import com.googleunlimited.app.ui.theme.BgNavActive
import com.googleunlimited.app.ui.theme.BgSurface
import com.googleunlimited.app.ui.theme.BorderSubtle
import com.googleunlimited.app.ui.theme.TextMuted
import com.googleunlimited.app.ui.theme.TextNavActive
import com.googleunlimited.app.ui.theme.TextPrimary
import com.googleunlimited.app.ui.theme.TextSecondary
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicBoolean

private const val EMBEDDED_SETUP_URL = "https://accounts.google.com/embedded/setup/v2/android"

/**
 * In-app Google Embedded Setup login screen.
 * Automatically intercepts the `oauth_token` cookie issued by `accounts.google.com`
 * right after the user signs in and taps "I agree" — zero DevTools or manual cookie
 * copying required. Clears WebView cookies immediately after token capture.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GoogleLoginScreen(
    title: String = "Sign in with Google",
    onBack: () -> Unit,
    onTokenCaptured: (oauthToken: String, emailHint: String) -> Unit
) {
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var currentUrl by remember { mutableStateOf(EMBEDDED_SETUP_URL) }
    var capturedToken by remember { mutableStateOf<String?>(null) }
    var emailHint by remember { mutableStateOf("") }
    var showManualSheet by remember { mutableStateOf(false) }
    var manualTokenInput by remember { mutableStateOf("") }
    val captureHandled = remember { AtomicBoolean(false) }

    fun extractOAuthCookie(url: String?): String? {
        val cm = CookieManager.getInstance()
        val sources = listOfNotNull(
            url,
            "https://accounts.google.com"
        )
        for (src in sources) {
            val raw = runCatching { cm.getCookie(src) }.getOrNull().orEmpty()
            for (part in raw.split(';')) {
                val trimmed = part.trim()
                if (trimmed.startsWith("oauth_token=")) {
                    val value = trimmed.removePrefix("oauth_token=").trim()
                    if (value.length > 16) return value
                }
            }
        }
        return null
    }

    fun tryCaptureFromCookies(url: String? = null) {
        if (captureHandled.get()) return
        val token = extractOAuthCookie(url) ?: return
        if (!captureHandled.compareAndSet(false, true)) return
        capturedToken = token
        // Stop WebView immediately so Google's post-consent spinner stops consuming CPU/network.
        runCatching { webViewRef?.stopLoading() }
        // Transition immediately — cookie cleanup happens asynchronously in onDispose.
        onTokenCaptured(token, emailHint)
    }

    // Poll cookies quickly (every 250ms) so capture feels instantaneous after tapping "I agree".
    LaunchedEffect(capturedToken) {
        while (capturedToken == null) {
            tryCaptureFromCookies(currentUrl)
            delay(250L)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            val wv = webViewRef
            webViewRef = null
            runCatching {
                wv?.stopLoading()
                wv?.destroy()
                CookieManager.getInstance().removeAllCookies(null)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgChrome)
    ) {
        TopAppBar(
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = BgChrome,
                titleContentColor = TextPrimary
            ),
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = TextPrimary
                    )
                }
            },
            title = {
                Column {
                    Text(text = title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Filled.Lock,
                            contentDescription = null,
                            tint = AccentGreen,
                            modifier = Modifier.size(11.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "accounts.google.com",
                            color = TextMuted,
                            fontSize = 11.5.sp
                        )
                    }
                }
            },
            actions = {
                IconButton(onClick = { showManualSheet = true }) {
                    Icon(
                        imageVector = Icons.Filled.Key,
                        contentDescription = "Paste token manually",
                        tint = TextSecondary
                    )
                }
                IconButton(onClick = { webViewRef?.reload() }) {
                    Icon(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = "Reload",
                        tint = TextSecondary
                    )
                }
            }
        )

        // Helpful status banner explaining automatic capture
        Surface(
            color = if (capturedToken != null) AccentGreenBg else BgNavActive,
            shape = RoundedCornerShape(0.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (capturedToken != null) {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = AccentGreen,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Sign-in token captured securely! Finishing setup...",
                        color = AccentGreen,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                } else {
                    Text(
                        text = "Sign in and tap \"I agree\". We'll capture the token automatically even if the page keeps spinning.",
                        color = TextNavActive,
                        fontSize = 12.sp,
                        lineHeight = 16.sp
                    )
                }
            }
        }

        if (loadProgress in 1..99 && capturedToken == null) {
            LinearProgressIndicator(
                progress = { loadProgress / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.5.dp),
                color = AccentBlue,
                trackColor = BgChrome
            )
        }

        Box(modifier = Modifier.weight(1f)) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    createGoogleSetupWebView(
                        context = ctx,
                        onProgress = { loadProgress = it },
                        onUrlChanged = { url ->
                            currentUrl = url
                            tryCaptureFromCookies(url)
                        },
                        onEmailDetected = { detected ->
                            if (emailHint.isBlank() && detected.contains('@')) {
                                emailHint = detected
                            }
                        }
                    ).also { wv ->
                        webViewRef = wv
                        wv.loadUrl(EMBEDDED_SETUP_URL)
                    }
                }
            )
        }

        // Bottom fallback strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(BgSurface)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Credentials stay only on this device",
                color = TextMuted,
                fontSize = 11.5.sp
            )
            Text(
                text = "Manual token",
                color = AccentBlue,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { showManualSheet = true }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }

    if (showManualSheet) {
        ModalBottomSheet(
            onDismissRequest = { showManualSheet = false },
            containerColor = BgSurface,
            contentColor = TextPrimary
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp)
            ) {
                Text(
                    text = "Paste oauth_token manually",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Optional fallback if you already grabbed the oauth_token cookie from a desktop browser.",
                    fontSize = 13.sp,
                    color = TextSecondary
                )
                Spacer(Modifier.height(14.dp))
                OutlinedTextField(
                    value = emailHint,
                    onValueChange = { emailHint = it },
                    label = { Text("Email (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = AccentBlue,
                        unfocusedBorderColor = BorderSubtle,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    )
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = manualTokenInput,
                    onValueChange = { manualTokenInput = it },
                    label = { Text("oauth_token cookie value") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = AccentBlue,
                        unfocusedBorderColor = BorderSubtle,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    )
                )
                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = { showManualSheet = false }) {
                        Text("Cancel", color = TextSecondary)
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            val tok = manualTokenInput.trim()
                            if (tok.isNotEmpty() && captureHandled.compareAndSet(false, true)) {
                                capturedToken = tok
                                showManualSheet = false
                                runCatching { webViewRef?.stopLoading() }
                                onTokenCaptured(tok, emailHint.trim())
                            }
                        },
                        enabled = manualTokenInput.trim().isNotEmpty(),
                        colors = ButtonDefaults.buttonColors(containerColor = AccentBlueSolid)
                    ) {
                        Text("Connect", color = Color.White)
                    }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun createGoogleSetupWebView(
    context: android.content.Context,
    onProgress: (Int) -> Unit,
    onUrlChanged: (String) -> Unit,
    onEmailDetected: (String) -> Unit
): WebView {
    return WebView(context).apply {
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            allowFileAccess = false
            allowContentAccess = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportZoom(true)
            builtInZoomControls = false
        }

        webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                onProgress(newProgress)
            }
        }

        webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                if (url != null) onUrlChanged(url)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (url != null) onUrlChanged(url)
                // Best-effort read of the displayed Google account email from the login page.
                view?.evaluateJavascript(
                    """
                    (function() {
                      var el = document.querySelector('[data-identifier], [data-email]');
                      if (el) return el.getAttribute('data-identifier') || el.getAttribute('data-email') || '';
                      var input = document.querySelector('input[type="email"]');
                      return input ? input.value : '';
                    })();
                    """.trimIndent()
                ) { raw ->
                    val cleaned = raw?.trim()?.trim('"').orEmpty()
                    if (cleaned.contains('@') && !cleaned.equals("null", ignoreCase = true)) {
                        onEmailDetected(cleaned)
                    }
                }
            }

            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val url = request?.url?.toString() ?: return false
                onUrlChanged(url)
                return false
            }
        }
    }
}
