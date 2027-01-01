package com.filex.app.core.vault

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ThumbnailUtils
import android.os.Build
import android.util.Base64
import android.util.LruCache
import android.util.Size
import com.filex.app.core.fs.FileKind
import com.filex.app.core.fs.FileTypes
import com.filex.app.core.fs.StorageRoots
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.StreamingAead
import com.google.crypto.tink.TinkProtoKeysetFormat
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.streamingaead.StreamingAeadConfig
import com.google.crypto.tink.subtle.AesGcmJce
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

enum class VaultCategory(val label: String) {
    PHOTOS("Photos"), VIDEOS("Videos"), AUDIO("Audio"), DOCUMENTS("Documents"), ARCHIVES("Archives"), OTHER("Other");

    companion object {
        fun of(name: String): VaultCategory {
            val f = com.filex.app.core.fs.FileItem(name, name, false, 0, 0)
            return when (FileTypes.kindOf(f)) {
                FileKind.IMAGE -> PHOTOS
                FileKind.VIDEO -> VIDEOS
                FileKind.AUDIO -> AUDIO
                FileKind.ARCHIVE, FileKind.APK -> ARCHIVES
                FileKind.PDF, FileKind.DOCUMENT, FileKind.TEXT, FileKind.CODE -> DOCUMENTS
                else -> OTHER
            }
        }
    }
}

data class VaultItem(
    val id: String,
    val name: String,
    /** Where it was before it went into the vault (for Restore). */
    val origin: String,
    val size: Long,
    val category: VaultCategory,
    val added: Long,
    val modified: Long,
    val hasThumb: Boolean,
)

class WrongPinException : Exception("Wrong PIN")

/** Too many wrong PINs or answers: nothing is tried until [waitMs] have passed. */
class VaultWaitException(val waitMs: Long) : Exception("Too many wrong tries: wait ${(waitMs + 999) / 1000} s")

/**
 * Encrypted vault.
 *
 * - Files are encrypted with AES-256-GCM in 1 MB segments (Tink StreamingAead, AES256_GCM_HKDF_1MB),
 *   so huge videos stream through without loading into memory, and any tampering is detected.
 * - The keys are random. They're stored in vault.key, encrypted with a key derived from the PIN
 *   (PBKDF2-HMAC-SHA256, 210 000 rounds). Nothing secret is kept anywhere else: without the PIN the
 *   vault can't be opened, by filex or anyone — including after reinstalling filex.
 * - The vault folder lives on internal storage (Android/.. would be deleted on uninstall) as
 *   ".filex_vault" with .nomedia; file names and folders are hidden inside the encrypted index.
 */
class Vault(private val context: Context) {
    val dir: File get() = File(StorageRoots.internal, ".filex_vault")
    private val dataDir get() = File(dir, "data")
    private val thumbDir get() = File(dir, "thumbs")
    private val keyFile get() = File(dir, "vault.key")
    private val indexFile get() = File(dir, "index.bin")

    private var files: StreamingAead? = null
    private var aead: Aead? = null

    /** Everything in the vault while the keys are loaded (may outlive the UI being unlocked, see [lock]). */
    private var all: List<VaultItem> = emptyList()
    private val jobs = java.util.concurrent.atomic.AtomicInteger(0)
    private val _items = MutableStateFlow<List<VaultItem>>(emptyList())
    val items: StateFlow<List<VaultItem>> = _items.asStateFlow()

    private val _unlocked = MutableStateFlow(false)
    val unlocked: StateFlow<Boolean> = _unlocked.asStateFlow()

    /** Sized by memory (12 MB), not count: 120 full-colour thumbnails used to hold ~48 MB. */
    private val thumbs = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val prefs = context.getSharedPreferences("vault", Context.MODE_PRIVATE)

    init {
        runCatching { AeadConfig.register(); StreamingAeadConfig.register() }
        // Decrypted copies made for viewing are wiped when the vault locks, but not if filex was closed
        // or killed while it was open: they would sit readable in the cache until the next lock.
        runCatching { viewDir().deleteRecursively() }
    }

    fun exists(): Boolean = keyFile.isFile || restoreKeyFile()

    /** A crash in the middle of swapping vault.key leaves it under its other name: put back, instead of offering a new vault. */
    @Synchronized
    private fun restoreKeyFile(): Boolean {
        for (name in listOf("vault.key.old", "vault.key.tmp")) {
            val f = File(dir, name)
            val whole = f.isFile && runCatching { JSONObject(f.readText()).let { it.has("salt") && it.has("files") && it.has("index") } }.getOrDefault(false)
            if (whole && !keyFile.isFile && f.renameTo(keyFile)) return true
        }
        return keyFile.isFile
    }

