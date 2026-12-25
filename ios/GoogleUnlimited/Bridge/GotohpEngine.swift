import Foundation

/// Wraps the in-process `GotohpBridge.xcframework` (cross-compiled `xob0t/gotohp` CLI via c-archive).
///
/// Hard runtime guarantee matching desktop Rust & Android Kotlin:
/// NEVER passes `--saver` or `--use-quota`. Uploads always use Original Quality.
final class GotohpEngine {
    static let shared = GotohpEngine()
    private let credentialStore = CredentialStore.shared

    var isAvailable: Bool {
        #if GOTOHP_BRIDGE_ENABLED
        return true
        #else
        return false
        #endif
    }

    var engineSummary: String {
        #if GOTOHP_BRIDGE_ENABLED
        return "Ready (GotohpBridge.xcframework in-process)"
        #else
        return "Bridge not linked yet — run ios/scripts/build_gotohp_ios.sh"
        #endif
    }

    private func buildSandboxEnv() -> [String: String] {
        let fm = FileManager.default
        let homeDir = fm.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let configDir = homeDir.appendingPathComponent(".config", isDirectory: true)
        let dataDir = homeDir.appendingPathComponent(".local/share", isDirectory: true)
        let cacheDir = fm.urls(for: .cachesDirectory, in: .userDomainMask)[0]
        try? fm.createDirectory(at: configDir, withIntermediateDirectories: true)
        try? fm.createDirectory(at: dataDir, withIntermediateDirectories: true)
        try? fm.createDirectory(at: cacheDir, withIntermediateDirectories: true)
        return [
            "HOME": homeDir.path,
            "XDG_CONFIG_HOME": configDir.path,
            "XDG_DATA_HOME": dataDir.path,
            "XDG_CACHE_HOME": cacheDir.path,
            "TMPDIR": cacheDir.path,
            "TMP": cacheDir.path,
            "TEMP": cacheDir.path
        ]
    }

    private struct BridgeResult: Decodable {
        let exitCode: Int
        let output: String
    }

    private func invoke(args: [String]) -> (exitCode: Int, output: String) {
        #if GOTOHP_BRIDGE_ENABLED
        let env = buildSandboxEnv()
        guard let argvData = try? JSONEncoder().encode(args),
              let envData = try? JSONEncoder().encode(env),
              let argvStr = String(data: argvData, encoding: .utf8),
              let envStr = String(data: envData, encoding: .utf8) else {
            return (-1, "Failed to encode CLI args")
        }

        return argvStr.withCString { cArgv in
            envStr.withCString { cEnv in
                guard let rawPtr = gu_run_cli(UnsafeMutablePointer(mutating: cArgv), UnsafeMutablePointer(mutating: cEnv)) else {
                    return (-1, "GotohpBridge returned null")
                }
                defer { gu_free(rawPtr) }
                let jsonStr = String(cString: rawPtr)
                guard let data = jsonStr.data(using: .utf8),
                      let decoded = try? JSONDecoder().decode(BridgeResult.self, from: data) else {
                    return (-1, jsonStr)
                }
                return (decoded.exitCode, decoded.output.trimmingCharacters(in: .whitespacesAndNewlines))
            }
        }
        #else
        return (-1, "GotohpBridge.xcframework is not bundled in this build.")
        #endif
    }

    @discardableResult
    func saveAccountLocally(oauthToken: String, fallbackEmail: String = "") -> AccountInfo {
        let clean = oauthToken.trimmingCharacters(in: .whitespacesAndNewlines)
        let email = fallbackEmail.trimmingCharacters(in: .whitespacesAndNewlines)
        return credentialStore.saveAccount(
            email: email.isEmpty ? "google-account" : email,
            oauthToken: clean,
            source: "in-app-webview"
        )
    }

    func registerTokenWithEngine(oauthToken: String, fallbackEmail: String = "") async -> Result<String, Error> {
        let clean = oauthToken.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty else {
            return .failure(NSError(domain: "GotohpEngine", code: 1, userInfo: [NSLocalizedDescriptionKey: "OAuth token cannot be empty"]))
        }
        guard isAvailable else {
            return .success("Signed in! Token saved securely in iOS Keychain (bundle GotohpBridge.xcframework to enable uploads).")
        }

        return await Task.detached(priority: .userInitiated) { [self] in
            let args = ["--config", credentialStore.gotohpConfigURL.path, "creds", "add", clean]
            let (exit, output) = invoke(args: args)
            if exit != 0 {
                let msg = "gotohp creds add failed (\(exit)): \(output.isEmpty ? "unknown error" : output)"
                return .failure(NSError(domain: "GotohpEngine", code: exit, userInfo: [NSLocalizedDescriptionKey: msg]))
            }
            let parsedEmail = Self.extractEmail(from: output)
                ?? (fallbackEmail.contains("@") ? fallbackEmail.trimmingCharacters(in: .whitespacesAndNewlines) : nil)
                ?? "google-account"
            if parsedEmail != fallbackEmail.trimmingCharacters(in: .whitespacesAndNewlines) && !fallbackEmail.isEmpty {
                credentialStore.removeAccount(fallbackEmail.trimmingCharacters(in: .whitespacesAndNewlines))
            }
            credentialStore.saveAccount(email: parsedEmail, oauthToken: clean, source: "gotohp")
            return .success(output.isEmpty ? "Account \(parsedEmail) connected." : output)
        }.value
    }

