package com.googleunlimited.app.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.googleunlimited.app.model.AccountInfo
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Stores OAuth tokens and account metadata securely using Android Keystore
 * (AES-256-GCM EncryptedSharedPreferences). Falls back gracefully to app-private
 * MODE_PRIVATE storage only if Keystore is unavailable on a broken emulator ROM.
 */
class CredentialStore(private val context: Context) {

    private val json = Json { ignoreUnknownKeys = true }

    private val prefs: SharedPreferences by lazy {
        runCatching {
            val masterKey = MasterKey.Builder(context.applicationContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context.applicationContext,
                PREFS_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }.getOrElse {
            context.applicationContext.getSharedPreferences(FALLBACK_PREFS_NAME, Context.MODE_PRIVATE)
        }
    }

    val gotohpConfigFile: File
        get() = File(context.applicationContext.filesDir, "gotohp.config")

    fun listAccounts(): List<AccountInfo> {
        val raw = prefs.getString(KEY_ACCOUNTS, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<AccountInfo>>(raw) }.getOrDefault(emptyList())
    }

    fun getActiveAccount(): AccountInfo? = listAccounts().firstOrNull { it.active }

    fun getTokenForAccount(email: String): String? =
        prefs.getString("$KEY_TOKEN_PREFIX$email", null)

    fun saveAccount(email: String, oauthToken: String, source: String = "in-app"): AccountInfo {
        val cleanEmail = email.trim().ifBlank { "account@google.local" }
        val existing = listAccounts().filterNot { it.email.equals(cleanEmail, ignoreCase = true) }
            .map { it.copy(active = false) }
        val added = AccountInfo(
            email = cleanEmail,
            active = true,
            source = source,
            addedAt = System.currentTimeMillis()
        )
        val updated = listOf(added) + existing
        prefs.edit()
            .putString(KEY_ACCOUNTS, json.encodeToString(updated))
            .putString("$KEY_TOKEN_PREFIX$cleanEmail", oauthToken.trim())
            .apply()
        return added
    }

    fun setActiveAccount(email: String): Boolean {
        val list = listAccounts()
        if (list.none { it.email.equals(email, ignoreCase = true) }) return false
        val updated = list.map { it.copy(active = it.email.equals(email, ignoreCase = true)) }
        prefs.edit().putString(KEY_ACCOUNTS, json.encodeToString(updated)).apply()
        return true
    }

    fun removeAccount(email: String) {
        val remaining = listAccounts().filterNot { it.email.equals(email, ignoreCase = true) }
        val normalized = if (remaining.isNotEmpty() && remaining.none { it.active }) {
            remaining.mapIndexed { idx, acc -> acc.copy(active = idx == 0) }
        } else {
            remaining
        }
        prefs.edit()
            .putString(KEY_ACCOUNTS, json.encodeToString(normalized))
            .remove("$KEY_TOKEN_PREFIX$email")
            .apply()
    }

    fun hasAnyAccount(): Boolean = listAccounts().isNotEmpty()

    companion object {
        private const val PREFS_NAME = "gu_secure_creds"
        private const val FALLBACK_PREFS_NAME = "gu_creds_private"
        private const val KEY_ACCOUNTS = "accounts_json"
        private const val KEY_TOKEN_PREFIX = "oauth_token::"
    }
}
