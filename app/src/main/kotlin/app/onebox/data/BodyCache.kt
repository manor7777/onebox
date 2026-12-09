package app.onebox.data

import app.onebox.mail.Body
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

/**
 * Message bodies kept on the phone so opening a message is instant and works offline. One small JSON file per message,
 * named after its account and a hash of its key, in the app's private storage. Plain JVM code (testable off-device).
 */
class BodyCache(private val dir: File) {
    @Serializable private class Stored(val html: String? = null, val text: String? = null, val attachments: List<String> = emptyList())

    private val json = Json { ignoreUnknownKeys = true }
    init { dir.mkdirs() }

    private fun file(accountId: String, key: String): File {
        val h = MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(dir, "${safe(accountId)}_$h.json")
    }

    private fun safe(s: String) = s.filter { it.isLetterOrDigit() || it == '-' }

    fun has(accountId: String, key: String) = file(accountId, key).isFile

    fun get(accountId: String, key: String): Body? = runCatching {
        val f = file(accountId, key)
        if (!f.isFile) return null
        val s = json.decodeFromString(Stored.serializer(), f.readText())
        f.setLastModified(System.currentTimeMillis()) // recently used stays longest
        Body(s.html, s.text, s.attachments)
    }.getOrNull()

    fun put(accountId: String, key: String, b: Body) {
        runCatching {
            val f = file(accountId, key)
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(json.encodeToString(Stored.serializer(), Stored(b.html, b.text, b.attachments)))
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        }
    }

    fun removeAccount(accountId: String) {
        dir.listFiles { f -> f.name.startsWith(safe(accountId) + "_") }?.forEach { it.delete() }
    }

    fun clear() { dir.listFiles()?.forEach { it.delete() } }

    /** Keeps the [max] most recently used bodies. */
    fun trim(max: Int) {
        val all = dir.listFiles { f -> f.name.endsWith(".json") } ?: return
        if (all.size <= max) return
        all.sortedBy { it.lastModified() }.take(all.size - max).forEach { it.delete() }
    }

    fun count() = dir.listFiles { f -> f.name.endsWith(".json") }?.size ?: 0
    fun bytes() = dir.listFiles()?.sumOf { it.length() } ?: 0L
}