    /** An earlier vault without its key file: kept whole in a folder of its own. Its key may turn up again (a backup, another card). */
    private fun setOldAside() {
        val left = listOf(indexFile, File(dir, "index.bak"), dataDir, thumbDir).filter { f -> f.isFile || !f.list().isNullOrEmpty() }
        if (left.isEmpty()) return
        val to = File(dir, "without-key-${System.currentTimeMillis()}")
        if (!to.mkdirs() || left.any { !it.renameTo(File(to, it.name)) }) {
            throw java.io.IOException("There are files of an earlier vault here that couldn't be set aside, so no new one was made")
        }
    }

    /** Default for new vaults (chosen during first-run setup). */
    var hardenedDefault: Boolean
        get() = prefs.getBoolean("hardenedDefault", false)
        set(v) { prefs.edit().putBoolean("hardenedDefault", v).apply() }

    /** The Standard / Hardened question was answered for the current vault. */
    var securityChosen: Boolean
        get() = prefs.getBoolean("securityChosen", false) || boundToDevice
        set(v) { prefs.edit().putBoolean("securityChosen", v).apply() }

    /** The "set a recovery question?" offer was shown once already. */
    var recoveryOffered: Boolean
        get() = prefs.getBoolean("recoveryOffered", false)
        set(v) { prefs.edit().putBoolean("recoveryOffered", v).apply() }

    /** Hidden vault: no menu entry, opened by long-pressing "filex" in the side menu. */
    var hiddenFromMenu: Boolean
        get() = prefs.getBoolean("hidden", false)
        set(v) { prefs.edit().putBoolean("hidden", v).apply() }

    // ------------------------------------------------------------------ PIN / keys

    private fun kek(pin: String, salt: ByteArray, rounds: Int): Aead {
        val spec = PBEKeySpec(pin.toCharArray(), salt, rounds, 256)
        val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        spec.clearPassword()
        return AesGcmJce(raw)
    }

    /** Creates a new vault protected by [pin]. Blocking (key derivation takes ~0.5 s). */
    fun create(pin: String) {
        check(!exists()) { "A vault already exists" }
        require(pin.length >= MIN_NEW_PIN) { "Use at least $MIN_NEW_PIN digits" }
        recordAttempt(true)
        setOldAside()
        dir.mkdirs(); dataDir.mkdirs(); thumbDir.mkdirs()
        File(dir, ".nomedia").createNewFile()
        val fileKeys = KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM_HKDF_1MB"))
        val indexKeys = KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM"))
        writeKeys(pin, fileKeys, indexKeys)
        open(fileKeys, indexKeys)
        all = emptyList()
        missing = emptyList()
        publish()
        saveIndex()
    }

    /**
     * Every way of trying a PIN or an answer comes through here, so none of them can be used to keep guessing: refused
     * while a wait is running, counted when wrong, forgotten when right.
     */
    @Synchronized
    private fun tryKeys(o: JSONObject, secret: String): Pair<KeysetHandle, KeysetHandle> {
        lockoutRemaining().let { if (it > 0) throw VaultWaitException(it) }
        return try {
            unwrap(o, secret).also { recordAttempt(true) }
        } catch (e: WrongPinException) {
            recordAttempt(false)
            throw e
        }
    }

    /** Keys wrapped with a secret (PIN or recovery answer). */
    private fun wrap(secret: String, fileKeys: KeysetHandle, indexKeys: KeysetHandle): JSONObject {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val k = kek(secret, salt, ROUNDS)
        return JSONObject()
            .put("salt", b64(salt))
            .put("rounds", ROUNDS)
            .put("files", b64(bind(TinkProtoKeysetFormat.serializeEncryptedKeyset(fileKeys, k, AD_FILES))))
            .put("index", b64(bind(TinkProtoKeysetFormat.serializeEncryptedKeyset(indexKeys, k, AD_INDEX))))
    }

    private fun unwrap(o: JSONObject, secret: String): Pair<KeysetHandle, KeysetHandle> {
        val k = kek(secret, unb64(o.getString("salt")), o.getInt("rounds"))
        return try {
            TinkProtoKeysetFormat.parseEncryptedKeyset(unbind(unb64(o.getString("files"))), k, AD_FILES) to
                TinkProtoKeysetFormat.parseEncryptedKeyset(unbind(unb64(o.getString("index"))), k, AD_INDEX)
        } catch (e: GeneralSecurityException) {
            throw WrongPinException()
        }
    }

    // ------------------------------------------------------------------ lock to this phone

