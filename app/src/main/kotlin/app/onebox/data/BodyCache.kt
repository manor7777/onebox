package app.onebox.data

import app.onebox.mail.Body
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * Message bodies kept on the phone so opening a message is instant and works offline. One small JSON file per message,
 * named after its account and a hash of its key, in the app's private storage. Plain JVM code (testable off-device).
 */
class BodyCache(private val dir: File) {
    @Serializable private class Stored(val html: String? = null, val text: String? = null, val files: List<Attachment> = emptyList(), val references: String = "", val v: Int = 0, val unsub: String? = null, val unsubPost: String = "")

    private companion object { const val VERSION = 2 }

    private val json = Json { ignoreUnknownKeys = true }
    init {
        dir.mkdirs()
        // Leftovers of writes that were interrupted.
        dir.listFiles { f -> f.name.endsWith(".tmp") }?.forEach { it.delete() }
    }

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
        if (s.v < VERSION) return null // cached before attachments were kept: download again
        f.setLastModified(System.currentTimeMillis()) // recently used stays longest
        Body(s.html, s.text, s.files, s.references, s.unsub, s.unsubPost)
    }.getOrNull()

    fun put(accountId: String, key: String, b: Body) {
        runCatching {
            val f = file(accountId, key)
            // A name of its own, so two writers of the same message (opening it, background prefetch) never share a file.
            val tmp = File(f.parentFile, f.name + "." + System.nanoTime() + ".tmp")
            try {
                tmp.writeText(json.encodeToString(Stored.serializer(), Stored(b.html, b.text, b.attachments, b.references, VERSION, b.unsubscribe, b.unsubscribePost)))
                Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } finally { tmp.delete() }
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
    fun bytes() = dir.listFiles { f -> f.name.endsWith(".json") }?.sumOf { it.length() } ?: 0L
}
