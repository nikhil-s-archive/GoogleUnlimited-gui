import SwiftUI
import WebKit

private let embeddedSetupURL = URL(string: "https://accounts.google.com/embedded/setup/v2/android")!

/// In-app Google Embedded Setup login screen using `WKWebView`.
/// Automatically captures the `oauth_token` cookie right after sign-in & "I agree",
/// clears cookies immediately on dismiss, and includes a manual token fallback sheet.
struct GoogleLoginView: View {
    var title: String = "Sign in with Google"
    let onBack: () -> Void
    let onTokenCaptured: (String, String) -> Void

    @State private var loadProgress: Double = 0
    @State private var capturedToken: String? = nil
    @State private var emailHint: String = ""
    @State private var showManualSheet = false
    @State private var manualTokenInput = ""
    @State private var reloadTrigger = 0
    @State private var handled = false

    var body: some View {
        VStack(spacing: 0) {
            // Top bar
            HStack(spacing: 12) {
                Button(action: onBack) {
                    Image(systemName: "chevron.left")
                        .font(.system(size: 19, weight: .semibold))
                        .foregroundColor(GPTheme.textPrimary)
                }
                VStack(alignment: .leading, spacing: 1) {
                    Text(title)
                        .font(.system(size: 17, weight: .semibold))
                        .foregroundColor(GPTheme.textPrimary)
                    HStack(spacing: 4) {
                        Image(systemName: "lock.fill")
                            .font(.system(size: 10))
                            .foregroundColor(GPTheme.accentGreen)
                        Text("accounts.google.com")
                            .font(.system(size: 11.5))
                            .foregroundColor(GPTheme.textMuted)
                    }
                }
                Spacer()
                Button { showManualSheet = true } label: {
                    Image(systemName: "key.fill")
                        .font(.system(size: 17))
                        .foregroundColor(GPTheme.textSecondary)
                }
                Button { reloadTrigger += 1 } label: {
                    Image(systemName: "arrow.clockwise")
                        .font(.system(size: 17))
                        .foregroundColor(GPTheme.textSecondary)
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 10)
            .background(GPTheme.bgChrome)

            // Banner
            HStack(spacing: 8) {
                if capturedToken != nil {
                    Image(systemName: "checkmark.circle.fill")
                        .foregroundColor(GPTheme.accentGreen)
                    Text("Sign-in token captured securely! Finishing setup...")
                        .font(.system(size: 12.5, weight: .medium))
                        .foregroundColor(GPTheme.accentGreen)
                } else {
                    Text("Sign in and tap \"I agree\". We'll capture the token automatically even if the page keeps spinning.")
                        .font(.system(size: 12))
                        .foregroundColor(GPTheme.textNavActive)
                }
                Spacer()
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 10)
            .background(capturedToken != nil ? GPTheme.accentGreenBg : GPTheme.bgNavActive)

            if loadProgress > 0 && loadProgress < 1 && capturedToken == nil {
                ProgressView(value: loadProgress)
                    .tint(GPTheme.accentBlue)
                    .background(GPTheme.bgChrome)
            }

            GoogleSetupWebView(
                reloadTrigger: reloadTrigger,
                onProgress: { loadProgress = $0 },
                onEmailDetected: { email in
                    if emailHint.isEmpty && email.contains("@") {
                        emailHint = email
                    }
                },
                onTokenCaptured: { token in
                    guard !handled else { return }
                    handled = true
                    capturedToken = token
                    onTokenCaptured(token, emailHint)
                }
            )
            .frame(maxWidth: .infinity, maxHeight: .infinity)

            // Bottom strip
            HStack {
                Text("Credentials stay only on this device")
                    .font(.system(size: 11.5))
                    .foregroundColor(GPTheme.textMuted)
                Spacer()
                Button("Manual token") {
                    showManualSheet = true
                }
                .font(.system(size: 12.5, weight: .medium))
                .foregroundColor(GPTheme.accentBlue)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 10)
            .background(GPTheme.bgSurface)
        }
        .background(GPTheme.bgChrome.ignoresSafeArea())
        .sheet(isPresented: $showManualSheet) {
            manualTokenSheet
                .presentationDetents([.medium])
                .presentationDragIndicator(.visible)
        }
    }

    private var manualTokenSheet: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text("Paste oauth_token manually")
                .font(.system(size: 18, weight: .semibold))
                .foregroundColor(GPTheme.textPrimary)
            Text("Optional fallback if you already grabbed the oauth_token cookie from a desktop browser.")
                .font(.system(size: 13))
                .foregroundColor(GPTheme.textSecondary)
            TextField("Email (optional)", text: $emailHint)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .padding(12)
                .background(GPTheme.bgCard)
                .clipShape(RoundedRectangle(cornerRadius: 12))
                .foregroundColor(GPTheme.textPrimary)
            SecureField("oauth_token cookie value", text: $manualTokenInput)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .padding(12)
                .background(GPTheme.bgCard)
                .clipShape(RoundedRectangle(cornerRadius: 12))
                .foregroundColor(GPTheme.textPrimary)
            HStack {
                Spacer()
                Button("Cancel") { showManualSheet = false }
                    .foregroundColor(GPTheme.textSecondary)
                Button {
                    let tok = manualTokenInput.trimmingCharacters(in: .whitespacesAndNewlines)
                    if !tok.isEmpty && !handled {
                        handled = true
                        capturedToken = tok
                        showManualSheet = false
                        onTokenCaptured(tok, emailHint.trimmingCharacters(in: .whitespacesAndNewlines))
                    }
                } label: {
                    Text("Connect")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundColor(.white)
                        .padding(.horizontal, 20)
                        .padding(.vertical, 10)
                        .background(manualTokenInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? GPTheme.bgControl : GPTheme.accentBlueSolid)
                        .clipShape(Capsule())
                }
                .disabled(manualTokenInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            }
            Spacer()
        }
        .padding(20)
        .background(GPTheme.bgSurface.ignoresSafeArea())
    }
}