    /**
     * Optional extra lock: the (already PIN-encrypted) keys are encrypted again with a key that lives
     * in the phone's security chip (Android Keystore) and can never be copied out. A copied vault
     * folder is then useless on any other device, however simple the PIN. Trade-off: uninstalling
     * filex or resetting the phone deletes that key, and the vault can't be opened anymore.
     */
    val boundToDevice: Boolean get() = readKeyFile().optBoolean("bound", false)

    /**
     * Turns the device lock on or off. Taking it off makes the vault easier to attack, so that needs the [pin]
     * (somebody holding the unlocked phone must not be able to). Blocking.
     */
    @Synchronized
    fun setBoundToDevice(on: Boolean, pin: String? = null) {
        val json = readKeyFile()
        if (json.optBoolean("bound", false) == on) return
        if (!on) tryKeys(json, pin ?: throw IllegalStateException("Enter your PIN first"))
        fun convert(o: JSONObject) {
            for (f in listOf("files", "index")) {
                val raw = unb64(o.getString(f))
                o.put(f, b64(if (on) deviceKeyEncrypt(raw) else deviceKeyDecrypt(raw)))
            }
        }
        convert(json)
        json.optJSONObject("recovery")?.let(::convert)
        json.put("bound", on)
        atomicWrite(keyFile, json.toString().toByteArray())
        if (!on) runCatching { keystore().deleteEntry(DEVICE_KEY) }
    }

    /** True when the vault is bound but this phone no longer has the key (reinstall, other phone). */
    fun deviceKeyMissing(): Boolean = boundToDevice && runCatching { !keystore().containsAlias(DEVICE_KEY) }.getOrDefault(true)

    private fun bind(b: ByteArray) = if (readKeyFileQuiet()?.optBoolean("bound", false) == true) deviceKeyEncrypt(b) else b
    private fun unbind(b: ByteArray) = if (readKeyFileQuiet()?.optBoolean("bound", false) == true) {
        if (deviceKeyMissing()) throw IllegalStateException("This vault is locked to the phone it was set up on, and that lock is gone (filex was reinstalled or the phone reset). It can't be opened.")
        deviceKeyDecrypt(b)
    } else b
    private fun readKeyFileQuiet() = runCatching { if (keyFile.isFile) JSONObject(keyFile.readText()) else null }.getOrNull()

