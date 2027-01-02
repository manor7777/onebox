package app.onebox.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** A file attached to a draft. Its bytes are the file [id] in the draft's folder. */
@Serializable
data class DraftFile(val id: String, val name: String, val mime: String, val size: Long)

/** A message being written, as kept on the phone. */
@Serializable
data class SavedDraft(
    val id: String, val accountId: String? = null, val to: String = "", val cc: String = "", val subject: String = "",
    /** The text, as the editor's HTML. */
    val html: String = "",
    val inReplyTo: String? = null, val references: String? = null,
    val files: List<DraftFile> = emptyList(), val updatedAt: Long = 0,
) {
    val isBlank get() = to.isBlank() && cc.isBlank() && subject.isBlank() && files.isEmpty() && TextUtil.htmlToText(html).isBlank()
}

/** Unsent mail, one folder per draft in the app's private storage: the draft and copies of its attachments. Plain JVM code. */
class DraftStore(private val dir: File) {
    private val json = Json { ignoreUnknownKeys = true }
    private val state = MutableStateFlow(load())
    /** Newest first. */
    val all: StateFlow<List<SavedDraft>> = state

    private fun folder(id: String) = File(dir, id.filter { it.isLetterOrDigit() || it == '-' }.ifEmpty { "draft" })

    private fun load(): List<SavedDraft> = dir.listFiles().orEmpty().mapNotNull { d ->
        val f = File(d, "draft.json")
        // A folder without a draft holds attachments of one that was never saved.
        if (!f.isFile) { d.deleteRecursively(); null } else runCatching { json.decodeFromString(SavedDraft.serializer(), f.readText()) }.getOrNull()
    }.sortedByDescending { it.updatedAt }

    fun get(id: String) = state.value.firstOrNull { it.id == id }

    @Synchronized fun save(d: SavedDraft) {
        val dst = File(folder(d.id).apply { mkdirs() }, "draft.json")
        val tmp = File(dst.parentFile, "draft.tmp")
        tmp.writeText(json.encodeToString(SavedDraft.serializer(), d))
        Files.move(tmp.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        state.value = (state.value.filter { it.id != d.id } + d).sortedByDescending { it.updatedAt }
    }

    @Synchronized fun delete(id: String) {
        folder(id).deleteRecursively()
        state.value = state.value.filter { it.id != id }
    }

    /** Copies an attachment in, because the right to read a picked file ends with the app's process. Null if it is larger than [max]. */
    fun attach(draftId: String, name: String, mime: String, max: Long, input: InputStream): DraftFile? {
        val id = "f" + java.util.UUID.randomUUID()
        val out = File(folder(draftId).apply { mkdirs() }, id)
        var size = 0L
        var ok = false
        try {
            out.outputStream().use { o ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf); if (n < 0) break
                    size += n
                    if (size > max) return null
                    o.write(buf, 0, n)
                }
            }
            ok = true
        } finally { if (!ok) out.delete() }
        return DraftFile(id, name, mime, size)
    }

    fun file(draftId: String, f: DraftFile) = File(folder(draftId), f.id.filter { it.isLetterOrDigit() || it == '-' })
}
