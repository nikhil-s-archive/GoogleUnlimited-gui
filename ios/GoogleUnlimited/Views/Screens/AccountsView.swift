import SwiftUI

struct AccountsView: View {
    let accounts: [AccountInfo]
    let engineSummary: String
    let accountMessage: (Bool, String)?
    let onBack: () -> Void
    let onOpenInAppLogin: () -> Void
    let onSetActive: (String) -> Void
    let onRemoveAccount: (String) -> Void

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 12) {
                Button(action: onBack) {
                    Image(systemName: "chevron.left")
                        .font(.system(size: 19, weight: .semibold))
                        .foregroundColor(GPTheme.textPrimary)
                }
                Text("Google accounts")
                    .font(.system(size: 18, weight: .semibold))
                    .foregroundColor(GPTheme.textPrimary)
                Spacer()
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            .background(GPTheme.bgChrome)

            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    VStack(alignment: .leading, spacing: 10) {
                        Text("In-app Google sign-in")
                            .font(.system(size: 15.5, weight: .semibold))
                            .foregroundColor(GPTheme.textPrimary)
                        Text("Sign in inside the app to automatically capture your oauth_token cookie and store it encrypted in the iOS Keychain.")
                            .font(.system(size: 13))
                            .foregroundColor(GPTheme.textSecondary)
                        Button(action: onOpenInAppLogin) {
                            Label("Add Google account", systemImage: "arrow.right.to.line")
                                .font(.system(size: 14, weight: .semibold))
                                .foregroundColor(.white)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 12)
                                .background(GPTheme.accentBlueSolid)
                                .clipShape(Capsule())
                        }
                        if let accountMessage {
                            Text(accountMessage.1)
                                .font(.system(size: 12.5))
                                .foregroundColor(accountMessage.0 ? GPTheme.accentGreen : GPTheme.accentRed)
                        }
                    }
                    .padding(16)
                    .background(GPTheme.bgCard)
                    .clipShape(RoundedRectangle(cornerRadius: 16))
                    .overlay(RoundedRectangle(cornerRadius: 16).stroke(GPTheme.borderSubtle, lineWidth: 1))

                    if accounts.isEmpty {
                        Text("No Google accounts connected yet.")
                            .font(.system(size: 13.5))
                            .foregroundColor(GPTheme.textMuted)
                            .padding(.vertical, 8)
                    } else {
                        ForEach(accounts) { acc in
                            HStack(spacing: 12) {
                                AvatarCircle(email: acc.email, isBackingUp: acc.active, size: 38)
                                VStack(alignment: .leading, spacing: 3) {
                                    Text(acc.email)
                                        .font(.system(size: 14.5, weight: .medium))
                                        .foregroundColor(GPTheme.textPrimary)
                                        .lineLimit(1)
                                    if acc.active {
                                        StatusBadge(text: "Active", background: GPTheme.accentGreenBg, foreground: GPTheme.accentGreen)
                                    } else {
                                        Text(acc.source)
                                            .font(.system(size: 11.5))
                                            .foregroundColor(GPTheme.textMuted)
                                    }
                                }
                                Spacer()
                                if !acc.active {
                                    Button("Use") { onSetActive(acc.email) }
                                        .font(.system(size: 12.5, weight: .medium))
                                        .foregroundColor(GPTheme.accentBlue)
                                        .padding(.horizontal, 12)
                                        .padding(.vertical, 6)
                                        .overlay(Capsule().stroke(GPTheme.borderOutline, lineWidth: 1))
                                }
                                Button { onRemoveAccount(acc.email) } label: {
                                    Image(systemName: "trash")
                                        .foregroundColor(GPTheme.accentRed)
                                }
                            }
                            .padding(14)
                            .background(GPTheme.bgCard)
                            .clipShape(RoundedRectangle(cornerRadius: 14))
                            .overlay(RoundedRectangle(cornerRadius: 14).stroke(GPTheme.borderSubtle, lineWidth: 1))
                        }
                    }

                    VStack(alignment: .leading, spacing: 3) {
                        Text("Upload engine status")
                            .font(.system(size: 13.5, weight: .medium))
                            .foregroundColor(GPTheme.textPrimary)
                        Text(engineSummary)
                            .font(.system(size: 12))
                            .foregroundColor(GPTheme.textSecondary)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(14)
                    .background(GPTheme.bgCard)
                    .clipShape(RoundedRectangle(cornerRadius: 14))
                }
                .padding(16)
            }
        }
        .background(GPTheme.bgSurface.ignoresSafeArea())
    }
}
