package com.example.audiobookstreamer.desktop.data

import com.example.audiobookstreamer.core.CoreLogger
import com.example.audiobookstreamer.data.storage.SecretCipher
import com.sun.jna.platform.win32.Crypt32Util
import java.util.Base64

/**
 * Encrypts WebDAV passwords on Windows using DPAPI (`CryptProtectData` / `CryptUnprotectData`),
 * binding ciphertext to the signed-in Windows user account without storing a plaintext key on disk.
 */
class WindowsDpapiCipher : SecretCipher {

    override fun encrypt(plainText: String): String {
        if (plainText.isEmpty()) return ""
        return try {
            val protectedBytes = Crypt32Util.cryptProtectData(plainText.toByteArray(Charsets.UTF_8))
            PREFIX_DPAPI + Base64.getEncoder().encodeToString(protectedBytes)
        } catch (t: Throwable) {
            CoreLogger.e(TAG, "Windows DPAPI encryption failed", t)
            throw IllegalStateException("Could not encrypt credential with Windows DPAPI", t)
        }
    }

    override fun decrypt(encryptedPayload: String): String {
        if (encryptedPayload.isEmpty()) return ""
        return try {
            val rawBase64 = encryptedPayload.removePrefix(PREFIX_DPAPI)
            val protectedBytes = Base64.getDecoder().decode(rawBase64)
            val plainBytes = Crypt32Util.cryptUnprotectData(protectedBytes)
            String(plainBytes, Charsets.UTF_8)
        } catch (t: Throwable) {
            CoreLogger.w(TAG, "Failed to decrypt Windows DPAPI secret; treating as empty", t)
            ""
        }
    }

    private companion object {
        const val TAG = "WindowsDpapiCipher"
        const val PREFIX_DPAPI = "dpapi:v1:"
    }
}
