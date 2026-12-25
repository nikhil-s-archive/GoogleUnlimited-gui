import Foundation
import Security

/// Stores Google OAuth tokens encrypted in the iOS Keychain (equivalent to Android Keystore).
final class CredentialStore {
    static let shared = CredentialStore()

    private let service = "com.googleunlimited.app.oauth"
    private let accountsKey = "gu_accounts_metadata"

    var gotohpConfigURL: URL {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let cfgDir = docs.appendingPathComponent(".config", isDirectory: true)
        try? FileManager.default.createDirectory(at: cfgDir, withIntermediateDirectories: true)
        return cfgDir.appendingPathComponent("gotohp.config")
    }

    func listAccounts() -> [AccountInfo] {
        guard let data = UserDefaults.standard.data(forKey: accountsKey),
              let decoded = try? JSONDecoder().decode([AccountInfo].self, from: data) else {
            return []
        }
        return decoded
    }

    private func saveAccounts(_ accounts: [AccountInfo]) {
        if let data = try? JSONEncoder().encode(accounts) {
            UserDefaults.standard.set(data, forKey: accountsKey)
        }
    }

    func getActiveAccount() -> AccountInfo? {
        let list = listAccounts()
        return list.first(where: { $0.active }) ?? list.first
    }

    @discardableResult
    func saveAccount(email: String, oauthToken: String, source: String = "in-app") -> AccountInfo {
        let cleanEmail = email.trimmingCharacters(in: .whitespacesAndNewlines)
        let resolvedEmail = cleanEmail.isEmpty ? "google-account" : cleanEmail
        saveTokenToKeychain(account: resolvedEmail, token: oauthToken.trimmingCharacters(in: .whitespacesAndNewlines))

        var accounts = listAccounts().map { acc -> AccountInfo in
            var copy = acc
            copy.active = false
            return copy
        }
        let info = AccountInfo(email: resolvedEmail, active: true, source: source, addedAt: Date().timeIntervalSince1970)
        if let idx = accounts.firstIndex(where: { $0.email == resolvedEmail }) {
            accounts[idx] = info
        } else {
            accounts.insert(info, at: 0)
        }
        saveAccounts(accounts)
        return info
    }

    func setActiveAccount(_ email: String) {
        var accounts = listAccounts()
        for i in accounts.indices {
            accounts[i].active = (accounts[i].email == email)
        }
        saveAccounts(accounts)
    }

    func removeAccount(_ email: String) {
        deleteTokenFromKeychain(account: email)
        var accounts = listAccounts().filter { $0.email != email }
        if !accounts.isEmpty && !accounts.contains(where: { $0.active }) {
            accounts[0].active = true
        }
        saveAccounts(accounts)
    }

    func getTokenForAccount(_ email: String) -> String? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: email,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne
        ]
        var result: AnyObject?
        guard SecItemCopyMatching(query as CFDictionary, &result) == errSecSuccess,
              let data = result as? Data else {
            return nil
        }
        return String(data: data, encoding: .utf8)
    }

    private func saveTokenToKeychain(account: String, token: String) {
        let data = Data(token.utf8)
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account
        ]
        SecItemDelete(query as CFDictionary)
        var addQuery = query
        addQuery[kSecValueData as String] = data
        addQuery[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlock
        SecItemAdd(addQuery as CFDictionary, nil)
    }

    private func deleteTokenFromKeychain(account: String) {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account
        ]
        SecItemDelete(query as CFDictionary)
    }
}
