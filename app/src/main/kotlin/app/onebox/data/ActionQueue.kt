package app.onebox.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

enum class MailOp {
    Archive, Delete,
    /** Out of the folder it is in and back to the inbox. */
    NotSpam,
    /** To the inbox from Gmail's All mail, where it also stays. */
    AlsoInbox,
    Read, Unread, Star, Unstar;

    /** Takes the message out of the folder it is in. */
    val removes get() = this == Archive || this == Delete || this == NotSpam

    /** The change that this one cancels out. */
    val opposite get() = when (this) { Read -> Unread; Unread -> Read; Star -> Unstar; Unstar -> Star; else -> null }
}

/** Something done to a message that the server hasn't been told yet. [item] is what to put back if it is undone or refused. */
@Serializable
data class PendingAction(val key: String, val op: MailOp, val item: MailItem? = null, val createdAt: Long, val dueAt: Long)

/**
 * What was done to mail but not yet on the server: waiting out the seconds in which it can be undone, or for a connection.
 * Kept in [file], so it survives a restart. Until an action has gone through, [overlay] makes freshly read lists show it as
 * done. Plain JVM code, thread-safe.
 */
class ActionQueue(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = kotlinx.serialization.builtins.ListSerializer(PendingAction.serializer())
    private var list: List<PendingAction> = runCatching { json.decodeFromString(serializer, file.readText()) }.getOrDefault(emptyList())
    /** Messages that have left their folder for good. A sync that was under way meanwhile may still list them. (A UID is never used twice.) */
    private val gone = HashSet<String>()

    private fun set(l: List<PendingAction>) {
        list = l
        runCatching {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(json.encodeToString(serializer, l))
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }
    }

    /** Adds an action, [delayMs] from now at the earliest. It replaces the same or the opposite one, and a second way of removing the message. */
    fun add(key: String, op: MailOp, item: MailItem?, delayMs: Long, now: Long = System.currentTimeMillis()): PendingAction =
        addAll(mapOf(key to item), op, delayMs, now).single()

    /** The same for many messages at once ([items] by key). */
    @Synchronized fun addAll(items: Map<String, MailItem?>, op: MailOp, delayMs: Long, now: Long = System.currentTimeMillis()): List<PendingAction> {
        val new = items.map { (key, item) -> PendingAction(key, op, item, now, now + delayMs) }
        set(list.filterNot { it.key in items && (it.op == op || it.op == op.opposite || (op.removes && it.op.removes)) } + new)
        return new
    }

    fun undo(p: PendingAction) = undo(listOf(p))

    /** Takes [ps] back before they are carried out. False if it is too late for any of them: then all stay. */
    @Synchronized fun undo(ps: List<PendingAction>): Boolean {
        if (!list.containsAll(ps) || ps.any { it in running }) return false
        set(list - ps.toSet())
        return true
    }

    private val running = HashSet<PendingAction>()

    /** The actions to carry out now, in the order they were made. */
    @Synchronized fun due(now: Long = System.currentTimeMillis()): List<PendingAction> = list.filter { it.dueAt <= now }

    /** Claims [p] so it can no longer be undone. False if it was undone or replaced meanwhile. */
    @Synchronized fun begin(p: PendingAction): Boolean = p in list && running.add(p)

    /** The server couldn't be reached: [p] stays for the next try. */
    @Synchronized fun postpone(p: PendingAction) { running.remove(p) }

    /** [p] is finished: [ok], or refused by the server. */
    fun finish(p: PendingAction, ok: Boolean) = finish(listOf(p), ok)

    @Synchronized fun finish(ps: List<PendingAction>, ok: Boolean) {
        running.removeAll(ps.toSet())
        if (ok) ps.filter { it.op.removes }.forEach { gone += it.key }
        set(list - ps.toSet())
    }

    @Synchronized fun forgetAccount(accountId: String) {
        val l = list.filterNot { it.key.startsWith("$accountId\u0001") }
        if (l.size != list.size) set(l)
    }

    @Synchronized fun isEmpty() = list.isEmpty()

    /** [items] as they will be once every waiting action has gone through. */
    @Synchronized fun overlay(items: List<MailItem>): List<MailItem> {
        if (list.isEmpty() && gone.isEmpty()) return items
        val byKey = list.groupBy { it.key }
        return items.mapNotNull { m ->
            if (m.key in gone) return@mapNotNull null
            var r = m
            for (p in byKey[m.key].orEmpty()) r = when (p.op) {
                MailOp.Archive, MailOp.Delete, MailOp.NotSpam -> return@mapNotNull null
                MailOp.AlsoInbox -> r
                MailOp.Read -> r.copy(seen = true)
                MailOp.Unread -> r.copy(seen = false)
                MailOp.Star -> r.copy(flagged = true)
                MailOp.Unstar -> r.copy(flagged = false)
            }
            r
        }
    }
}
