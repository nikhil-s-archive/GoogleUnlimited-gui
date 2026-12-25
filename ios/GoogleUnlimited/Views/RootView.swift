import PhotosUI
import SwiftUI

private enum MainTab: Int, CaseIterable {
    case photos, collections, updates

    var label: String {
        switch self {
        case .photos: return "Photos"
        case .collections: return "Collections"
        case .updates: return "Updates"
        }
    }

    func icon(selected: Bool) -> String {
        switch self {
        case .photos: return selected ? "photo.on.rectangle.fill" : "photo.on.rectangle"
        case .collections: return selected ? "rectangle.stack.fill" : "rectangle.stack"
        case .updates: return selected ? "bell.fill" : "bell"
        }
    }
}

private enum OverlayRoute: Identifiable {
    case login(returnToAccounts: Bool)
    case manageAlbums
    case accounts
    case settings
    case collectionDetail(filter: CollectionFilter, title: String)
    case lightbox(items: [GalleryItem], initialIndex: Int)

    var id: String {
        switch self {
        case .login(let ret): return "login_\(ret)"
        case .manageAlbums: return "albums"
        case .accounts: return "accounts"
        case .settings: return "settings"
        case .collectionDetail(_, let title): return "col_\(title)"
        case .lightbox(_, let idx): return "lightbox_\(idx)"
        }
    }
}

struct RootView: View {
    @ObservedObject var manager: BackupManager

    @State private var activeTab: MainTab = .photos
    @State private var overlay: OverlayRoute? = nil
    @State private var searchActive = false
    @State private var showAccountSheet = false
    @State private var setupLoginOpen = false
    @State private var sheetPickerItems: [PhotosPickerItem] = []
    @State private var showSheetPicker = false

