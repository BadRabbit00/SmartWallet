package com.badrabbit.smartwallet.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Ключ базы. Случайная парольная фраза создаётся один раз и хранится в настройках
 * только в зашифрованном виде; шифрует её AES-ключ из Android Keystore, который
 * нельзя извлечь с устройства.
 *
 * Ключ не привязан к биометрии намеренно: сервис должен писать в базу в фоне,
 * пока телефон заблокирован. Блокировка по биометрии защищает экран приложения.
 */
object DbKey {
    private const val KEYSTORE = "AndroidKeyStore"
    private const val ALIAS = "smartwallet_db_kek"
    private const val PREFS = "db_key"
    private const val FIELD = "wrapped"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    @Synchronized
    fun getOrCreate(context: Context): ByteArray {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString(FIELD, null)?.let { return unwrap(it) }

        val passphrase = ByteArray(32).also { SecureRandom().nextBytes(it) }
            .joinToString("") { "%02x".format(it) }.toByteArray(Charsets.US_ASCII)
        check(prefs.edit().putString(FIELD, wrap(passphrase)).commit()) { "Не удалось сохранить ключ базы" }
        return passphrase
    }

    private fun kek(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply { init(spec) }.generateKey()
    }

    private fun wrap(plain: ByteArray): String {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, kek()) }
        val ct = cipher.doFinal(plain)
        return Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(ct, Base64.NO_WRAP)
    }

    private fun unwrap(stored: String): ByteArray {
        val (iv, ct) = stored.split(':').map { Base64.decode(it, Base64.NO_WRAP) }
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.DECRYPT_MODE, kek(), GCMParameterSpec(128, iv))
        }
        return cipher.doFinal(ct)
    }
}
