package com.googleunlimited.app.ui.navigation

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.outlined.Collections
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.googleunlimited.app.data.CollectionFilter
import com.googleunlimited.app.data.MediaConstants
import com.googleunlimited.app.model.GalleryItem
import com.googleunlimited.app.ui.components.AccountMenuBottomSheet
import com.googleunlimited.app.ui.components.GooglePhotosTopBar
import com.googleunlimited.app.ui.screens.AccountsScreen
import com.googleunlimited.app.ui.screens.CollectionsScreen
import com.googleunlimited.app.ui.screens.GoogleLoginScreen
import com.googleunlimited.app.ui.screens.LightboxScreen
import com.googleunlimited.app.ui.screens.ManageFoldersScreen
import com.googleunlimited.app.ui.screens.PhotosScreen
import com.googleunlimited.app.ui.screens.SettingsScreen
import com.googleunlimited.app.ui.screens.SetupOnboardingScreen
import com.googleunlimited.app.ui.screens.UpdatesScreen
import com.googleunlimited.app.ui.theme.AccentRed
import com.googleunlimited.app.ui.theme.AccentRedBg
import com.googleunlimited.app.ui.theme.BgChrome
import com.googleunlimited.app.ui.theme.BgNavActive
import com.googleunlimited.app.ui.theme.TextNavActive
import com.googleunlimited.app.ui.theme.TextPrimary
import com.googleunlimited.app.ui.theme.TextSecondary
import com.googleunlimited.app.ui.viewmodel.MainViewModel

private enum class MainTab(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    PHOTOS("Photos", Icons.Filled.PhotoLibrary, Icons.Outlined.PhotoLibrary),
    COLLECTIONS("Collections", Icons.Filled.Collections, Icons.Outlined.Collections),
    UPDATES("Updates", Icons.Filled.Notifications, Icons.Outlined.Notifications)
}

private sealed interface OverlayRoute {
    data object None : OverlayRoute
    data object InAppLogin : OverlayRoute
    data object ManageFolders : OverlayRoute
    data object Accounts : OverlayRoute
    data object Settings : OverlayRoute
    data class CollectionDetail(val filter: CollectionFilter, val title: String) : OverlayRoute
    data class Lightbox(val items: List<GalleryItem>, val initialIndex: Int) : OverlayRoute
}

