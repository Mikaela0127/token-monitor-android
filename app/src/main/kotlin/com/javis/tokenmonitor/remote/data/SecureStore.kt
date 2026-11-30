@file:Suppress("DEPRECATION")

package com.javis.tokenmonitor.remote.data

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

// EncryptedSharedPreferences is the Jetpack API this app uses for hub credentials.

class SecureStore(context: Context) {
    private val preferences by lazy {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            FILE,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    /**
     * Shared secret for the manual URL + secret path (admin credential, Worker or Node hub),
     * only if it was saved for [url]. Secret and URL are written in one commit, so a failed
     * or interrupted save can never pair one hub's secret with another hub's address.
     */
    fun readFor(url: String): String? {
        val secret = preferences.getString(SECRET_KEY, null)?.takeIf { it.isNotEmpty() } ?: return null
        return secret.takeIf { preferences.getString(SECRET_URL_KEY, null) == url }
    }

    /** The saved (url, secret) pair, or null if there is none or it was never bound. */
    fun readBound(): Pair<String, String>? {
        val url = preferences.getString(SECRET_URL_KEY, null)?.takeIf { it.isNotEmpty() } ?: return null
        val secret = preferences.getString(SECRET_KEY, null)?.takeIf { it.isNotEmpty() } ?: return null
        return url to secret
    }

    /**
     * Builds 0.2.0 and earlier saved the secret without its URL. Bind it once to the URL
     * those builds saved alongside it, so an upgrade keeps working without re-entry.
     */
    fun bindUnboundSecret(url: String) {
        if (url.isEmpty() || preferences.contains(SECRET_URL_KEY) || !preferences.contains(SECRET_KEY)) return
        preferences.edit().putString(SECRET_URL_KEY, url).commit()
    }

    fun write(secret: String, url: String): Boolean =
        preferences.edit().putString(SECRET_KEY, secret).putString(SECRET_URL_KEY, url).commit()

    /** Revocable, read-only token issued by `POST /api/pair` for a linked device. */
    fun readDeviceToken(): String? = preferences.getString(DEVICE_TOKEN_KEY, null)?.takeIf { it.isNotEmpty() }

    fun writeDeviceToken(token: String) {
        preferences.edit().putString(DEVICE_TOKEN_KEY, token).commit()
    }

    fun clearDeviceToken() {
        preferences.edit().remove(DEVICE_TOKEN_KEY).commit()
    }

    private companion object {
        const val FILE = "hub_secret"
        const val SECRET_KEY = "secret"
        const val SECRET_URL_KEY = "secret_url"
        const val DEVICE_TOKEN_KEY = "device_token"
    }
}
