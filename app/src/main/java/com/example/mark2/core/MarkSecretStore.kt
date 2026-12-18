package com.example.mark2.core

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class SearchApiKeys(
    val firecrawl: String = "",
    val tavily: String = "",
    val exa: String = ""
)

private val Context.markSecretsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "mark_secrets"
)

/**
 * App-private encrypted secret store for third-party web search API keys.
 *
 * Persists ciphertext in `files/datastore/mark_secrets.preferences_pb` (app-private storage,
 * excluded from external vault sync and Android backups) encrypted with an Android Keystore
 * 256-bit AES/GCM/NoPadding key (`mark_api_secrets_v1`). Each ciphertext stores a random
 * 12-byte GCM IV prepended to the encrypted payload, Base64-encoded.
 */
object MarkSecretStore {

    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "mark_api_secrets_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_IV_LENGTH_BYTES = 12
    private const val GCM_TAG_LENGTH_BITS = 128

    private val KEY_FIRECRAWL = stringPreferencesKey("enc_firecrawl_api_key")
    private val KEY_TAVILY = stringPreferencesKey("enc_tavily_api_key")
    private val KEY_EXA = stringPreferencesKey("enc_exa_api_key")

    private val keyLock = Any()

    private val _searchKeys = MutableStateFlow(SearchApiKeys())
    val searchKeys: StateFlow<SearchApiKeys> = _searchKeys.asStateFlow()

    suspend fun loadSearchKeys(context: Context): SearchApiKeys = withContext(Dispatchers.IO) {
        val prefs = context.applicationContext.markSecretsDataStore.data.first()
        val loaded = SearchApiKeys(
            firecrawl = decryptOrBlank(prefs[KEY_FIRECRAWL]),
            tavily = decryptOrBlank(prefs[KEY_TAVILY]),
            exa = decryptOrBlank(prefs[KEY_EXA])
        )
        _searchKeys.value = loaded
        loaded
    }

    suspend fun saveSearchKeys(
        context: Context,
        firecrawl: String,
        tavily: String,
        exa: String
    ) = withContext(Dispatchers.IO) {
        val cleanFirecrawl = firecrawl.trim()
        val cleanTavily = tavily.trim()
        val cleanExa = exa.trim()

        val encFirecrawl = if (cleanFirecrawl.isNotEmpty()) encrypt(cleanFirecrawl) else ""
        val encTavily = if (cleanTavily.isNotEmpty()) encrypt(cleanTavily) else ""
        val encExa = if (cleanExa.isNotEmpty()) encrypt(cleanExa) else ""

        context.applicationContext.markSecretsDataStore.edit { prefs ->
            if (encFirecrawl.isNotEmpty()) prefs[KEY_FIRECRAWL] = encFirecrawl else prefs.remove(KEY_FIRECRAWL)
            if (encTavily.isNotEmpty()) prefs[KEY_TAVILY] = encTavily else prefs.remove(KEY_TAVILY)
            if (encExa.isNotEmpty()) prefs[KEY_EXA] = encExa else prefs.remove(KEY_EXA)
        }

        _searchKeys.value = SearchApiKeys(
            firecrawl = cleanFirecrawl,
            tavily = cleanTavily,
            exa = cleanExa
        )
    }

    internal fun updateInMemoryFallback(firecrawl: String, tavily: String, exa: String) {
        _searchKeys.value = SearchApiKeys(
            firecrawl = firecrawl.trim(),
            tavily = tavily.trim(),
            exa = exa.trim()
        )
    }

    private fun getOrCreateSecretKey(): SecretKey = synchronized(keyLock) {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey
        if (existing != null) return@synchronized existing

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGenerator.init(spec)
        keyGenerator.generateKey()
    }

    private fun encrypt(plaintext: String): String {
        val secretKey = getOrCreateSecretKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val iv = cipher.iv
        require(iv != null && iv.size == GCM_IV_LENGTH_BYTES) {
            "Expected $GCM_IV_LENGTH_BYTES-byte GCM IV, got ${iv?.size ?: 0}"
        }
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(iv.size + ciphertext.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(ciphertext, 0, combined, iv.size, ciphertext.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decryptOrBlank(encoded: String?): String {
        if (encoded.isNullOrBlank()) return ""
        return runCatching {
            val combined = Base64.decode(encoded, Base64.NO_WRAP)
            if (combined.size <= GCM_IV_LENGTH_BYTES) return@runCatching ""
            val iv = combined.copyOfRange(0, GCM_IV_LENGTH_BYTES)
            val ciphertext = combined.copyOfRange(GCM_IV_LENGTH_BYTES, combined.size)
            val secretKey = getOrCreateSecretKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        }.getOrDefault("")
    }
}
