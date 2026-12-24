package com.googleunlimited.app.engine

import android.content.Context
import android.net.ConnectivityManager
import com.googleunlimited.app.data.CredentialStore
import com.googleunlimited.app.model.AccountInfo
import com.googleunlimited.app.model.UploadOptions
import com.googleunlimited.app.model.UploadOutcome
import kotlinx.coroutines.delay
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Wraps the bundled native `libgotohp.so` (cross-compiled `gotohp-cli`).
 *
 * Hard runtime guarantee matching the desktop Rust GUI:
 * NEVER passes `--saver` or `--use-quota`. Uploads always use Original Quality.
 */
class GotohpEngine(
    private val context: Context,
    private val credentialStore: CredentialStore
) {

    fun findBinary(): File? {
        val candidates = listOf(
            File(context.applicationInfo.nativeLibraryDir, BINARY_NAME),
            File(context.filesDir, "gotohp-cli")
        )
        return candidates.firstOrNull { it.isFile && it.canExecute() }
    }

    fun isAvailable(): Boolean = findBinary() != null

    fun engineSummary(): String {
        val bin = findBinary()
        return if (bin != null) {
            "Ready (${bin.name})"
        } else {
            "Binary not bundled yet — run android/scripts/build_gotohp_android.sh"
        }
    }

    /**
     * Reads active network DNS server IPs from Android's ConnectivityManager so the
     * bundled pure-Go `libgotohp.so` binary resolves hostnames without `/etc/resolv.conf`.
     */
    private fun resolveSystemDnsServers(): String {
        val list = linkedSetOf<String>()
        runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val network = cm?.activeNetwork
            val linkProps = network?.let { cm.getLinkProperties(it) }
            linkProps?.dnsServers?.forEach { inet ->
                val host = inet.hostAddress?.substringBefore('%')?.trim()
                if (!host.isNullOrBlank()) list += host
            }
        }
        list += "8.8.8.8"
        list += "1.1.1.1"
        list += "8.8.4.4"
        return list.joinToString(",")
    }

    /**
     * Builds a ProcessBuilder with Android-safe environment variables required by Go binaries
     * (`HOME`, `XDG_CONFIG_HOME`, `XDG_DATA_HOME`, `XDG_CACHE_HOME`, `TMPDIR`, `SSL_CERT_DIR`,
     * and `GU_DNS_SERVERS`).
     */
    private fun createProcessBuilder(args: List<String>): ProcessBuilder {
        val homeDir = context.filesDir
        val configDir = File(homeDir, ".config").apply { mkdirs() }
        val dataDir = File(homeDir, ".local/share").apply { mkdirs() }
        val cacheDir = context.cacheDir.apply { mkdirs() }

        val certDir = listOf(
            File("/apex/com.android.conscrypt/cacerts"),
            File("/system/etc/security/cacerts")
        ).firstOrNull { it.isDirectory && !it.list().isNullOrEmpty() }

        val dnsServers = resolveSystemDnsServers()

        return ProcessBuilder(args)
            .directory(homeDir)
            .redirectErrorStream(true)
            .apply {
                val env = environment()
                env["HOME"] = homeDir.absolutePath
                env["XDG_CONFIG_HOME"] = configDir.absolutePath
                env["XDG_DATA_HOME"] = dataDir.absolutePath
                env["XDG_CACHE_HOME"] = cacheDir.absolutePath
                env["TMPDIR"] = cacheDir.absolutePath
                env["TMP"] = cacheDir.absolutePath
                env["TEMP"] = cacheDir.absolutePath
                env["GU_DNS_SERVERS"] = dnsServers
                if (certDir != null) {
                    env["SSL_CERT_DIR"] = certDir.absolutePath
                }
            }
    }

    /**
     * Runs a short-lived `libgotohp.so` CLI command safely with closed stdin,
     * background stdout/stderr draining, and a strict timeout so it can never hang.
     */
    private fun runShortCommand(args: List<String>, timeoutSecs: Long = 12L): Pair<Int, String> {
        val proc = createProcessBuilder(args).start()
        // Close stdin immediately so CLI never blocks waiting for user input.
        runCatching { proc.outputStream.close() }

        val buffer = StringBuilder()
        val reader = Thread {
            runCatching {
                proc.inputStream.bufferedReader().forEachLine { line ->
                    synchronized(buffer) { buffer.appendLine(line) }
                }
            }
        }.apply { isDaemon = true; start() }

        val finished = proc.waitFor(timeoutSecs, TimeUnit.SECONDS)
        if (!finished) {
            proc.destroyForcibly()
            runCatching { reader.join(500L) }
            return -1 to "Timed out after ${timeoutSecs}s"
        }
        runCatching { reader.join(1000L) }
        val output = synchronized(buffer) { buffer.toString().trim() }
        return proc.exitValue() to output
    }

    /**
     * Saves the account locally into EncryptedSharedPreferences immediately (fast path, <10ms)
     * so setup transitions instantaneously without waiting for subprocess/network calls.
     */
    fun saveAccountLocally(oauthToken: String, fallbackEmail: String = ""): AccountInfo {
        val clean = oauthToken.trim()
        val email = fallbackEmail.trim().ifBlank { "google-account" }
        return credentialStore.saveAccount(email, clean, source = "in-app-webview")
    }

    /**
     * Registers the captured token with `libgotohp.so` in the background (with strict timeout).
     * Never blocks the login UI transition.
     */
    fun registerTokenWithEngine(oauthToken: String, fallbackEmail: String = ""): Result<String> {
        val clean = oauthToken.trim()
        if (clean.isEmpty()) {
            return Result.failure(IllegalArgumentException("OAuth token cannot be empty"))
        }

        val bin = findBinary()
            ?: return Result.success("Signed in! Token saved securely (bundle libgotohp.so to enable uploads).")

        return runCatching {
            val args = listOf(
                bin.absolutePath,
                "--config", credentialStore.gotohpConfigFile.absolutePath,
                "creds", "add", clean
            )
            val (exit, output) = runShortCommand(args, timeoutSecs = 12L)
            if (exit != 0) {
                error("gotohp creds add failed ($exit): ${output.ifBlank { "unknown error" }}")
            }
            val parsedEmail = extractEmail(output)
                ?: fallbackEmail.trim().takeIf { it.contains('@') }
                ?: "google-account"
            if (parsedEmail != fallbackEmail.trim() && fallbackEmail.isNotBlank()) {
                credentialStore.removeAccount(fallbackEmail.trim())
            }
            credentialStore.saveAccount(parsedEmail, clean, source = "gotohp")
            output.ifBlank { "Account $parsedEmail connected." }
        }
    }

    fun addAccountWithToken(oauthToken: String, fallbackEmail: String = ""): Result<String> {
        val clean = oauthToken.trim()
        if (clean.isEmpty()) {
            return Result.failure(IllegalArgumentException("OAuth token cannot be empty"))
        }
        saveAccountLocally(clean, fallbackEmail)
        return registerTokenWithEngine(clean, fallbackEmail)
    }

    fun syncStoredTokensIfNeeded() {
        val bin = findBinary() ?: return
        if (credentialStore.gotohpConfigFile.isFile && credentialStore.gotohpConfigFile.length() > 0L) {
            return
        }
        val accounts = credentialStore.listAccounts()
        for (acc in accounts) {
            val token = credentialStore.getTokenForAccount(acc.email) ?: continue
            runCatching {
                runShortCommand(
                    listOf(
                        bin.absolutePath,
                        "--config", credentialStore.gotohpConfigFile.absolutePath,
                        "creds", "add", token
                    ),
                    timeoutSecs = 10L
                )
            }
        }
    }

    fun listAccounts(): List<AccountInfo> {
        val bin = findBinary()
        if (bin != null && credentialStore.gotohpConfigFile.isFile) {
            val remote = runCatching {
                val (exit, text) = runShortCommand(
                    listOf(
                        bin.absolutePath,
                        "--config", credentialStore.gotohpConfigFile.absolutePath,
                        "creds", "list"
                    ),
                    timeoutSecs = 6L
                )
                if (exit == 0) parseCredsList(text) else emptyList()
            }.getOrDefault(emptyList())
            if (remote.isNotEmpty()) return remote
        }
        return credentialStore.listAccounts()
    }

    fun setActiveAccount(email: String): Result<Unit> = runCatching {
        val bin = findBinary()
        if (bin != null && credentialStore.gotohpConfigFile.isFile) {
            val (exit, out) = runShortCommand(
                listOf(
                    bin.absolutePath,
                    "--config", credentialStore.gotohpConfigFile.absolutePath,
                    "creds", "set", email
                ),
                timeoutSecs = 6L
            )
            if (exit != 0) error(out.ifBlank { "Failed to switch active account" })
        }
        credentialStore.setActiveAccount(email)
    }

    fun removeAccount(email: String): Result<Unit> = runCatching {
        val bin = findBinary()
        if (bin != null && credentialStore.gotohpConfigFile.isFile) {
            runShortCommand(
                listOf(
                    bin.absolutePath,
                    "--config", credentialStore.gotohpConfigFile.absolutePath,
                    "creds", "remove", email
                ),
                timeoutSecs = 6L
            )
        }
        credentialStore.removeAccount(email)
    }

    suspend fun uploadFileHighestQuality(
        file: File,
        fileSize: Long,
        opts: UploadOptions,
        stopFlag: AtomicBoolean,
        onProgress: (ratio: Float, uploadedBytes: Long, elapsedSecs: Float) -> Unit
    ): UploadOutcome {
        val startMs = System.currentTimeMillis()
        val bin = findBinary()
            ?: return UploadOutcome(
                success = false,
                error = "gotohp engine (libgotohp.so) is not bundled in this build.",
                durationMs = System.currentTimeMillis() - startMs
            )

        val cfg = credentialStore.gotohpConfigFile.takeIf { it.isFile }?.absolutePath
        val args = buildUploadArgs(file.absolutePath, opts, cfg)

        // Hard runtime safety check matching Rust desktop engine:
        if (args.any { it == "--saver" || it == "--use-quota" }) {
            return UploadOutcome(
                success = false,
                error = "Refused non-original quality upload flag",
                durationMs = System.currentTimeMillis() - startMs
            )
        }

        val cmd = listOf(bin.absolutePath) + args
        val process = runCatching {
            createProcessBuilder(cmd).start().also { p ->
                runCatching { p.outputStream.close() }
            }
        }.getOrElse { e ->
            return UploadOutcome(
                success = false,
                error = "Failed to start upload engine: ${e.message}",
                durationMs = System.currentTimeMillis() - startMs
            )
        }

        val timeoutMs = ((fileSize / 51_200L).coerceAtLeast(600L)) * 1000L
        val estTotalSecs = (fileSize.toDouble() / 3_145_728.0).coerceAtLeast(3.0)
        val outputBuffer = StringBuilder()
        val readerThread = Thread {
            runCatching {
                process.inputStream.bufferedReader().forEachLine { line ->
                    synchronized(outputBuffer) { outputBuffer.appendLine(line) }
                }
            }
        }.apply { start() }

        var timedOut = false
        while (process.isAlive) {
            val elapsedMs = System.currentTimeMillis() - startMs
            if (elapsedMs >= timeoutMs || stopFlag.get()) {
                timedOut = elapsedMs >= timeoutMs
                process.destroyForcibly()
                break
            }
            val e = elapsedMs / 1000.0
            val ratio = if (e < estTotalSecs) {
                ((e / estTotalSecs) * 0.90).coerceIn(0.02, 0.90)
            } else {
                val over = e - estTotalSecs
                val denom = estTotalSecs.coerceAtLeast(30.0)
                0.90 + 0.09 * (1.0 - kotlin.math.exp(-over / denom))
            }.toFloat()
            val uploadedBytes = (fileSize * ratio).toLong().coerceAtMost(fileSize)
            onProgress(ratio, uploadedBytes, e.toFloat())
            delay(220L)
        }

        val exitCode = runCatching { process.waitFor() }.getOrDefault(-1)
        runCatching { readerThread.join(1500L) }
        val combined = synchronized(outputBuffer) { outputBuffer.toString() }
        val durationMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1000L)

        val mediaKey = extractJsonString(combined, "mediaKey").orEmpty()
        var errMsg = extractJsonString(combined, "error").orEmpty()
        if (errMsg.isEmpty()) {
            errMsg = extractJsonString(combined, "message").orEmpty()
        }

        val jsonSuccess = combined.contains("\"success\":true") ||
            combined.contains("\"success\": true") ||
            mediaKey.isNotEmpty()

        val success = exitCode == 0 && !timedOut && errMsg.isEmpty() && jsonSuccess
        if (!success && errMsg.isEmpty()) {
            errMsg = when {
                timedOut -> "Timed out after ${timeoutMs / 1000L}s"
                stopFlag.get() -> "Cancelled by user"
                else -> combined.lines().map { it.trim() }.filter { it.isNotEmpty() }
                    .takeLast(2).joinToString(" | ").ifBlank { "Exit code $exitCode" }
            }
        }

        return UploadOutcome(
            success = success,
            mediaKey = mediaKey,
            error = errMsg,
            durationMs = durationMs,
            timedOut = timedOut
        )
    }

    companion object {
        const val BINARY_NAME = "libgotohp.so"

        /**
         * Builds `gotohp-cli upload` arguments locked to HIGHEST (Original) quality.
         * Explicitly NEVER includes `--saver` or `--use-quota`.
         */
        fun buildUploadArgs(
            filePath: String,
            opts: UploadOptions,
            configPath: String?
        ): List<String> {
            val args = mutableListOf<String>()
            if (!configPath.isNullOrBlank()) {
                args += "--config"
                args += configPath
            }
            args += "upload"
            args += "--no-tui"
            args += "--log-level"
            args += "info"
            args += "--threads"
            args += opts.threads.coerceAtLeast(1).toString()

            if (opts.force) args += "--force"
            if (opts.dateFromFilename) args += "--date-from-filename"
            if (opts.pairLivePhotos) args += "--pair-live-photos"

            opts.album?.trim()?.takeIf { it.isNotEmpty() }?.let {
                args += "--album"
                args += it
            }
            opts.account?.trim()?.takeIf { it.isNotEmpty() && it.contains('@') }?.let {
                args += "--account"
                args += it
            }
            opts.proxy?.trim()?.takeIf { it.isNotEmpty() }?.let {
                args += "--proxy"
                args += it
            }
            opts.excludePattern?.trim()?.takeIf { it.isNotEmpty() }?.let {
                args += "--exclude"
                args += it
            }

            args += filePath
            return args
        }

        fun parseCredsList(text: String): List<AccountInfo> {
            val out = mutableListOf<AccountInfo>()
            for (raw in text.lines()) {
                val line = raw.trim()
                if (line.isEmpty()) continue
                val email = extractEmail(line) ?: continue
                out += AccountInfo(email = email, active = line.contains('*'), source = "gotohp")
            }
            return out
        }

        fun extractEmail(text: String): String? {
            val delimiters = charArrayOf(' ', '\t', ',', ';', '(', ')', '[', ']')
            for (raw in text.split(*delimiters)) {
                val token = raw.trim('*', ':', '"', '\'')
                val at = token.indexOf('@')
                if (at > 0 && at < token.lastIndex) {
                    val domain = token.substring(at + 1)
                    if (domain.contains('.') && !domain.startsWith('.') && !domain.endsWith('.')) {
                        return token
                    }
                }
            }
            return null
        }

        fun extractJsonString(text: String, key: String): String? {
            val needle = "\"$key\""
            val pos = text.indexOf(needle)
            if (pos < 0) return null
            val colon = text.indexOf(':', startIndex = pos + needle.length)
            if (colon < 0) return null
            val afterColon = text.substring(colon + 1).trimStart()
            if (!afterColon.startsWith('"')) return null
            val end = afterColon.indexOf('"', startIndex = 1)
            if (end <= 1) return null
            return afterColon.substring(1, end)
        }
    }
}