    private fun keystore() = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun deviceKey(): javax.crypto.SecretKey {
        val ks = keystore()
        (ks.getKey(DEVICE_KEY, null) as? javax.crypto.SecretKey)?.let { return it }
        fun spec(strongBox: Boolean) = android.security.keystore.KeyGenParameterSpec.Builder(
            DEVICE_KEY, android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT,
        ).setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .apply { if (strongBox && android.os.Build.VERSION.SDK_INT >= 28) setIsStrongBoxBacked(true) }
            .build()
        val gen = javax.crypto.KeyGenerator.getInstance(android.security.keystore.KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        // StrongBox (a separate security chip) when the phone has one, else the TEE.
        return runCatching { gen.init(spec(true)); gen.generateKey() }.getOrElse { gen.init(spec(false)); gen.generateKey() }
    }

    private fun deviceKeyEncrypt(b: ByteArray): ByteArray {
        val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        c.init(javax.crypto.Cipher.ENCRYPT_MODE, deviceKey())
        return byteArrayOf(c.iv.size.toByte()) + c.iv + c.doFinal(b)
    }

    private fun deviceKeyDecrypt(b: ByteArray): ByteArray {
        val n = b[0].toInt()
        val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        c.init(javax.crypto.Cipher.DECRYPT_MODE, deviceKey(), javax.crypto.spec.GCMParameterSpec(128, b.copyOfRange(1, 1 + n)))
        return c.doFinal(b.copyOfRange(1 + n, b.size))
    }

    private fun readKeyFile() = if (keyFile.isFile) JSONObject(keyFile.readText()) else JSONObject()

    /** Rewrites the PIN part of vault.key, keeping the recovery part. */
    @Synchronized
    private fun writeKeys(pin: String, fileKeys: KeysetHandle, indexKeys: KeysetHandle) {
        val old = readKeyFile()
        val json = wrap(pin, fileKeys, indexKeys).put("v", 1)
        old.optJSONObject("recovery")?.let { json.put("recovery", it) }
        if (old.optBoolean("bound", false)) json.put("bound", true)
        atomicWrite(keyFile, json.toString().toByteArray())
    }

    // ------------------------------------------------------------------ recovery question

    /** The question set for "Forgot PIN?", or null. */
    fun recoveryQuestion(): String? = readKeyFile().optJSONObject("recovery")?.optString("question")?.takeIf { it.isNotBlank() }

    /** Answers are compared loosely: case, spaces and punctuation don't matter. */
    private fun normalize(answer: String) = answer.lowercase().filter { it.isLetterOrDigit() }

    /** Sets (or replaces) the recovery question. Needs the vault unlocked. */
    @Synchronized
    fun setRecovery(question: String, answer: String) {
        val fk = fileHandle ?: throw IllegalStateException("Unlock the vault first")
        val ik = indexHandle ?: throw IllegalStateException("Unlock the vault first")
        // The answer opens the vault just like the PIN does: a three-letter one would be the easy way in.
        require(normalize(answer).length >= MIN_ANSWER) { "Use an answer of at least $MIN_ANSWER letters or digits" }
        val json = readKeyFile()
        json.put("recovery", wrap(normalize(answer), fk, ik).put("question", question.trim()))
        atomicWrite(keyFile, json.toString().toByteArray())
    }

    @Synchronized
    fun removeRecovery() {
        val json = readKeyFile(); json.remove("recovery")
        atomicWrite(keyFile, json.toString().toByteArray())
    }

    /** Opens the vault with the recovery answer and sets [newPin]. Throws [WrongPinException] for a wrong answer. */
    fun recover(answer: String, newPin: String) {
        val r = readKeyFile().optJSONObject("recovery") ?: throw IllegalStateException("No recovery question was set")
        require(newPin.length >= MIN_NEW_PIN) { "Use at least $MIN_NEW_PIN digits" }
        val (fk, ik) = tryKeys(r, normalize(answer))
        writeKeys(newPin, fk, ik)
        enter(fk, ik)
    }

    /** Opens the vault. Throws [WrongPinException] for a wrong PIN. Blocking. */
    fun unlock(pin: String) {
        val (fileKeys, indexKeys) = tryKeys(readKeyFile(), pin)
        enter(fileKeys, indexKeys)
    }

    fun changePin(old: String, new: String) {
        require(new.length >= MIN_NEW_PIN) { "Use at least $MIN_NEW_PIN digits" }
        val (fileKeys, indexKeys) = tryKeys(readKeyFile(), old)
        writeKeys(new, fileKeys, indexKeys)
    }

    /** Kept while unlocked, so the recovery question can wrap the same keys. */
    private var fileHandle: KeysetHandle? = null
    private var indexHandle: KeysetHandle? = null

    /**
     * Unlocked. When a task still had the vault open behind the lock, its list is the newest one (files just added may
     * not be on the disk yet) and stays: reading the disk's would forget them, and the task then deletes their originals.
     */
    @Synchronized
    private fun enter(fileKeys: KeysetHandle, indexKeys: KeysetHandle) {
        if (files != null && aead != null && jobs.get() > 0) { _unlocked.value = true; publish(); return }
        open(fileKeys, indexKeys)
        loadIndex()
        publish()
    }

    private fun open(fileKeys: KeysetHandle, indexKeys: KeysetHandle) {
        fileHandle = fileKeys; indexHandle = indexKeys
        val cfg = RegistryConfiguration.get()
        files = fileKeys.getPrimitive(cfg, StreamingAead::class.java)
        aead = indexKeys.getPrimitive(cfg, Aead::class.java)
        _unlocked.value = true
    }

    /**
     * Locks the vault: the screen shows the PIN pad again and decrypted copies made for viewing are
     * wiped. Keys are forgotten right away, unless a vault task (moving files in or out) is still
     * running: it keeps them until it ends, so a long import isn't broken by switching apps.
     */
    fun lock() {
        hide()
        synchronized(this) {
            // Again: it may have been opened while this waited for its turn.
            hide()
            runCatching { viewDir().deleteRecursively() }
            if (jobs.get() == 0) wipeKeys()
        }
    }

    /** The screen shows the PIN pad at once, without waiting for a file that's being stored; [lock] has to follow. */
    fun hide() {
        _unlocked.value = false
        _items.value = emptyList()
        thumbs.evictAll()
    }

    @Synchronized
    private fun wipeKeys() { files = null; aead = null; fileHandle = null; indexHandle = null; all = emptyList(); missing = emptyList() }

    /** Wraps a background task that needs the keys. */
    inline fun <T> working(block: () -> T): T {
        beginJob()
        try { return block() } finally { endJob() }
    }

    fun beginJob() { jobs.incrementAndGet() }

    fun endJob() {
        if (jobs.decrementAndGet() == 0) synchronized(this) { if (!_unlocked.value) wipeKeys() }
    }

    @Synchronized
    private fun publish() { _items.value = if (_unlocked.value) all else emptyList() }

    /**
     * Listed, but their encrypted file can't be seen right now (storage not ready, or somebody deleted it). They stay
     * in the list on disk: dropping them there would turn a hiccup into a loss.
     */
    private var missing: List<VaultItem> = emptyList()
    val missingCount: Int @Synchronized get() = missing.size

    fun viewDir() = File(context.cacheDir, VIEW)

    /**
     * Decrypts [item] to [dest] inside [viewDir] for looking at. Locking meanwhile wins: the readable copy is deleted
     * again and this throws, so nothing opens over a locked vault.
     */
    fun extractForView(item: VaultItem, dest: File, onBytes: (Long) -> Unit) {
        extract(item, dest, onBytes = onBytes)
        synchronized(this) {
            if (_unlocked.value) return
            dest.parentFile?.deleteRecursively()
        }
        throw IllegalStateException("The vault was locked")
    }

    // ------------------------------------------------------------------ wrong-PIN back-off

    /** Milliseconds to wait before the next attempt (after 5 wrong PINs: 30 s, doubling). */
    /** Wrong-PIN count and wait: [untilWall] on the normal clock, [untilElapsed] on the since-boot clock of boot [boot]. */
    private data class Attempts(val fails: Int, val untilWall: Long, val untilElapsed: Long, val boot: Int)

    /** Also kept beside the vault, so clearing filex's app data doesn't reset the count. */
    private val attemptsFile get() = File(dir, ".attempts")

    private fun bootCount() = runCatching {
        android.provider.Settings.Global.getInt(context.contentResolver, android.provider.Settings.Global.BOOT_COUNT)
    }.getOrDefault(-1)

    @Synchronized
    private fun loadAttempts(): Attempts {
        val p = Attempts(prefs.getInt("fails", 0), prefs.getLong("lockedUntil", 0), prefs.getLong("lockedUntilElapsed", 0), prefs.getInt("lockBoot", -1))
        // The higher count of the two: deleting one of them doesn't reset it.
        val f = runCatching { attemptsFile.readText().trim().split(',').let { Attempts(it[0].toInt(), it[1].toLong(), it[2].toLong(), it[3].toInt()) } }.getOrNull()
        return if (f != null && f.fails > p.fails) f else p
    }

    @Synchronized
    private fun saveAttempts(a: Attempts) {
        prefs.edit().putInt("fails", a.fails).putLong("lockedUntil", a.untilWall).putLong("lockedUntilElapsed", a.untilElapsed).putInt("lockBoot", a.boot).commit()
        runCatching { if (dir.isDirectory) atomicWrite(attemptsFile, "${a.fails},${a.untilWall},${a.untilElapsed},${a.boot}".toByteArray()) }
    }

    /**
     * Milliseconds to wait before the next attempt (after 5 wrong PINs: 30 s, doubling). Until the phone
     * restarts, the wait runs on the since-boot clock, so moving the date forward in Settings doesn't end it.
     */
    fun lockoutRemaining(): Long {
        val a = loadAttempts()
        val boot = bootCount()
        val left = if (boot != -1 && a.boot == boot) a.untilElapsed - android.os.SystemClock.elapsedRealtime()
        else a.untilWall - System.currentTimeMillis()
        return left.coerceAtLeast(0)
    }

    private fun recordAttempt(ok: Boolean) {
        if (ok) { saveAttempts(Attempts(0, 0, 0, -1)); return }
        val fails = loadAttempts().fails + 1
        val wait = if (fails >= 5) 30_000L shl (fails - 5).coerceAtMost(6) else 0L
        saveAttempts(Attempts(fails, System.currentTimeMillis() + wait, android.os.SystemClock.elapsedRealtime() + wait, bootCount()))
    }

    // ------------------------------------------------------------------ index

    private fun loadIndex() {
        val a = aead ?: return
        val backup = File(dir, "index.bak")
        fun read(f: File) = if (!f.isFile) null else runCatching { parseIndex(String(a.decrypt(f.readBytes(), AD_INDEX))) }.getOrNull()
        val main = read(indexFile)
        // The list is damaged but its backup isn't: kept aside, so saving can't put the damaged one over the good backup.
        if (main == null && indexFile.isFile && read(backup) != null) indexFile.renameTo(File(dir, "index.bin.unreadable-${System.currentTimeMillis()}"))
        val list = main ?: read(backup) ?: recoverFromData(listOf(indexFile, backup))
        synchronized(this) {
            val (here, gone) = list.partition { File(dataDir, it.id).isFile }
            val lost = unlisted(list.mapTo(HashSet()) { it.id })
            all = here + lost
            missing = gone
            if (lost.isNotEmpty()) runCatching { saveIndex() }
        }
    }

    /**
     * Encrypted files the list doesn't know (filex was killed between storing a file and noting it). They'd take up
     * space unseen for good; the ones this vault's keys open come back as "Recovered file N".
     */
    private fun unlisted(known: Set<String>): List<VaultItem> {
        val sa = files ?: return emptyList()
        val out = ArrayList<VaultItem>()
        for (f in dataDir.listFiles()?.filter { it.isFile && !it.name.endsWith(".part") && it.name !in known }.orEmpty().sortedBy { it.lastModified() }) runCatching {
            val head = ByteArray(64)
            var n = 0
            f.inputStream().use { i -> sa.newDecryptingStream(i, f.name.toByteArray()).use { d -> while (n < head.size) { val r = d.read(head, n, head.size - n); if (r < 0) break; n += r } } }
            // What the encryption adds: 40 bytes in front, 16 for every started megabyte.
            val len = f.length()
            val size = (len - 40 - 16 * ((len + (1 shl 20) - 1) / (1 shl 20))).coerceAtLeast(0)
            out += VaultItem(f.name, "Recovered file ${out.size + 1}", "", size, categoryOf(head, n), f.lastModified(), f.lastModified(), File(thumbDir, f.name).isFile)
        }
        return out
    }

    private fun categoryOf(head: ByteArray, len: Int): VaultCategory = when (com.filex.app.core.fs.FileSniffer.kindOf(head, len)) {
        FileKind.IMAGE -> VaultCategory.PHOTOS
        FileKind.VIDEO -> VaultCategory.VIDEOS
        FileKind.AUDIO -> VaultCategory.AUDIO
        FileKind.ARCHIVE, FileKind.APK -> VaultCategory.ARCHIVES
        FileKind.PDF, FileKind.DOCUMENT, FileKind.TEXT, FileKind.CODE -> VaultCategory.DOCUMENTS
        else -> VaultCategory.OTHER
    }

    private fun parseIndex(json: String): List<VaultItem> {
        val arr = JSONArray(json)
        return List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            VaultItem(
                o.getString("id"), o.getString("name"), o.optString("origin"), o.optLong("size"),
                runCatching { VaultCategory.valueOf(o.getString("cat")) }.getOrDefault(VaultCategory.OTHER),
                o.optLong("added"), o.optLong("modified"), o.optBoolean("thumb"),
            )
        }
    }