    func syncStoredTokensIfNeeded() async {
        guard isAvailable else { return }
        let cfg = credentialStore.gotohpConfigURL
        if let attrs = try? FileManager.default.attributesOfItem(atPath: cfg.path),
           let size = attrs[.size] as? Int64, size > 0 {
            return
        }
        let accounts = credentialStore.listAccounts()
        for acc in accounts {
            guard let token = credentialStore.getTokenForAccount(acc.email) else { continue }
            _ = await Task.detached(priority: .utility) { [self] in
                invoke(args: ["--config", cfg.path, "creds", "add", token])
            }.value
        }
    }

    func listAccounts() async -> [AccountInfo] {
        let cfg = credentialStore.gotohpConfigURL
        if isAvailable && FileManager.default.fileExists(atPath: cfg.path) {
            let remote = await Task.detached(priority: .utility) { [self] -> [AccountInfo] in
                let (exit, text) = invoke(args: ["--config", cfg.path, "creds", "list"])
                return exit == 0 ? Self.parseCredsList(text) : []
            }.value
            if !remote.isEmpty { return remote }
        }
        return credentialStore.listAccounts()
    }

    func setActiveAccount(_ email: String) async -> Result<Void, Error> {
        let cfg = credentialStore.gotohpConfigURL
        if isAvailable && FileManager.default.fileExists(atPath: cfg.path) {
            let (exit, out) = await Task.detached(priority: .userInitiated) { [self] in
                invoke(args: ["--config", cfg.path, "creds", "set", email])
            }.value
            if exit != 0 {
                let msg = out.isEmpty ? "Failed to switch active account" : out
                return .failure(NSError(domain: "GotohpEngine", code: exit, userInfo: [NSLocalizedDescriptionKey: msg]))
            }
        }
        credentialStore.setActiveAccount(email)
        return .success(())
    }

    func removeAccount(_ email: String) async {
        let cfg = credentialStore.gotohpConfigURL
        if isAvailable && FileManager.default.fileExists(atPath: cfg.path) {
            _ = await Task.detached(priority: .utility) { [self] in
                invoke(args: ["--config", cfg.path, "creds", "remove", email])
            }.value
        }
        credentialStore.removeAccount(email)
    }

