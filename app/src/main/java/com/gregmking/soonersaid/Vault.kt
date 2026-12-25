package com.gregmking.soonersaid

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Authenticated storage. Each record has an independent provider-generated IV and purpose. */
internal class Vault(private val source: () -> SecretKey) {
    private val key by lazy(source)

    fun encrypt(value: ByteArray, purpose: String): ByteArray = protect {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        if (cipher.iv.size != 12) throw IOException("Invalid storage IV")
        cipher.updateAAD(purpose.toByteArray())
        cipher.iv + cipher.doFinal(value)
    }

    fun decrypt(value: ByteArray, purpose: String): ByteArray = protect {
        if (value.size < 28) throw IOException("Truncated record")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, value, 0, 12))
        cipher.updateAAD(purpose.toByteArray())
        cipher.doFinal(value, 12, value.size - 12)
    }

    private inline fun protect(operation: () -> ByteArray): ByteArray = try {
        operation()
    } catch (e: GeneralSecurityException) {
        throw IOException("Private storage unavailable", e)
    } catch (e: java.security.ProviderException) {
        throw IOException("Private storage unavailable", e)
    }

    interface Owner { val vault: Vault }

    companion object {
        private const val ALIAS = "SoonerSaid.private.v1"
        private val device = Vault {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            store.getKey(ALIAS, null) as? SecretKey ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
                init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).build())
                generateKey()
            }
        }

        fun of(context: Context) = (context.applicationContext as? Owner)?.vault ?: device
    }
}
