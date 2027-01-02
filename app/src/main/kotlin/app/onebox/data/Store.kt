package app.onebox.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** App passwords, encrypted with an AES key that never leaves the Android Keystore. */
object Secrets {
    private const val ALIAS = "onebox_accounts"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    fun encrypt(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        return Base64.encodeToString(c.iv + c.doFinal(plain.toByteArray()), Base64.NO_WRAP)
    }

    fun decrypt(blob: String): String? = runCatching {
        val bytes = Base64.decode(blob, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        String(c.doFinal(bytes, 12, bytes.size - 12))
    }.getOrNull()
}

@Serializable
private data class AccountsFile(val accounts: List<Account> = emptyList(), val secrets: Map<String, String> = emptyMap())

/** Cached lists so the app opens instantly and knows which mail was already notified. */
@Serializable
data class CacheFile(
    val inbox: Map<String, List<MailItem>> = emptyMap(),
    val folders: Map<String, List<FolderInfo>> = emptyMap(),
    /** The lists of non-inbox folders and the unified ones, keyed like Mail.folderLists, so they show at once too. */
    val lists: Map<String, List<MailItem>> = emptyMap(),
    val baselines: Map<String, Baseline> = emptyMap(),
)

class Store(ctx: Context) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val accountsFile = File(ctx.filesDir, "accounts.json")
    private val cacheFile = File(ctx.filesDir, "cache.json")
    private val lock = Any()

    private fun readAccounts(): AccountsFile = runCatching { json.decodeFromString<AccountsFile>(accountsFile.readText()) }.getOrDefault(AccountsFile())

    private fun writeAtomic(f: File, text: String) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(text)
        Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    fun accounts(): List<Account> = synchronized(lock) { readAccounts().accounts }

    fun password(id: String): String? = synchronized(lock) { readAccounts().secrets[id]?.let(Secrets::decrypt) }

    fun save(account: Account, password: String?) = synchronized(lock) {
        val cur = readAccounts()
        val list = cur.accounts.filter { it.id != account.id } + account
        val secrets = if (password != null) cur.secrets + (account.id to Secrets.encrypt(password)) else cur.secrets
        writeAtomic(accountsFile, json.encodeToString(AccountsFile.serializer(), AccountsFile(list, secrets)))
    }

    fun remove(id: String) = synchronized(lock) {
        val cur = readAccounts()
        writeAtomic(accountsFile, json.encodeToString(AccountsFile.serializer(), AccountsFile(cur.accounts.filter { it.id != id }, cur.secrets - id)))
    }

    fun loadCache(): CacheFile = runCatching { json.decodeFromString<CacheFile>(cacheFile.readText()) }.getOrDefault(CacheFile())

    fun saveCache(c: CacheFile) = synchronized(lock) { writeAtomic(cacheFile, json.encodeToString(CacheFile.serializer(), c)) }
}

