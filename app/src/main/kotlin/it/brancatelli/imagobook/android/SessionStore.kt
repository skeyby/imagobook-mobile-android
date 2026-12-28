package it.brancatelli.imagobook.android

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject

// Session and in-flight PKCE data are mutually exclusive. The file is never included in backups.
class SessionStore(context: Context, namespace: String = "openbook") {
    private val file = AtomicFile(File(context.noBackupFilesDir, "$namespace.bin"))
    private val alias = context.packageName + "." + namespace
    private val prefs = context.getSharedPreferences(namespace, Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }

    private fun write(data: JSONObject) {
        retryCleanup()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val bytes = cipher.iv + cipher.doFinal(data.toString().toByteArray())
        val out = file.startWrite()
        try {
            out.write(bytes)
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
    }

    fun save(login: Login) = write(JSONObject().put("instance", login.instance.toString())
        .put("client", login.client).put("verifier", login.verifier)
        .put("state", login.state).put("started", login.started))

    fun save(session: Session) = write(JSONObject().put("instance", session.instance.toString())
        .put("client", session.client).put("token", session.token)
        .put("refresh", session.refresh).put("expires", session.expires))

    fun restore(): Pair<Session?, Login?> {
        retryCleanup()
        if (!file.baseFile.exists()) return null to null
        val bytes = file.readFully()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        val data = JSONObject(String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8))
        val instance = origin(data.required("instance"))
        val client = data.required("client")
        return if (data.has("token")) {
            Session(instance, client, data.required("token"), data.text("refresh"), data.getLong("expires")) to null
        } else {
            null to Login(instance, client, data.required("state"), data.required("verifier"), data.getLong("started"))
        }
    }

    // A failed cleanup must never turn into a restored session on the next launch.
    fun afterDeletion() {
        val recorded = prefs.edit().putBoolean("pendingRemoval", true).commit()
        clear()
        // Check both synchronous writes, but always attempt to delete the credentials.
        val removed = prefs.edit().remove("pendingRemoval").commit()
        if (!recorded || !removed) throw Failure(Problem.STORAGE)
    }

    private fun retryCleanup() {
        if (prefs.getBoolean("pendingRemoval", false)) afterDeletion()
    }

    fun clear() {
        file.delete()
        if (file.baseFile.exists()) throw Failure(Problem.STORAGE)
    }

    fun client(instance: String): String? = prefs.getString("client:$instance", null)
    fun register(instance: String, client: String?) {
        if (!prefs.edit().putString("client:$instance", client).putString("last", instance).commit())
            throw Failure(Problem.STORAGE)
    }
    fun last() = prefs.getString("last", null).orEmpty().removeSuffix("/")
}