    var body: some View {
        ZStack(alignment: .bottom) {
            if !manager.settings.setupCompleted {
                if setupLoginOpen {
                    GoogleLoginView(
                        title: "Sign in to set up",
                        onBack: { setupLoginOpen = false },
                        onTokenCaptured: { token, emailHint in
                            manager.connectWithOAuthToken(token, emailHint: emailHint) {
                                setupLoginOpen = false
                            }
                        }
                    )
                } else {
                    SetupOnboardingView(
                        activeAccount: manager.activeAccount,
                        backupAllMedia: manager.settings.backupAllMedia,
                        wifiOnly: manager.settings.wifiOnly,
                        selectedAlbums: manager.settings.selectedAlbums,
                        deviceAlbums: manager.deviceAlbums,
                        hasMediaPermission: manager.hasMediaPermission,
                        onRequestPermission: { Task { await manager.requestMediaPermission() } },
                        onOpenLogin: { setupLoginOpen = true },
                        onToggleBackupAllMedia: { enabled in
                            var s = manager.settings; s.backupAllMedia = enabled; manager.updateSettings(s)
                        },
                        onToggleWifiOnly: { wifi in
                            var s = manager.settings; s.wifiOnly = wifi; manager.updateSettings(s)
                        },
                        onToggleAlbum: { manager.toggleAlbum($0) },
                        onFinish: { manager.completeSetup() }
                    )
                }
            } else {
                mainShell
            }

            // Toast notification banner
            if let toast = manager.toastMessage {
                Text(toast.text)
                    .font(.system(size: 13, weight: .medium))
                    .foregroundColor(toast.isError ? GPTheme.accentRed : GPTheme.textNavActive)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 10)
                    .background(toast.isError ? GPTheme.accentRedBg : GPTheme.bgNavActive)
                    .clipShape(Capsule())
                    .shadow(color: .black.opacity(0.4), radius: 8, y: 3)
                    .padding(.horizontal, 16)
                    .padding(.bottom, manager.settings.setupCompleted ? 78 : 28)
                    .transition(.move(edge: .bottom).combined(with: .opacity))
                    .task(id: toast.id) {
                        try? await Task.sleep(nanoseconds: 2_800_000_000)
                        if manager.toastMessage?.id == toast.id {
                            manager.toastMessage = nil
                        }
                    }
            }
        }
        .background(GPTheme.bgChrome.ignoresSafeArea())
        .animation(.easeInOut(duration: 0.2), value: manager.toastMessage?.id)
        .fullScreenCover(item: $overlay) { route in
            overlayView(route)
        }
        .sheet(isPresented: $showAccountSheet) {
            AccountMenuSheet(
                activeAccount: manager.activeAccount,
                stats: manager.stats,
                enabledAlbumCount: manager.settings.enabledAlbums().count,
                isBackupRunning: manager.isBackupRunning,
                onDismiss: { showAccountSheet = false },
                onSignIn: {
                    manager.accountMessage = nil
                    overlay = .login(returnToAccounts: false)
                },
                onManageAccounts: {
                    manager.refreshAccounts()
                    overlay = .accounts
                },
                onManageAlbums: { overlay = .manageAlbums },
                onOpenSettings: { overlay = .settings },
                onBackupNow: { manager.toggleBackup() },
                onPickAndUpload: { showSheetPicker = true }
            )
            .presentationDetents([.large])
            .presentationDragIndicator(.visible)
        }
        .photosPicker(
            isPresented: $showSheetPicker,
            selection: $sheetPickerItems,
            maxSelectionCount: 200,
            matching: .any(of: [.images, .videos])
        )
        .onChange(of: sheetPickerItems) { picked in
            guard !picked.isEmpty else { return }
            manager.uploadPickedItems(picked)
            sheetPickerItems = []
        }
    }

    private var mainShell: some View {
        VStack(spacing: 0) {
            GooglePhotosTopBar(
                searchActive: $searchActive,
                searchQuery: manager.searchQuery,
                isBackupRunning: manager.isBackupRunning,
                activeAccount: manager.activeAccount,
                onSearchQueryChange: { q in
                    manager.setSearchQuery(q)
                    if activeTab != .photos { activeTab = .photos }
                },
                onAddAlbumClick: { overlay = .manageAlbums },
                onBackupClick: { manager.toggleBackup() },
                onAvatarClick: { showAccountSheet = true }
            )

            Group {
                switch activeTab {
                case .photos:
                    PhotosView(
                        groups: manager.galleryGroups,
                        allItems: manager.galleryItems,
                        gridColumns: manager.gridColumns,
                        activeUpload: manager.activeUpload,
                        autoBackupEnabled: manager.settings.autoStartWatch,
                        statusFilter: manager.statusFilter,
                        sortOrder: manager.sortOrder,
                        selectedPaths: manager.selectedPaths,
                        isScanning: manager.isScanningLocal,
                        onGridColumnsChange: manager.setGridColumns,
                        onStatusFilterChange: manager.setStatusFilter,
                        onSortOrderChange: manager.setSortOrder,
                        onToggleAutoBackup: manager.setAutoBackupEnabled,
                        onItemClick: { idx in overlay = .lightbox(items: manager.galleryItems, initialIndex: idx) },
                        onToggleSelectItem: manager.toggleItemSelection,
                        onToggleSelectGroup: manager.toggleGroupSelection,
                        onSelectAll: manager.selectAllItems,
                        onSelectNotBackedUp: manager.selectNotBackedUp,
                        onClearSelection: manager.clearSelection,
                        onUploadSelected: { album in manager.uploadSelectedItems(sourceItems: manager.galleryItems, albumOverride: album) },
                        onSkipSelected: manager.skipSelectedItems,
                        onUnskipSelected: manager.unskipSelectedItems,
                        onPickedItems: { items in manager.uploadPickedItems(items) },
                        onSkipCurrentUpload: manager.skipCurrentUpload,
                        onCancelActiveUpload: manager.toggleBackup,
                        onShowMessage: { manager.showToast($0) }
                    )
                case .collections:
                    CollectionsView(
                        selectedAlbums: manager.settings.selectedAlbums,
                        albumStats: manager.albumStats,
                        screenshotsCount: manager.itemsForFilter(.screenshots).count,
                        videosCount: manager.itemsForFilter(.videos).count,
                        rawAndGifsCount: manager.itemsForFilter(.rawAndGifs).count,
                        recentCount: manager.itemsForFilter(.recentlyAdded).count,
                        onOpenCollection: { filter, title in
                            overlay = .collectionDetail(filter: filter, title: title)
                        },
                        onManageAlbums: { overlay = .manageAlbums },
                        onManageAccounts: {
                            manager.refreshAccounts()
                            overlay = .accounts
                        },
                        onOpenSettings: { overlay = .settings }
                    )
                case .updates:
                    UpdatesView(
                        stats: manager.stats,
                        enabledAlbumCount: manager.settings.backupAllMedia
                            ? max(1, manager.deviceAlbums.count)
                            : manager.settings.enabledAlbums().count,
                        statusText: manager.backupStatusText,
                        session: manager.sessionCounts,
                        activeUpload: manager.activeUpload,
                        retries: manager.retries,
                        logs: manager.logs,
                        logFilter: manager.logFilter,
                        onScanAndSync: { manager.startBackupNow(force: false) },
                        onForceRescan: { manager.startBackupNow(force: true) },
                        onRetryPending: { manager.startBackupNow(force: false, retriesOnly: true) },
                        onClearRetries: manager.clearRetryQueue,
                        onRefresh: manager.refreshAll,
                        onLogFilterChange: manager.setLogFilter,
                        onClearLogs: manager.clearLogs,
                        onSkipCurrentUpload: manager.skipCurrentUpload,
                        onCancelActiveUpload: manager.toggleBackup
                    )
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)

            // Bottom Navigation Bar matching Google Photos
            HStack(spacing: 0) {
                ForEach(MainTab.allCases, id: \.self) { tab in
                    let selected = activeTab == tab
                    Button {
                        activeTab = tab
                    } label: {
                        VStack(spacing: 4) {
                            ZStack(alignment: .topTrailing) {
                                Image(systemName: tab.icon(selected: selected))
                                    .font(.system(size: 18))
                                    .foregroundColor(selected ? GPTheme.textNavActive : GPTheme.textSecondary)
                                    .frame(width: 56, height: 30)
                                    .background(selected ? GPTheme.bgNavActive : Color.clear)
                                    .clipShape(Capsule())

                                if tab == .updates && manager.stats.pendingRetries > 0 {
                                    Text("\(manager.stats.pendingRetries)")
                                        .font(.system(size: 9.5, weight: .bold))
                                        .foregroundColor(.white)
                                        .padding(.horizontal, 5)
                                        .padding(.vertical, 1)
                                        .background(GPTheme.accentRed)
                                        .clipShape(Capsule())
                                        .offset(x: -6, y: -2)
                                }
                            }
                            Text(tab.label)
                                .font(.system(size: 11.5, weight: selected ? .semibold : .regular))
                                .foregroundColor(selected ? GPTheme.textNavActive : GPTheme.textSecondary)
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 8)
                    }
                    .buttonStyle(.plain)
                }
            }
            .background(GPTheme.bgChrome)
        }
    }

    @ViewBuilder
    private func overlayView(_ route: OverlayRoute) -> some View {
        switch route {
        case .login(let returnToAccounts):
            GoogleLoginView(
                onBack: { overlay = returnToAccounts ? .accounts : nil },
                onTokenCaptured: { token, emailHint in
                    manager.connectWithOAuthToken(token, emailHint: emailHint) {
                        overlay = returnToAccounts ? .accounts : nil
                    }
                }
            )
        case .manageAlbums:
            ManageAlbumsView(
                selectedAlbums: manager.settings.selectedAlbums,
                albumStats: manager.albumStats,
                deviceAlbums: manager.deviceAlbums,
                hasMediaPermission: manager.hasMediaPermission,
                onBack: { overlay = nil },
                onRequestPermission: { Task { await manager.requestMediaPermission() } },
                onToggleAlbum: manager.toggleAlbum,
                onToggleEnabled: manager.toggleAlbumEnabled,
                onUpdateTargetAlbum: manager.updateAlbumTargetName,
                onRemoveAlbum: manager.removeAlbum
            )
        case .accounts:
            AccountsView(
                accounts: manager.accounts,
                engineSummary: manager.engineSummary,
                accountMessage: manager.accountMessage,
                onBack: { overlay = nil },
                onOpenInAppLogin: {
                    manager.accountMessage = nil
                    overlay = .login(returnToAccounts: true)
                },
                onSetActive: manager.setActiveAccount,
                onRemoveAccount: manager.removeAccount
            )
        case .settings:
            SettingsView(
                settings: manager.settings,
                engineSummary: manager.engineSummary,
                onBack: { overlay = nil },
                onUpdateSettings: manager.updateSettings
            )
        case .collectionDetail(let filter, let title):
            let detailItems = manager.itemsForFilter(filter, query: manager.searchQuery)
            let detailGroups = manager.groupsForFilter(filter, query: manager.searchQuery)
            VStack(spacing: 0) {
                HStack(spacing: 12) {
                    Button {
                        manager.clearSelection()
                        overlay = nil
                    } label: {
                        Image(systemName: "chevron.left")
                            .font(.system(size: 19, weight: .semibold))
                            .foregroundColor(GPTheme.textPrimary)
                    }
                    Text(title)
                        .font(.system(size: 18, weight: .semibold))
                        .foregroundColor(GPTheme.textPrimary)
                    Spacer()
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 12)
                .background(GPTheme.bgChrome)

                PhotosView(
                    title: title,
                    groups: detailGroups,
                    allItems: detailItems,
                    gridColumns: manager.gridColumns,
                    activeUpload: manager.activeUpload,
                    autoBackupEnabled: manager.settings.autoStartWatch,
                    statusFilter: manager.statusFilter,
                    sortOrder: manager.sortOrder,
                    selectedPaths: manager.selectedPaths,
                    isScanning: manager.isScanningLocal,
                    onGridColumnsChange: manager.setGridColumns,
                    onStatusFilterChange: manager.setStatusFilter,
                    onSortOrderChange: manager.setSortOrder,
                    onToggleAutoBackup: manager.setAutoBackupEnabled,
                    onItemClick: { idx in overlay = .lightbox(items: detailItems, initialIndex: idx) },
                    onToggleSelectItem: manager.toggleItemSelection,
                    onToggleSelectGroup: manager.toggleGroupSelection,
                    onSelectAll: manager.selectAllItems,
                    onSelectNotBackedUp: manager.selectNotBackedUp,
                    onClearSelection: manager.clearSelection,
                    onUploadSelected: { album in manager.uploadSelectedItems(sourceItems: detailItems, albumOverride: album) },
                    onSkipSelected: manager.skipSelectedItems,
                    onUnskipSelected: manager.unskipSelectedItems,
                    onPickedItems: { items in manager.uploadPickedItems(items) },
                    onSkipCurrentUpload: manager.skipCurrentUpload,
                    onCancelActiveUpload: manager.toggleBackup,
                    onShowMessage: { manager.showToast($0) }
                )
            }
            .background(GPTheme.bgChrome.ignoresSafeArea())
        case .lightbox(let items, let initialIndex):
            LightboxView(
                items: items,
                initialIndex: initialIndex,
                skippedPaths: manager.skippedPaths,
                onBack: { overlay = nil },
                onUploadItem: { item, album in manager.uploadSingleItem(item, albumOverride: album) },
                onToggleSkipItem: manager.toggleSkipItem,
                onShowMessage: { manager.showToast($0) }
            )
        }
    }
}