    /**
     * Neither copy of the list could be read (both damaged or gone) while encrypted files are still here. An empty
     * vault would be the worst answer: the next save would bury those files for good. Every file that really
     * decrypts with this vault's keys comes back as "Recovered file N" (type from its first bytes, size counted).
     * The unreadable lists are kept aside, renamed, never overwritten.
     */
    private fun recoverFromData(lists: List<File>): List<VaultItem> {
        val sa = files ?: return emptyList()
        val found = dataDir.listFiles()?.filter { it.isFile && !it.name.endsWith(".part") }.orEmpty().sortedBy { it.lastModified() }
        if (found.isEmpty()) return emptyList()
        val out = ArrayList<VaultItem>()
        for (f in found) {
            runCatching {
                var size = 0L
                val head = ByteArray(64)
                var headLen = 0
                f.inputStream().use { input ->
                    sa.newDecryptingStream(input, f.name.toByteArray()).use { dec ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = dec.read(buf)
                            if (n < 0) break
                            if (headLen < head.size) { val k = minOf(n, head.size - headLen); System.arraycopy(buf, 0, head, headLen, k); headLen += k }
                            size += n
                        }
                    }
                }
                val cat = categoryOf(head, headLen)
                out += VaultItem(f.name, "Recovered file ${out.size + 1}", "", size, cat, f.lastModified(), f.lastModified(), File(thumbDir, f.name).isFile)
            }
        }
        // Nothing decrypts: these aren't this vault's files (or its keys), so nothing is touched.
        if (out.isEmpty()) return emptyList()
        val stamp = System.currentTimeMillis()
        lists.filter { it.exists() }.forEach { it.renameTo(File(dir, "${it.name}.unreadable-$stamp")) }
        return out
    }

    @Synchronized
    private fun saveIndex() {
        val a = aead ?: throw IllegalStateException("Vault is locked")
        val arr = JSONArray()
        (all + missing).forEach {
            arr.put(
                JSONObject().put("id", it.id).put("name", it.name).put("origin", it.origin).put("size", it.size)
                    .put("cat", it.category.name).put("added", it.added).put("modified", it.modified).put("thumb", it.hasThumb),
            )
        }
        val enc = a.encrypt(arr.toString().toByteArray(), AD_INDEX)
        // Only a list that can be read becomes the backup.
        if (indexFile.isFile) runCatching { indexFile.readBytes().also { a.decrypt(it, AD_INDEX) } }.getOrNull()?.let { atomicWrite(File(dir, "index.bak"), it) }
        atomicWrite(indexFile, enc)
    }

    // ------------------------------------------------------------------ files

    private fun requireFiles() = files ?: throw IllegalStateException("Vault is locked")

    /**
     * Encrypts [src] into the vault. The original is left alone (the caller deletes it once this
     * returns). [onBytes] reports progress. Blocking.
     */
    fun add(src: File, onBytes: (Long) -> Unit): VaultItem = add(src, save = true, onBytes = onBytes)

    /**
     * [save] false: the item is only added in memory; call [saveNow] before deleting the originals.
     * A big import used to rewrite (and re-encrypt) the whole index after every single file.
     */
    fun add(src: File, save: Boolean, onBytes: (Long) -> Unit): VaultItem {
        val sa = requireFiles()
        dataDir.mkdirs(); thumbDir.mkdirs()
        val id = UUID.randomUUID().toString()
        val out = File(dataDir, id)
        val tmp = File(dataDir, "$id.part")
        // As it was before reading began: a file still being written shows by these no longer being true afterwards.
        val size = src.length()
        val modified = src.lastModified()
        try {
            val fos = FileOutputStream(tmp)
            try {
                // The encrypting stream would close fos when it closes; flushing to disk has to
                // happen before that, so it gets a stream that ignores close().
                val keepOpen = object : java.io.FilterOutputStream(fos) {
                    override fun write(b: ByteArray, off: Int, len: Int) = fos.write(b, off, len)
                    override fun close() = fos.flush()
                }
                sa.newEncryptingStream(keepOpen, id.toByteArray()).use { enc ->
                    src.inputStream().use { copy(it, enc, onBytes) }
                }
                // Not on the disk for sure = not stored: the original is deleted right after this.
                fos.fd.sync()
            } finally {
                fos.close()
            }
            if (!tmp.renameTo(out)) throw java.io.IOException("Couldn't store ${src.name}")
        } catch (e: Throwable) {
            tmp.delete(); throw e
        }
        val cat = VaultCategory.of(src.name)
        val thumb = runCatching { makeThumb(src, cat) }.getOrNull()
        if (thumb != null) runCatching { atomicWrite(File(thumbDir, id), aead!!.encrypt(thumb, id.toByteArray())) }
        val item = VaultItem(id, src.name, src.path, size, cat, System.currentTimeMillis(), modified, thumb != null)
        synchronized(this) {
            all = all + item
            if (save) { saveIndex(); publish() }
        }
        return item
    }

    /**
     * What was changed in a readable copy ([path], in [viewDir]; or a file in an archive there) goes back into the
     * vault, in the place of the item it came from. The old state stays until the new one is on the disk.
     */
    @Synchronized
    fun update(path: String) {
        if (!_unlocked.value) throw IllegalStateException("the vault is locked. Use \"Save as\" to keep your changes")
        val sa = requireFiles()
        val rest = path.removePrefix(viewDir().path + "/")
        val id = rest.substringBefore('/')
        val old = all.firstOrNull { it.id == id } ?: throw java.io.IOException("this is only a copy of a file in the vault. Use \"Save as\" to keep your changes")
        val src = File(viewDir(), id + "/" + rest.substringAfter('/').substringBefore("!/"))
        dataDir.mkdirs()
        val tmp = File(dataDir, "$id.part")
        try {
            FileOutputStream(tmp).use { fos ->
                val keepOpen = object : java.io.FilterOutputStream(fos) {
                    override fun write(b: ByteArray, off: Int, len: Int) = fos.write(b, off, len)
                    override fun close() = fos.flush()
                }
                sa.newEncryptingStream(keepOpen, id.toByteArray()).use { enc -> src.inputStream().use { copy(it, enc) {} } }
                fos.fd.sync()
            }
            if (!tmp.renameTo(File(dataDir, id))) throw java.io.IOException("couldn't store ${old.name}")
        } catch (e: Throwable) {
            tmp.delete(); throw e
        }
        all = all.map { if (it.id == id) it.copy(size = src.length(), modified = src.lastModified()) else it }
        saveIndex()
        publish()
    }

    /** Writes the index now (after [add] with save = false). */
    @Synchronized
    fun saveNow() { saveIndex(); publish() }

    /** Writes the index with [items] in it for certain. Only after this may their originals go. */
    @Synchronized
    fun saveWith(items: List<VaultItem>) {
        val have = all.mapTo(HashSet()) { it.id }
        items.firstOrNull { !File(dataDir, it.id).isFile }?.let { throw java.io.IOException("${it.name} isn't in the vault") }
        all = all + items.filter { it.id !in have }
        saveIndex()
        publish()
    }

    /**
     * Decrypts an item to [dest] (written to a temp name first). Blocking. [forGood]: the vault's own copy goes next,
     * so it must be on the disk for certain, not just handed to Android.
     */
    fun extract(item: VaultItem, dest: File, forGood: Boolean = false, onBytes: (Long) -> Unit) {
        var written = 0L
        val sa = requireFiles()
        dest.parentFile?.mkdirs()
        // A unique temp name, so two decryptions of the same item never write the same temp file.
        val tmp = File(dest.parentFile, com.filex.app.util.FileNames.temp(dest.name, "filex-part"))
        try {
            File(dataDir, item.id).inputStream().use { input ->
                sa.newDecryptingStream(input, item.id.toByteArray()).use { dec ->
                    FileOutputStream(tmp).use { o ->
                        copy(dec, o) { written += it; onBytes(it) }
                        if (forGood) o.fd.sync() else runCatching { o.fd.sync() }
                    }
                }
            }
            if (!tmp.renameTo(dest)) { tmp.copyTo(dest); tmp.delete() }
            if (dest.length() != written) throw java.io.IOException("only part of it could be written")
            if (item.modified > 0) dest.setLastModified(item.modified)
        } catch (e: Throwable) {
            tmp.delete(); throw e
        }
    }

    /** Removes items from the vault for good. */
    fun remove(ids: Collection<String>) {
        val set = ids.toHashSet()
        synchronized(this) {
            all = all.filterNot { it.id in set }
            saveIndex()
            publish()
        }
        set.forEach { File(dataDir, it).delete(); File(thumbDir, it).delete(); thumbs.remove(it) }
    }

    fun thumbnail(item: VaultItem): Bitmap? {
        if (!item.hasThumb) return null
        thumbs.get(item.id)?.let { return it }
        val a = aead ?: return null
        val bytes = runCatching { a.decrypt(File(thumbDir, item.id).readBytes(), item.id.toByteArray()) }.getOrNull() ?: return null
        // Thumbnails are small JPEGs without transparency: 16-bit colour is plenty and half the memory.
        val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.also { thumbs.put(item.id, it) }
    }

    private fun makeThumb(src: File, cat: VaultCategory): ByteArray? {
        val size = Size(320, 320)
        val bmp: Bitmap = when (cat) {
            VaultCategory.PHOTOS -> if (Build.VERSION.SDK_INT >= 29) ThumbnailUtils.createImageThumbnail(src, size, null) else {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(src.path, o)
                var s = 1; while (o.outWidth / (s * 2) >= 320 && o.outHeight / (s * 2) >= 320) s *= 2
                BitmapFactory.decodeFile(src.path, BitmapFactory.Options().apply { inSampleSize = s }) ?: return null
            }
            VaultCategory.VIDEOS -> if (Build.VERSION.SDK_INT >= 29) ThumbnailUtils.createVideoThumbnail(src, size, null) else {
                val r = android.media.MediaMetadataRetriever()
                try { r.setDataSource(src.path); r.getFrameAtTime(1_000_000) ?: return null } finally { r.release() }
            }
            else -> return null
        }
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 82, out)
        bmp.recycle()
        return out.toByteArray()
    }

    private fun copy(i: InputStream, o: java.io.OutputStream, onBytes: (Long) -> Unit) {
        val buf = ByteArray(256 * 1024)
        while (true) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val n = i.read(buf)
            if (n < 0) break
            o.write(buf, 0, n)
            onBytes(n.toLong())
        }
    }

    private fun atomicWrite(f: File, bytes: ByteArray) {
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, "${f.name}.tmp")
        FileOutputStream(tmp).use { it.write(bytes); it.fd.sync() }
        if (tmp.renameTo(f)) return
        // The old one is moved aside, never deleted before the new one is in place: this can be the only copy of the keys.
        val old = File(f.parentFile, "${f.name}.old")
        old.delete()
        if (f.exists() && !f.renameTo(old)) { tmp.delete(); throw java.io.IOException("Couldn't write ${f.name}") }
        if (!tmp.renameTo(f)) { old.renameTo(f); tmp.delete(); throw java.io.IOException("Couldn't write ${f.name}") }
        old.delete()
    }

    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
    private fun unb64(s: String) = Base64.decode(s, Base64.NO_WRAP)

    companion object {
        /** In the cache: readable copies, for as long as the vault is open. */
        const val VIEW = "vault-view"
        /** [path] is a readable copy of something in the vault. */
        fun isCopy(context: Context, path: String) = path.startsWith(File(context.cacheDir, VIEW).path + "/")
        private const val ROUNDS = 210_000
        /** For new PINs. Existing shorter ones keep working until they're changed. */
        const val MIN_NEW_PIN = 6
        const val MIN_ANSWER = 6
        private const val DEVICE_KEY = "filex_vault_device_lock"
        private val AD_FILES = "filex-vault-files".toByteArray()
        private val AD_INDEX = "filex-vault-index".toByteArray()
    }
}
