package app.localchat

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class SavedSession(
    val homeserver: String,
    val userId: String,
    val deviceId: String,
    val accessToken: String,
    val refreshToken: String?,
    val databaseKey: ByteArray,
)

class SecureSession(private val context: Context) {
    private val preferences = context.getSharedPreferences("session", Context.MODE_PRIVATE)
    private val alias = "localchat-session-v1"

    fun load(): SavedSession? {
        val encoded = preferences.getString("data", null) ?: return null
        val bytes = Base64.decode(encoded, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        val json = JSONObject(String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8))
        return SavedSession(
            json.getString("homeserver"), json.getString("userId"), json.getString("deviceId"),
            json.getString("accessToken"), json.optString("refreshToken").ifBlank { null },
            Base64.decode(json.getString("databaseKey"), Base64.NO_WRAP),
        )
    }

    fun save(value: SavedSession) {
        val json = JSONObject()
            .put("homeserver", value.homeserver).put("userId", value.userId)
            .put("deviceId", value.deviceId).put("accessToken", value.accessToken)
            .put("refreshToken", value.refreshToken ?: "")
            .put("databaseKey", Base64.encodeToString(value.databaseKey, Base64.NO_WRAP))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encoded = Base64.encodeToString(cipher.iv + cipher.doFinal(json.toString().toByteArray()), Base64.NO_WRAP)
        preferences.edit().putString("data", encoded).apply()
    }

    fun clear() = preferences.edit().clear().apply()

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return generator.generateKey()
    }

    companion object {
        fun newDatabaseKey() = ByteArray(32).also(SecureRandom()::nextBytes)
    }
}