/**
 * Root navigation matching Google Photos Android app:
 *   - First-run: SetupOnboardingScreen (Welcome -> In-App Login -> Pick Folders)
 *   - Main shell: Top Bar + Rounded Dark Surface + Bottom Navigation Bar (Photos | Collections | Updates)
 *   - Full-screen overlays: In-App Google Login, Collection Detail, Lightbox, Folders, Accounts, Settings
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GooglePhotosAppRoot(viewModel: MainViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    var activeTab by remember { mutableStateOf(MainTab.PHOTOS) }
    var overlay by remember { mutableStateOf<OverlayRoute>(OverlayRoute.None) }
    var searchActive by remember { mutableStateOf(false) }
    var showAccountSheet by remember { mutableStateOf(false) }
    var setupLoginOpen by remember { mutableStateOf(false) }
    var loginReturnOverlay by remember { mutableStateOf<OverlayRoute>(OverlayRoute.None) }

    val mediaPermissions = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.POST_NOTIFICATIONS
            )
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    fun checkMediaPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
    }

    LaunchedEffect(Unit) {
        viewModel.onPermissionStatusChanged(checkMediaPermission())
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.onPermissionStatusChanged(checkMediaPermission())
    }

    val safFolderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            val doc = DocumentFile.fromTreeUri(context, uri)
            val name = doc?.name ?: MediaConstants.shortFolderName(uri.toString())
            viewModel.addFolderFromSafUri(uri, name)
        }
    }

    val mediaPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            viewModel.uploadPickedUris(uris)
        }
    }

    val launchMediaPicker = {
        mediaPickerLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
        )
    }

    LaunchedEffect(state.toastMessage) {
        val toast = state.toastMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(toast.second)
        viewModel.consumeToast()
    }

    // First-run setup flow
    if (!state.settings.setupCompleted) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(BgChrome)
                .safeDrawingPadding()
        ) {
            if (setupLoginOpen) {
                GoogleLoginScreen(
                    title = "Sign in to set up",
                    onBack = { setupLoginOpen = false },
                    onTokenCaptured = { token, emailHint ->
                        viewModel.connectWithOAuthToken(token, emailHint) {
                            setupLoginOpen = false
                        }
                    }
                )
            } else {
                SetupOnboardingScreen(
                    activeAccount = state.activeAccount,
                    backupAllMedia = state.settings.backupAllMedia,
                    wifiOnly = state.settings.wifiOnly,
                    selectedFolders = state.settings.selectedFolders,
                    deviceBuckets = state.deviceBuckets,
                    hasMediaPermission = state.hasMediaPermission,
                    onRequestMediaPermission = { permLauncher.launch(mediaPermissions) },
                    onOpenInAppLogin = { setupLoginOpen = true },
                    onToggleBackupAllMedia = { enabled ->
                        viewModel.updateSettings(state.settings.copy(backupAllMedia = enabled))
                    },
                    onToggleWifiOnly = { wifi ->
                        viewModel.updateSettings(state.settings.copy(wifiOnly = wifi))
                    },
                    onToggleBucket = { bucket ->
                        val exists = state.settings.selectedFolders.any { it.path == bucket.path }
                        if (exists) viewModel.removeFolder(bucket.path) else viewModel.addFolderFromBucket(bucket)
                    },
                    onPickSafFolder = { safFolderLauncher.launch(null) },
                    onFinishSetup = { viewModel.completeSetup() }
                )
            }
        }
        return
    }

    // Full-screen overlay routes (outside bottom nav)
    when (val current = overlay) {
        OverlayRoute.InAppLogin -> {
            Box(Modifier.fillMaxSize().background(BgChrome).safeDrawingPadding()) {
                GoogleLoginScreen(
                    onBack = { overlay = loginReturnOverlay },
                    onTokenCaptured = { token, emailHint ->
                        viewModel.connectWithOAuthToken(token, emailHint) {
                            overlay = loginReturnOverlay
                        }
                    }
                )
            }
            return
        }

        OverlayRoute.ManageFolders -> {
            Box(Modifier.fillMaxSize().background(BgChrome).safeDrawingPadding()) {
                ManageFoldersScreen(
                    selectedFolders = state.settings.selectedFolders,
                    folderStats = state.folderStats,
                    deviceBuckets = state.deviceBuckets,
                    hasMediaPermission = state.hasMediaPermission,
                    onBack = { overlay = OverlayRoute.None },
                    onRequestPermission = { permLauncher.launch(mediaPermissions) },
                    onPickSafFolder = { safFolderLauncher.launch(null) },
                    onAddBucket = viewModel::addFolderFromBucket,
                    onToggleEnabled = viewModel::toggleFolderEnabled,
                    onUpdateAlbum = viewModel::updateFolderAlbum,
                    onRemoveFolder = viewModel::removeFolder
                )
            }
            return
        }

        OverlayRoute.Accounts -> {
            Box(Modifier.fillMaxSize().background(BgChrome).safeDrawingPadding()) {
                AccountsScreen(
                    accounts = state.accounts,
                    engineSummary = state.engineSummary,
                    accountMessage = state.accountMessage,
                    onBack = { overlay = OverlayRoute.None },
                    onOpenInAppLogin = {
                        viewModel.clearAccountMessage()
                        loginReturnOverlay = OverlayRoute.Accounts
                        overlay = OverlayRoute.InAppLogin
                    },
                    onSetActive = viewModel::setActiveAccount,
                    onRemoveAccount = viewModel::removeAccount
                )
            }
            return
        }

        OverlayRoute.Settings -> {
            Box(Modifier.fillMaxSize().background(BgChrome).safeDrawingPadding()) {
                SettingsScreen(
                    settings = state.settings,
                    engineSummary = state.engineSummary,
                    onBack = { overlay = OverlayRoute.None },
                    onUpdateSettings = viewModel::updateSettings
                )
            }
            return
        }

        is OverlayRoute.CollectionDetail -> {
            val detailItems = viewModel.itemsForFilter(current.filter, state.searchQuery)
            val detailGroups = viewModel.groupsForFilter(current.filter, state.searchQuery)
            Column(Modifier.fillMaxSize().background(BgChrome).safeDrawingPadding()) {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = BgChrome),
                    navigationIcon = {
                        IconButton(onClick = {
                            viewModel.clearSelection()
                            overlay = OverlayRoute.None
                        }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = TextPrimary)
                        }
                    },
                    title = { Text(current.title, color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold) }
                )
                PhotosScreen(
                    title = current.title,
                    groups = detailGroups,
                    allItems = detailItems,
                    gridColumns = state.gridColumns,
                    activeUpload = state.activeUpload,
                    autoBackupEnabled = state.settings.autoStartWatch,
                    statusFilter = state.statusFilter,
                    sortOrder = state.sortOrder,
                    selectedPaths = state.selectedPaths,
                    isScanning = state.isScanningLocal,
                    onGridColumnsChange = viewModel::setGridColumns,
                    onStatusFilterChange = viewModel::setStatusFilter,
                    onSortOrderChange = viewModel::setSortOrder,
                    onToggleAutoBackup = viewModel::setAutoBackupEnabled,
                    onItemClick = { idx -> overlay = OverlayRoute.Lightbox(detailItems, idx) },
                    onToggleSelectItem = viewModel::toggleItemSelection,
                    onToggleSelectGroup = viewModel::toggleGroupSelection,
                    onSelectAll = viewModel::selectAllItems,
                    onSelectNotBackedUp = viewModel::selectNotBackedUp,
                    onClearSelection = viewModel::clearSelection,
                    onUploadSelected = { album -> viewModel.uploadSelectedItems(detailItems, album) },
                    onSkipSelected = viewModel::skipSelectedItems,
                    onUnskipSelected = viewModel::unskipSelectedItems,
                    onPickAndUploadClick = launchMediaPicker,
                    onSkipCurrentUpload = viewModel::skipCurrentUpload,
                    onCancelActiveUpload = viewModel::toggleBackup,
                    onShowMessage = { viewModel.showToast(it) },
                    modifier = Modifier.weight(1f)
                )
            }
            return
        }

        is OverlayRoute.Lightbox -> {
            Box(Modifier.fillMaxSize().background(BgChrome).safeDrawingPadding()) {
                LightboxScreen(
                    items = current.items,
                    initialIndex = current.initialIndex,
                    skippedPaths = state.skippedPaths,
                    onBack = { overlay = OverlayRoute.None },
                    onUploadItem = { item, album -> viewModel.uploadSingleItem(item, album) },
                    onToggleSkipItem = viewModel::toggleSkipItem,
                    onShowMessage = { viewModel.showToast(it) }
                )
            }
            return
        }

        OverlayRoute.None -> Unit
    }

    // Main Google Photos Android shell (TopBar + Content + Bottom NavigationBar)
    val screenshotsCount = remember(state.uploads, state.localFiles) {
        viewModel.itemsForFilter(CollectionFilter.Screenshots).size
    }
    val videosCount = remember(state.uploads, state.localFiles) {
        viewModel.itemsForFilter(CollectionFilter.Videos).size
    }
    val rawAndGifsCount = remember(state.uploads, state.localFiles) {
        viewModel.itemsForFilter(CollectionFilter.RawAndGifs).size
    }
    val recentCount = remember(state.uploads, state.localFiles) {
        viewModel.itemsForFilter(CollectionFilter.RecentlyAdded).size
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .background(BgChrome)
            .safeDrawingPadding(),
        containerColor = BgChrome,
        snackbarHost = {
            SnackbarHost(snackbarHostState) { data ->
                val isErr = state.toastMessage?.first == true
                Snackbar(
                    snackbarData = data,
                    containerColor = if (isErr) AccentRedBg else BgNavActive,
                    contentColor = if (isErr) AccentRed else TextNavActive,
                    shape = RoundedCornerShape(20.dp)
                )
            }
        },
        topBar = {
            GooglePhotosTopBar(
                searchActive = searchActive,
                searchQuery = state.searchQuery,
                isBackupRunning = state.isBackupRunning,
                activeAccount = state.activeAccount,
                onSearchToggle = {
                    searchActive = !searchActive
                    if (!searchActive) viewModel.setSearchQuery("")
                },
                onSearchQueryChange = {
                    viewModel.setSearchQuery(it)
                    if (activeTab != MainTab.PHOTOS) activeTab = MainTab.PHOTOS
                },
                onAddFolderClick = { overlay = OverlayRoute.ManageFolders },
                onBackupClick = viewModel::toggleBackup,
                onAvatarClick = { showAccountSheet = true }
            )
        },
        bottomBar = {
            NavigationBar(
                containerColor = BgChrome,
                contentColor = TextPrimary,
                tonalElevation = 0.dp
            ) {
                for (tab in MainTab.entries) {
                    val selected = tab == activeTab
                    NavigationBarItem(
                        selected = selected,
                        onClick = { activeTab = tab },
                        icon = {
                            if (tab == MainTab.UPDATES && state.stats.pendingRetries > 0L) {
                                BadgedBox(
                                    badge = {
                                        Badge(containerColor = AccentRed) {
                                            Text(state.stats.pendingRetries.toString(), fontSize = 10.sp)
                                        }
                                    }
                                ) {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label
                                    )
                                }
                            } else {
                                Icon(
                                    imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                    contentDescription = tab.label
                                )
                            }
                        },
                        label = {
                            Text(
                                text = tab.label,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                            )
                        },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = TextNavActive,
                            selectedTextColor = TextNavActive,
                            indicatorColor = BgNavActive,
                            unselectedIconColor = TextSecondary,
                            unselectedTextColor = TextSecondary
                        )
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (activeTab) {
                MainTab.PHOTOS -> {
                    PhotosScreen(
                        groups = state.galleryGroups,
                        allItems = state.galleryItems,
                        gridColumns = state.gridColumns,
                        activeUpload = state.activeUpload,
                        autoBackupEnabled = state.settings.autoStartWatch,
                        statusFilter = state.statusFilter,
                        sortOrder = state.sortOrder,
                        selectedPaths = state.selectedPaths,
                        isScanning = state.isScanningLocal,
                        onGridColumnsChange = viewModel::setGridColumns,
                        onStatusFilterChange = viewModel::setStatusFilter,
                        onSortOrderChange = viewModel::setSortOrder,
                        onToggleAutoBackup = viewModel::setAutoBackupEnabled,
                        onItemClick = { idx -> overlay = OverlayRoute.Lightbox(state.galleryItems, idx) },
                        onToggleSelectItem = viewModel::toggleItemSelection,
                        onToggleSelectGroup = viewModel::toggleGroupSelection,
                        onSelectAll = viewModel::selectAllItems,
                        onSelectNotBackedUp = viewModel::selectNotBackedUp,
                        onClearSelection = viewModel::clearSelection,
                        onUploadSelected = { album -> viewModel.uploadSelectedItems(state.galleryItems, album) },
                        onSkipSelected = viewModel::skipSelectedItems,
                        onUnskipSelected = viewModel::unskipSelectedItems,
                        onPickAndUploadClick = launchMediaPicker,
                        onSkipCurrentUpload = viewModel::skipCurrentUpload,
                        onCancelActiveUpload = viewModel::toggleBackup,
                        onShowMessage = { viewModel.showToast(it) }
                    )
                }

                MainTab.COLLECTIONS -> {
                    CollectionsScreen(
                        selectedFolders = state.settings.selectedFolders,
                        folderStats = state.folderStats,
                        screenshotsCount = screenshotsCount,
                        videosCount = videosCount,
                        rawAndGifsCount = rawAndGifsCount,
                        recentCount = recentCount,
                        onOpenCollection = { filter, title ->
                            overlay = OverlayRoute.CollectionDetail(filter, title)
                        },
                        onManageFolders = { overlay = OverlayRoute.ManageFolders },
                        onManageAccounts = {
                            viewModel.refreshAccounts()
                            overlay = OverlayRoute.Accounts
                        },
                        onOpenSettings = { overlay = OverlayRoute.Settings },
                        onAddFolderClick = { overlay = OverlayRoute.ManageFolders }
                    )
                }

                MainTab.UPDATES -> {
                    UpdatesScreen(
                        stats = state.stats,
                        enabledFolderCount = if (state.settings.backupAllMedia) {
                            state.deviceBuckets.size.coerceAtLeast(1)
                        } else {
                            state.settings.enabledFolders().size
                        },
                        statusText = state.backupStatusText,
                        session = state.sessionCounts,
                        activeUpload = state.activeUpload,
                        retries = state.retries,
                        logs = state.logs,
                        logFilter = state.logFilter,
                        onScanAndSync = { viewModel.startBackupNow(force = false) },
                        onForceRescan = { viewModel.startBackupNow(force = true) },
                        onRetryPending = { viewModel.startBackupNow(force = false, retriesOnly = true) },
                        onClearRetries = viewModel::clearRetryQueue,
                        onRefresh = viewModel::refreshAll,
                        onLogFilterChange = viewModel::setLogFilter,
                        onClearLogs = viewModel::clearLogs,
                        onSkipCurrentUpload = viewModel::skipCurrentUpload,
                        onCancelActiveUpload = viewModel::toggleBackup
                    )
                }
            }
        }
    }

    if (showAccountSheet) {
        AccountMenuBottomSheet(
            activeAccount = state.activeAccount,
            stats = state.stats,
            enabledFolderCount = state.settings.enabledFolders().size,
            isBackupRunning = state.isBackupRunning,
            onDismiss = { showAccountSheet = false },
            onSignInClick = {
                viewModel.clearAccountMessage()
                loginReturnOverlay = OverlayRoute.None
                overlay = OverlayRoute.InAppLogin
            },
            onManageAccounts = {
                viewModel.refreshAccounts()
                overlay = OverlayRoute.Accounts
            },
            onManageFolders = { overlay = OverlayRoute.ManageFolders },
            onOpenSettings = { overlay = OverlayRoute.Settings },
            onBackupNow = viewModel::toggleBackup,
            onPickAndUpload = launchMediaPicker,
            onOpenGooglePhotosWeb = {
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://photos.google.com/")))
                }
            }
        )
    }
}
