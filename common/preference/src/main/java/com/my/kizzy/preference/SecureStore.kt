package com.my.kizzy.preference

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.tencent.mmkv.MMKV
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts AXION's settings store (including the Discord login) on the phone.
 *
 * A random key encrypts the MMKV file. That random key is itself encrypted with a key that lives
 * inside the Android Keystore (hardware-backed on most phones) and can never leave it.
 * Existing plain-text data from older versions is encrypted in place on first start.
 */
internal object SecureStore {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "axion_prefs_wrap_key"
    private const val SP_NAME = "axion_secure"
    private const val SP_WRAPPED = "wrapped_mmkv_key"
    private const val SP_ENCRYPTED = "mmkv_encrypted"

    fun openEncrypted(context: Context): MMKV {
        val sp = context.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE)
        val encrypted = sp.getBoolean(SP_ENCRYPTED, false)
        val existing = sp.getString(SP_WRAPPED, null)?.let {
            try {
                decrypt(it)
            } catch (e: Exception) {
                null
            }
        }

        // Normal start: the store is already encrypted and the Keystore key is still there.
        if (encrypted && existing != null) {
            return MMKV.defaultMMKV(MMKV.SINGLE_PROCESS_MODE, existing)
        }

        // The Keystore key was lost (for example after a phone restore): the old data cannot be read.
        if (encrypted) {
            try {
                File(MMKV.getRootDir()).deleteRecursively()
            } catch (_: Exception) {
            }
        }

        // First start of this version (or recovery): create a key, save it, then encrypt in place.
        val key = existing ?: newRandomKey()
        sp.edit().putString(SP_WRAPPED, encrypt(key)).putBoolean(SP_ENCRYPTED, false).commit()
        val kv = MMKV.defaultMMKV()
        kv.reKey(key)
        sp.edit().putBoolean(SP_ENCRYPTED, true).commit()
        return kv
    }

    private fun newRandomKey(): String {
        val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
        val random = SecureRandom()
        return (1..16).map { chars[random.nextInt(chars.length)] }.joinToString("")
    }

    private fun wrapKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, wrapKey())
        val out = cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): String {
        val all = Base64.decode(encoded, Base64.NO_WRAP)
        val iv = all.copyOfRange(0, 12)
        val data = all.copyOfRange(12, all.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, wrapKey(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(data), Charsets.UTF_8)
    }
}