private struct GoogleSetupWebView: UIViewRepresentable {
    let reloadTrigger: Int
    let onProgress: (Double) -> Void
    let onEmailDetected: (String) -> Void
    let onTokenCaptured: (String) -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(self)
    }

    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        config.websiteDataStore = .nonPersistent()
        config.preferences.javaScriptCanOpenWindowsAutomatically = false

        let webView = WKWebView(frame: .zero, configuration: config)
        webView.navigationDelegate = context.coordinator
        webView.backgroundColor = UIColor(GPTheme.bgSurface)
        webView.isOpaque = false
        webView.addObserver(context.coordinator, forKeyPath: "estimatedProgress", options: .new, context: nil)
        context.coordinator.startPolling(webView: webView)
        webView.load(URLRequest(url: embeddedSetupURL))
        return webView
    }

    func updateUIView(_ webView: WKWebView, context: Context) {
        if context.coordinator.lastReload != reloadTrigger {
            context.coordinator.lastReload = reloadTrigger
            webView.reload()
        }
    }

    static func dismantleUIView(_ webView: WKWebView, coordinator: Coordinator) {
        coordinator.stopPolling()
        webView.removeObserver(coordinator, forKeyPath: "estimatedProgress")
        webView.stopLoading()
        webView.configuration.websiteDataStore.removeData(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), modifiedSince: .distantPast) {}
    }

    final class Coordinator: NSObject, WKNavigationDelegate {
        let parent: GoogleSetupWebView
        var lastReload = 0
        private var pollTimer: Timer?
        private var captured = false

        init(_ parent: GoogleSetupWebView) {
            self.parent = parent
        }

        func startPolling(webView: WKWebView) {
            pollTimer = Timer.scheduledTimer(withTimeInterval: 0.25, repeats: true) { [weak self, weak webView] _ in
                guard let self, let webView, !self.captured else { return }
                self.checkCookies(in: webView)
            }
        }

        func stopPolling() {
            pollTimer?.invalidate()
            pollTimer = nil
        }

        private func checkCookies(in webView: WKWebView) {
            webView.configuration.websiteDataStore.httpCookieStore.getAllCookies { [weak self, weak webView] cookies in
                guard let self, !self.captured else { return }
                if let match = cookies.first(where: { $0.name == "oauth_token" && $0.value.count > 16 }) {
                    self.captured = true
                    DispatchQueue.main.async {
                        self.stopPolling()
                        webView?.stopLoading()
                        self.parent.onTokenCaptured(match.value)
                    }
                }
            }
        }

        override func observeValue(forKeyPath keyPath: String?, of object: Any?, change: [NSKeyValueChangeKey: Any]?, context: UnsafeMutableRawPointer?) {
            if keyPath == "estimatedProgress", let webView = object as? WKWebView {
                DispatchQueue.main.async {
                    self.parent.onProgress(webView.estimatedProgress)
                }
            }
        }

        func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
            checkCookies(in: webView)
            let js = """
            (function() {
              var el = document.querySelector('[data-identifier], [data-email]');
              if (el) return el.getAttribute('data-identifier') || el.getAttribute('data-email') || '';
              var input = document.querySelector('input[type="email"]');
              return input ? input.value : '';
            })();
            """
            webView.evaluateJavaScript(js) { [weak self] raw, _ in
                if let str = raw as? String, str.contains("@") {
                    DispatchQueue.main.async {
                        self?.parent.onEmailDetected(str)
                    }
                }
            }
        }

        func webView(_ webView: WKWebView, decidePolicyFor navigationAction: WKNavigationAction, decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
            checkCookies(in: webView)
            decisionHandler(.allow)
        }
    }
}