/** Small settings, as flows so the UI follows them. */
class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE)
    val push = MutableStateFlow(sp.getBoolean("push", true))
    /** "system", "light", "dark" or "black". */
    val theme = MutableStateFlow(sp.getString("theme", "system") ?: "system")

    /** A hex colour, or "dynamic" for the wallpaper's. */
    val accent = MutableStateFlow(sp.getString("accent", null) ?: "#9FC1D6")
    fun setAccent(v: String) { accent.value = v; sp.edit().putString("accent", v).apply() }

    /** Corners of cards, buttons and fields: "square" or "soft". */
    val corners = MutableStateFlow(sp.getString("corners", null) ?: "square")
    fun setCorners(v: String) { corners.value = v; sp.edit().putString("corners", v).apply() }

    /** What a swipe does in the inbox: "archive", "read" (toggle read/unread), "delete" or "none". */
    val swipeLeft = MutableStateFlow(sp.getString("swipe_left", "archive") ?: "archive")
    val swipeRight = MutableStateFlow(sp.getString("swipe_right", "archive") ?: "archive")

    fun setSwipe(right: Boolean, action: String) {
        (if (right) swipeRight else swipeLeft).value = action
        sp.edit().putString(if (right) "swipe_right" else "swipe_left", action).apply()
    }

    /** How roomy inbox rows are: "comfortable", "default", "compact" or "minimal". */
    val density = MutableStateFlow(sp.getString("density", "default") ?: "default")
    fun setDensity(d: String) { density.value = d; sp.edit().putString("density", d).apply() }

    /** "grouped" (flat rows under a heading per day, with hairlines between) or "cards" (a card per message). */
    val listStyle = MutableStateFlow(sp.getString("list_style", "grouped") ?: "grouped")
    fun setListStyle(v: String) { listStyle.value = v; sp.edit().putString("list_style", v).apply() }

    /** Master switch: load remote images in every message without asking (trackers can then see when you read mail). */
    val imagesAlways = MutableStateFlow(sp.getBoolean("images_always", false))
    fun setImagesAlways(on: Boolean) { imagesAlways.value = on; sp.edit().putBoolean("images_always", on).apply() }

    /** Sender addresses whose images always load ("Always show from this sender"). */
    val trustedSenders = MutableStateFlow(sp.getStringSet("trusted_senders", emptySet())!!.toSet())
    fun setTrusted(addr: String, on: Boolean) {
        val a = addr.trim().lowercase(); if (a.isEmpty()) return
        val now = trustedSenders.value.let { if (on) it + a else it - a }
        trustedSenders.value = now
        sp.edit().putStringSet("trusted_senders", now).apply()
    }

    /**
     * How many of the newest messages per account are kept on the phone with their full text, so they open instantly and
     * offline. The newest [FIRST_BATCH] are fetched first, the rest follows quietly in the background.
     */
    val cacheSize = MutableStateFlow(sp.getInt("cache_size", 50))
    fun setCacheSize(n: Int) { cacheSize.value = n; sp.edit().putInt("cache_size", n).apply() }

    /** Accounts opened up in the menu (the rest show only their name, so folders don't fill the menu). */
    val expanded = MutableStateFlow(sp.getStringSet("expanded_accounts", emptySet())!!.toSet())
    fun toggleExpanded(accountId: String) {
        val now = expanded.value.let { if (accountId in it) it - accountId else it + accountId }
        expanded.value = now
        sp.edit().putStringSet("expanded_accounts", now).apply()
    }

    /** Senders whose mail arrives without a notification. */
    val quietSenders = MutableStateFlow(sp.getStringSet("quiet_senders", emptySet())!!.toSet())
    fun setQuiet(addr: String, on: Boolean) {
        val a = addr.trim().lowercase(); if (a.isEmpty()) return
        val now = quietSenders.value.let { if (on) it + a else it - a }
        quietSenders.value = now
        sp.edit().putStringSet("quiet_senders", now).apply()
    }

    /** Senders of whom only some subjects are quiet, as [Quiet.rule]s. */
    val quietSubjects = MutableStateFlow(sp.getStringSet("quiet_subjects", emptySet())!!.toSet())
    fun setQuietSubject(rule: String, on: Boolean) {
        val now = quietSubjects.value.let { l -> l.filterNot { it.equals(rule, ignoreCase = true) }.toSet().let { if (on) it + rule else it } }
        quietSubjects.value = now
        sp.edit().putStringSet("quiet_subjects", now).apply()
    }
    fun isQuiet(m: MailItem) = Quiet.isQuiet(m.fromAddr, m.subject, quietSenders.value, quietSubjects.value)

    /** Senders the mail servers said have written before, so they are only asked once. */
    private val known = java.util.Collections.synchronizedSet(LinkedHashSet(sp.getString("known_senders", null).orEmpty().lines()))
    fun isKnown(addr: String) = addr.trim().lowercase() in known
    fun setKnown(addr: String) {
        if (!known.add(addr.trim().lowercase())) return
        sp.edit().putString("known_senders", synchronized(known) { known.toList().takeLast(1000).joinToString("\n") }).apply()
    }

    /** Addresses you wrote to, newest first: suggested first when you start typing one. */
    val recipients = MutableStateFlow(sp.getString("recipients", null).orEmpty().lines().filter { it.isNotBlank() })
    fun rememberRecipients(addresses: List<String>) {
        val now = (addresses.map { it.trim().lowercase() }.filter { TextUtil.looksLikeEmail(it) } + recipients.value).distinct().take(200)
        recipients.value = now
        sp.edit().putString("recipients", now.joinToString("\n")).apply()
    }

    /** Secret carried by our own notification intents, so another app can't make the exported activity open a message. */
    val launchToken: String = sp.getString("launch_token", null)
        ?: java.util.UUID.randomUUID().toString().also { sp.edit().putString("launch_token", it).apply() }

    fun setPush(on: Boolean) { push.value = on; sp.edit().putBoolean("push", on).apply() }
    fun setTheme(mode: String) { theme.value = mode; sp.edit().putString("theme", mode).apply() }
}
