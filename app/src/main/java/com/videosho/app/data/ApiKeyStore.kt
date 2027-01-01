package com.videosho.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Хранение API-ключа Arena.
 *
 * Ключ шифруется AES-GCM ключом из Android Keystore и кладётся в
 * SharedPreferences только в виде Base64(iv || ciphertext).
 * Открытый ключ никуда не пишется, не логируется и не уходит
 * ни на какой сервер, кроме api.arena.ai (заголовок Authorization).
 */
class ApiKeyStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun save(apiKey: String) {
        val cipherText = encrypt(apiKey.trim())
        prefs.edit().putString(KEY_CIPHERTEXT, cipherText).apply()
    }

    fun load(): String? {
        val stored = prefs.getString(KEY_CIPHERTEXT, null) ?: return null
        return try {
            decrypt(stored)
        } catch (e: Exception) {
            // Ключ Keystore мог быть сброшен (переустановка/смена блокировки) — считаем, что ключа нет.
            null
        }
    }

    fun clear() {
        prefs.edit().remove(KEY_CIPHERTEXT).apply()
    }

    fun masked(apiKey: String): String {
        val tail = if (apiKey.length >= 4) apiKey.takeLast(4) else ""
        return "sk-arena-••••••$tail"
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(false)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val cipherText = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(iv + cipherText, Base64.NO_WRAP)
    }

    private fun decrypt(stored: String): String {
        val combined = Base64.decode(stored, Base64.NO_WRAP)
        require(combined.size > IV_LENGTH) { "Слишком короткие данные ключа" }
        val iv = combined.copyOfRange(0, IV_LENGTH)
        val cipherText = combined.copyOfRange(IV_LENGTH, combined.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val keySpec = SecretKeySpec(getOrCreateKey().encoded, "AES")
        // Для Keystore-ключа encoded обычно недоступен на части устройств,
        // поэтому сначала пробуем сам Keystore-ключ напрямую.
        try {
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        } catch (e: Exception) {
            cipher.init(Cipher.DECRYPT_MODE, keySpec, GCMParameterSpec(128, iv))
        }
        return String(cipher.doFinal(cipherText), Charsets.UTF_8)
    }

    companion object {
        private const val PREFS_NAME = "video_sh_secure"
        private const val KEY_CIPHERTEXT = "api_key_ciphertext"
        private const val KEY_ALIAS = "video_sh_arena_key_v1"
        private const val IV_LENGTH = 12

        /** Базовая проверка формата ключа с сайта platform.arena.ai/dashboard/keys. */
        fun isPlausibleFormat(key: String): Boolean {
            val k = key.trim()
            return k.startsWith("sk-arena") && k.length >= 20 && k.none { it.isWhitespace() }
        }
    }
}