    func uploadFileHighestQuality(
        fileURL: URL,
        fileSize: Int64,
        opts: UploadOptions,
        isCancelled: @escaping @Sendable () -> Bool,
        onProgress: @escaping @Sendable (Float, Int64, Float) -> Void
    ) async -> UploadOutcome {
        let start = Date()
        guard isAvailable else {
            return UploadOutcome(
                success: false,
                mediaKey: "",
                error: "GotohpBridge.xcframework is not bundled in this build.",
                durationMs: Int64(Date().timeIntervalSince(start) * 1000),
                timedOut: false
            )
        }

        let cfgURL = credentialStore.gotohpConfigURL
        let cfgPath = FileManager.default.fileExists(atPath: cfgURL.path) ? cfgURL.path : nil
        let args = Self.buildUploadArgs(filePath: fileURL.path, opts: opts, configPath: cfgPath)

        // Hard runtime safety lock matching desktop Rust & Android Kotlin:
        if args.contains(where: { $0 == "--saver" || $0 == "--use-quota" }) {
            return UploadOutcome(
                success: false,
                mediaKey: "",
                error: "Refused non-original quality upload flag",
                durationMs: Int64(Date().timeIntervalSince(start) * 1000),
                timedOut: false
            )
        }

        let estTotalSecs = max(3.0, Double(fileSize) / 3_145_728.0)
        let progressTask = Task.detached(priority: .utility) {
            while !Task.isCancelled && !isCancelled() {
                let elapsed = Date().timeIntervalSince(start)
                let ratio: Double
                if elapsed < estTotalSecs {
                    ratio = min(0.90, max(0.02, (elapsed / estTotalSecs) * 0.90))
                } else {
                    let over = elapsed - estTotalSecs
                    ratio = 0.90 + 0.09 * (1.0 - exp(-over / max(30.0, estTotalSecs)))
                }
                let uploaded = min(fileSize, Int64(Double(fileSize) * ratio))
                onProgress(Float(ratio), uploaded, Float(elapsed))
                try? await Task.sleep(nanoseconds: 250_000_000)
            }
        }

        let (exitCode, combined) = await Task.detached(priority: .utility) { [self] in
            invoke(args: args)
        }.value

        progressTask.cancel()
        let durationMs = max(1000, Int64(Date().timeIntervalSince(start) * 1000))

        let mediaKey = Self.extractJsonString(from: combined, key: "mediaKey") ?? ""
        var errMsg = Self.extractJsonString(from: combined, key: "error") ?? ""
        if errMsg.isEmpty {
            errMsg = Self.extractJsonString(from: combined, key: "message") ?? ""
        }

        let jsonSuccess = combined.contains("\"success\":true")
            || combined.contains("\"success\": true")
            || !mediaKey.isEmpty
        let success = exitCode == 0 && errMsg.isEmpty && jsonSuccess

        if !success && errMsg.isEmpty {
            if isCancelled() {
                errMsg = "Skipped / cancelled by user"
            } else {
                let tail = combined.split(separator: "\n")
                    .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
                    .filter { !$0.isEmpty }
                    .suffix(2)
                    .joined(separator: " | ")
                errMsg = tail.isEmpty ? "Exit code \(exitCode)" : tail
            }
        }

        return UploadOutcome(success: success, mediaKey: mediaKey, error: errMsg, durationMs: durationMs, timedOut: false)
    }

    /// Builds `gotohp-cli upload` args locked to HIGHEST (Original) quality.
    /// Explicitly NEVER includes `--saver` or `--use-quota`.
    static func buildUploadArgs(filePath: String, opts: UploadOptions, configPath: String?) -> [String] {
        var args: [String] = []
        if let cfg = configPath, !cfg.isEmpty {
            args += ["--config", cfg]
        }
        args += ["upload", "--no-tui", "--log-level", "info", "--threads", String(max(1, opts.threads))]

        if opts.force { args.append("--force") }
        if opts.dateFromFilename { args.append("--date-from-filename") }
        if opts.pairLivePhotos { args.append("--pair-live-photos") }
        if let album = opts.album?.trimmingCharacters(in: .whitespacesAndNewlines), !album.isEmpty {
            args += ["--album", album]
        }
        if let account = opts.account?.trimmingCharacters(in: .whitespacesAndNewlines), account.contains("@") {
            args += ["--account", account]
        }
        if let proxy = opts.proxy?.trimmingCharacters(in: .whitespacesAndNewlines), !proxy.isEmpty {
            args += ["--proxy", proxy]
        }
        if let excl = opts.excludePattern?.trimmingCharacters(in: .whitespacesAndNewlines), !excl.isEmpty {
            args += ["--exclude", excl]
        }
        args.append(filePath)
        return args
    }

    static func parseCredsList(_ text: String) -> [AccountInfo] {
        var out: [AccountInfo] = []
        for raw in text.split(separator: "\n") {
            let line = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !line.isEmpty, let email = extractEmail(from: line) else { continue }
            out.append(AccountInfo(email: email, active: line.contains("*"), source: "gotohp"))
        }
        return out
    }

    static func extractEmail(from text: String) -> String? {
        let seps = CharacterSet(charactersIn: " \t,;()[]")
        for raw in text.components(separatedBy: seps) {
            let token = raw.trimmingCharacters(in: CharacterSet(charactersIn: "*:\"'"))
            guard let at = token.firstIndex(of: "@"), at > token.startIndex, at < token.index(before: token.endIndex) else {
                continue
            }
            let domain = token[token.index(after: at)...]
            if domain.contains(".") && !domain.hasPrefix(".") && !domain.hasSuffix(".") {
                return token
            }
        }
        return nil
    }

    static func extractJsonString(from text: String, key: String) -> String? {
        let needle = "\"\(key)\""
        guard let keyRange = text.range(of: needle),
              let colon = text.range(of: ":", range: keyRange.upperBound..<text.endIndex) else {
            return nil
        }
        let after = text[colon.upperBound...].drop(while: { $0.isWhitespace })
        guard after.first == "\"" else { return nil }
        let start = after.index(after: after.startIndex)
        guard let end = after[start...].firstIndex(of: "\"") else { return nil }
        return String(after[start..<end])
    }
}
