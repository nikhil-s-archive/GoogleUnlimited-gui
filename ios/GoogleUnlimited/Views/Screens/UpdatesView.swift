import SwiftUI

struct UpdatesView: View {
    let stats: DbStats
    let enabledAlbumCount: Int
    let statusText: String
    let session: SessionCounts
    let activeUpload: ActiveUploadInfo?
    let retries: [RetryRecord]
    let logs: [LogRecord]
    let logFilter: LogFilter
    let onScanAndSync: () -> Void
    let onForceRescan: () -> Void
    let onRetryPending: () -> Void
    let onClearRetries: () -> Void
    let onRefresh: () -> Void
    let onLogFilterChange: (LogFilter) -> Void
    let onClearLogs: () -> Void
    let onSkipCurrentUpload: () -> Void
    let onCancelActiveUpload: () -> Void

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Updates")
                            .font(.system(size: 22, weight: .semibold))
                            .foregroundColor(GPTheme.textPrimary)
                        Text("\(statusText) • Session: \(session.uploaded) up, \(session.skipped) skip, \(session.failed) fail")
                            .font(.system(size: 12))
                            .foregroundColor(GPTheme.textMuted)
                    }
                    Spacer()
                    Button(action: onRefresh) {
                        Image(systemName: "arrow.clockwise")
                            .foregroundColor(GPTheme.textSecondary)
                    }
                }

                if let activeUpload {
                    ActiveUploadBanner(
                        info: activeUpload,
                        onSkip: onSkipCurrentUpload,
                        onCancel: onCancelActiveUpload
                    )
                }

                LazyVGrid(columns: [GridItem(.flexible(), spacing: 8), GridItem(.flexible(), spacing: 8)], spacing: 8) {
                    StatCard(label: "Backed up", value: "\(stats.totalUploads)", valueColor: GPTheme.accentBlue)
                    StatCard(label: "Total size", value: MediaConstants.formatBytes(stats.totalBytes), valueColor: GPTheme.accentGreen)
                    StatCard(label: "Sources", value: "\(enabledAlbumCount)", valueColor: GPTheme.textPrimary)
                    StatCard(label: "Pending retries", value: "\(stats.pendingRetries)", valueColor: stats.pendingRetries > 0 ? GPTheme.accentAmber : GPTheme.textMuted)
                }

                HStack(spacing: 8) {
                    actionButton("Scan & sync", primary: true, action: onScanAndSync)
                    actionButton("Force rescan", primary: false, action: onForceRescan)
                    if !retries.isEmpty {
                        actionButton("Retry (\(retries.count))", primary: false, action: onRetryPending)
                    }
                }

                if !retries.isEmpty {
                    VStack(alignment: .leading, spacing: 6) {
                        HStack {
                            Text("Pending retry queue (\(retries.count))")
                                .font(.system(size: 14, weight: .semibold))
                                .foregroundColor(GPTheme.accentAmber)
                            Spacer()
                            Button("Clear", action: onClearRetries)
                                .font(.system(size: 12.5))
                                .foregroundColor(GPTheme.accentRed)
                        }
                        ForEach(retries.prefix(5)) { r in
                            Text("• \(r.path)  (attempt \(r.attempts)/3)")
                                .font(.system(size: 11.5))
                                .foregroundColor(GPTheme.textSecondary)
                                .lineLimit(1)
                        }
                    }
                    .padding(12)
                    .background(GPTheme.bgCard)
                    .clipShape(RoundedRectangle(cornerRadius: 14))
                    .overlay(RoundedRectangle(cornerRadius: 14).stroke(GPTheme.borderSubtle, lineWidth: 1))
                }

                HStack {
                    Text("Activity log")
                        .font(.system(size: 15.5, weight: .semibold))
                        .foregroundColor(GPTheme.textPrimary)
                    Spacer()
                    Button("Clear logs", action: onClearLogs)
                        .font(.system(size: 12.5))
                        .foregroundColor(GPTheme.textMuted)
                }
                .padding(.top, 4)

                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 6) {
                        ForEach(LogFilter.allCases) { f in
                            let selected = f == logFilter
                            Button { onLogFilterChange(f) } label: {
                                Text(f.label)
                                    .font(.system(size: 12, weight: selected ? .semibold : .regular))
                                    .foregroundColor(selected ? GPTheme.textNavActive : GPTheme.textSecondary)
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 6)
                                    .background(selected ? GPTheme.bgNavActive : GPTheme.bgCard)
                                    .clipShape(Capsule())
                                    .overlay(Capsule().stroke(selected ? GPTheme.accentBlue.opacity(0.6) : GPTheme.borderSubtle, lineWidth: 1))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }

                if logs.isEmpty {
                    Text("No activity logs yet.")
                        .font(.system(size: 13))
                        .foregroundColor(GPTheme.textMuted)
                        .padding(.vertical, 16)
                } else {
                    LazyVStack(spacing: 6) {
                        ForEach(logs) { log in
                            VStack(alignment: .leading, spacing: 3) {
                                HStack(spacing: 8) {
                                    Text("[\(log.level)]")
                                        .font(.system(size: 11, weight: .bold))
                                        .foregroundColor(levelColor(log.level))
                                    Text(log.timestamp)
                                        .font(.system(size: 11))
                                        .foregroundColor(GPTheme.textMuted)
                                }
                                Text(log.message)
                                    .font(.system(size: 12.5))
                                    .foregroundColor(GPTheme.textPrimary)
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(10)
                            .background(GPTheme.bgCard)
                            .clipShape(RoundedRectangle(cornerRadius: 10))
                        }
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            .padding(.bottom, 24)
        }
        .background(GPTheme.bgSurface)
    }

    private func actionButton(_ label: String, primary: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(label)
                .font(.system(size: 12.5, weight: .semibold))
                .foregroundColor(primary ? .white : GPTheme.textPrimary)
                .padding(.horizontal, 14)
                .padding(.vertical, 9)
                .background(primary ? GPTheme.accentBlueSolid : GPTheme.bgControl)
                .clipShape(Capsule())
        }
        .buttonStyle(.plain)
    }

    private func levelColor(_ level: String) -> Color {
        switch level {
        case "OK": return GPTheme.accentGreen
        case "WARN": return GPTheme.accentAmber
        case "ERROR": return GPTheme.accentRed
        default: return GPTheme.accentBlue
        }
    }
}
