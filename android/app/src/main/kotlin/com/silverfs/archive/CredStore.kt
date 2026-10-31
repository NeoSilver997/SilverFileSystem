package com.silverfs.archive

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.ByteBuffer
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Keystore-backed credential vault for the login password.
 * Username / remember flag stay in settings.json; the password ciphertext
 * lives only in a private SharedPreferences blob. Never logs the password.
 */
object CredStore {
    private const val PREFS = "silverfs_creds"
    private const val KEY_CIPHER = "password_cipher"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "silverfs_login_aes"
    private const val GCM_TAG_BITS = 128

    fun savePassword(ctx: Context, password: String) {
        if (password.isEmpty()) {
            clearPassword(ctx)
            return
        }
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secretKey())
            val iv = cipher.iv
            val encrypted = cipher.doFinal(password.toByteArray(Charsets.UTF_8))
            val packed = ByteBuffer.allocate(1 + iv.size + encrypted.size)
            packed.put(iv.size.toByte())
            packed.put(iv)
            packed.put(encrypted)
            prefs(ctx).edit()
                .putString(KEY_CIPHER, Base64.encodeToString(packed.array(), Base64.NO_WRAP))
                .apply()
        } catch (_: Exception) {
            // best-effort; leave previous ciphertext untouched on failure
        }
    }

    fun loadPassword(ctx: Context): String {
        val b64 = prefs(ctx).getString(KEY_CIPHER, null) ?: return ""
        return try {
            val packed = Base64.decode(b64, Base64.NO_WRAP)
            if (packed.isEmpty()) return ""
            val buf = ByteBuffer.wrap(packed)
            val ivLen = buf.get().toInt() and 0xff
            if (ivLen < 8 || ivLen > 32 || buf.remaining() < ivLen + 1) return ""
            val iv = ByteArray(ivLen)
            buf.get(iv)
            val encrypted = ByteArray(buf.remaining())
            buf.get(encrypted)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(encrypted), Charsets.UTF_8)
        } catch (_: Exception) {
            ""
        }
    }

    fun clearPassword(ctx: Context) {
        prefs(ctx).edit().remove(KEY_CIPHER).apply()
    }

    fun hasPassword(ctx: Context): Boolean =
        !prefs(ctx).getString(KEY_CIPHER, null).isNullOrEmpty()

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE)
        ks.load(null)
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val builder = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
        if (Build.VERSION.SDK_INT >= 28) {
            builder.setUnlockedDeviceRequired(false)
        }
        gen.init(builder.build())
        return gen.generateKey()
    }
}
