package com.filex.app.core.teledrive

import android.content.Context
import android.os.Build
import android.util.Base64
import com.filex.app.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import java.io.File
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class TdException(val code: Int, message: String) : Exception(message)

/** One file stored in TeleDrive (a Telegram message with a document / video / audio). */
data class DriveFile(
    val messageId: Long,
    val fileId: Int,
    val name: String,
    val folder: String,
    val size: Long,
    val date: Long,
    val mime: String,
    val note: String?,
    /** Name Telegram keeps for the document itself; a different display name goes in the caption. */
    val documentName: String,
) {
    val path: String get() = DrivePaths.join(folder, name)
}

data class DriveChat(val id: Long, val title: String, val savedMessages: Boolean)

sealed interface DriveAuth {
    /** No Telegram API ID / hash saved yet. */
    data object NeedsKeys : DriveAuth
    data object Starting : DriveAuth
    data object WaitPhone : DriveAuth
    data class WaitCode(val phone: String, val via: String) : DriveAuth
    data class WaitPassword(val hint: String) : DriveAuth
    data object WaitEmail : DriveAuth
    data class WaitEmailCode(val pattern: String) : DriveAuth
    data class Ready(val name: String, val username: String?, val premium: Boolean) : DriveAuth
    data class Failed(val message: String) : DriveAuth
}

/** Everything TeleDrive knows about the storage chat: files by message id, plus folders. */
data class DriveIndex(
    val files: Map<Long, DriveFile> = emptyMap(),
    /** Folder marker messages: message id -> folder path. */
    val markers: Map<Long, String> = emptyMap(),
    /** Folders created on this phone that may not have a marker yet. */
    val local: Set<String> = emptySet(),
) {
    val folders: Set<String> by lazy {
        val out = HashSet<String>()
        fun addWithParents(f: String) {
            var p: String? = DrivePaths.normalize(f)
            while (p != null && p != "/") { if (!out.add(p)) break; p = DrivePaths.parent(p) }
        }
        files.values.forEach { addWithParents(it.folder) }
        markers.values.forEach(::addWithParents)
        local.forEach(::addWithParents)
        out
    }

    fun list(folder: String): Pair<List<String>, List<DriveFile>> {
        val f = DrivePaths.normalize(folder)
        val subs = folders.mapNotNullTo(HashSet()) { DrivePaths.directChild(f, it) }
        return subs.sortedWith(String.CASE_INSENSITIVE_ORDER) to
            files.values.filter { it.folder == f }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    fun filesUnder(folder: String) = files.values.filter { DrivePaths.isSameOrInside(it.folder, folder) }
}

/**
 * Telegram as a drive, through TDLib (Telegram's official client library). Files go into one
 * storage chat (Saved Messages by default, or a private channel), up to 2 GB each (4 GB with Premium).
 *
 * The client is started lazily and lives as long as the process. Everything here is safe to call
 * from any thread.
 */
class TeleDrive(context: Context, private val scope: CoroutineScope) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("teledrive", Context.MODE_PRIVATE)
    private val tdDir = File(app.filesDir, "tdlib")

    private val _auth = MutableStateFlow<DriveAuth>(if (hasKeys()) DriveAuth.Starting else DriveAuth.NeedsKeys)
    val auth: StateFlow<DriveAuth> = _auth.asStateFlow()

    private val _chat = MutableStateFlow<DriveChat?>(null)
    val chat: StateFlow<DriveChat?> = _chat.asStateFlow()

    private val _index = MutableStateFlow<DriveIndex?>(null)
    /** null until the first full scan has finished. */
    val index: StateFlow<DriveIndex?> = _index.asStateFlow()

    /** Number of files found so far while scanning, or null when not scanning. */
    private val _scanning = MutableStateFlow<Int?>(null)
    val scanning: StateFlow<Int?> = _scanning.asStateFlow()

    @Volatile private var client: Client? = null
    /** Bumped for every new client, so updates from a closed one are ignored. */
    @Volatile private var generation = 0
    @Volatile private var phone: String = ""
    @Volatile private var premium = false
    private val listeners = CopyOnWriteArrayList<(TdApi.Object) -> Unit>()
    private val scanLock = Mutex()

    fun hasKeys() = prefs.getInt("api_id", 0) > 0 && !prefs.getString("api_hash", null).isNullOrBlank()

    /** Saved encrypted with a key that never leaves the phone's key store. One saved plainly before is encrypted on first read. */
    private fun secret(name: String): String? {
        val v = prefs.getString(name, null)?.takeIf { it.isNotEmpty() } ?: return null
        if (v.startsWith(SEALED)) return com.filex.app.core.net.Secrets.open(v.removePrefix(SEALED))
        runCatching { keep(name, v) }
        return v
    }

    private fun keep(name: String, value: String) {
        // A phone whose key store is broken still has to work: plain, in filex's private folder, as before.
        val v = runCatching { SEALED + com.filex.app.core.net.Secrets.seal(value) }.getOrDefault(value)
        prefs.edit().putString(name, v).commit()
    }

    /** Starts TDLib if keys are saved and it isn't running yet. Cheap to call repeatedly. */
    fun ensureStarted() {
        if (client != null) return
        synchronized(this) {
            if (client != null) return
            if (!hasKeys()) { _auth.value = DriveAuth.NeedsKeys; return }
            _auth.value = DriveAuth.Starting
            runCatching { Client.execute(TdApi.SetLogVerbosityLevel(1)) }
            val gen = ++generation
            // A broken install can lack TDLib's native library: say so on the screen instead of closing filex.
            client = try {
                Client.create({ onUpdate(gen, it) }, null, null)
            } catch (e: LinkageError) {
                android.util.Log.w("filex", "TDLib didn't load", e)
                _auth.value = DriveAuth.Failed("TeleDrive can't start on this phone: Android couldn't load its Telegram library. Reinstalling filex usually fixes this.")
                null
            }
        }
    }

    fun saveKeys(apiId: Int, apiHash: String) {
        prefs.edit().putInt("api_id", apiId).apply()
        keep("api_hash", apiHash.trim())
        restart()
    }

    /** The old client lets go of its database first (its "closed" update starts the new one); two at once can't open it. */
    private fun restart() {
        val old = client
        if (old == null) { ensureStarted(); return }
        _auth.value = DriveAuth.Starting
        old.send(TdApi.Close()) {}
        val gen = generation
        scope.launch {
            // It never said it closed: start anyway instead of hanging on "Starting".
            kotlinx.coroutines.delay(10_000)
            if (gen == generation && client === old) { client = null; ensureStarted() }
        }
    }

    // ------------------------------------------------------------------ requests

    @Suppress("UNCHECKED_CAST")
    suspend fun <T : TdApi.Object> send(f: TdApi.Function<T>): T {
        val c = client ?: run { ensureStarted(); client } ?: throw TdException(0, "TeleDrive isn't set up")
        return suspendCancellableCoroutine { cont ->
            c.send(f, { r ->
                if (cont.isActive) {
                    if (r is TdApi.Error) cont.resumeWithException(TdException(r.code, friendly(r)))
                    else cont.resume(r as T)
                }
            }, { e -> if (cont.isActive) cont.resumeWithException(e ?: TdException(0, "Telegram request failed")) })
        }
    }

    private fun friendly(e: TdApi.Error): String = when {
        e.message.contains("PHONE_CODE_INVALID") -> "Wrong code"
        e.message.contains("PHONE_CODE_EXPIRED") -> "The code expired — request a new one"
        e.message.contains("PASSWORD_HASH_INVALID") -> "Wrong password"
        e.message.contains("PHONE_NUMBER_INVALID") -> "That phone number isn't valid (include the country code, e.g. +91…)"
        e.message.contains("API_ID_INVALID") || e.message.contains("API_ID_PUBLISHED_FLOOD") -> "Telegram rejected the API ID / hash"
        e.message.contains("FLOOD_WAIT") -> "Telegram asks to wait a bit: ${e.message.substringAfter("FLOOD_WAIT_", "").takeWhile { it.isDigit() }.ifEmpty { "some" }} seconds"
        e.message.contains("MESSAGE_ID_INVALID") || e.message.contains("can't be edited", ignoreCase = true) ->
            "This file can't be changed (only files you sent yourself can be renamed or moved)"
        e.code == 401 -> "Signed out of Telegram"
        else -> e.message
    }

    /** Collects updates from before a request is sent, so none can be missed. */
    private inline fun <R> watch(crossinline filter: (TdApi.Object) -> Boolean, block: (Channel<TdApi.Object>) -> R): R {
        val ch = Channel<TdApi.Object>(Channel.UNLIMITED)
        val l: (TdApi.Object) -> Unit = { if (filter(it)) ch.trySend(it) }
        listeners += l
        try { return block(ch) } finally { listeners -= l; ch.close() }
    }

    // ------------------------------------------------------------------ updates

    private fun onUpdate(gen: Int, o: TdApi.Object) {
        if (gen != generation) return
        when (o) {
            is TdApi.UpdateAuthorizationState -> onAuth(o.authorizationState)
            is TdApi.UpdateNewMessage -> if (o.message.chatId == _chat.value?.id && o.message.sendingState == null) put(o.message)
            is TdApi.UpdateMessageSendSucceeded -> if (o.message.chatId == _chat.value?.id) put(o.message)
            is TdApi.UpdateDeleteMessages -> if (o.isPermanent && !o.fromCache && o.chatId == _chat.value?.id) {
                val ids = o.messageIds.toHashSet()
                _index.update { i -> i?.copy(files = i.files - ids, markers = i.markers - ids) }
            }
            is TdApi.UpdateMessageContent -> if (o.chatId == _chat.value?.id) {
                scope.launch { runCatching { put(send(TdApi.GetMessage(o.chatId, o.messageId))) } }
            }
            is TdApi.UpdateUser -> Unit
        }
        for (l in listeners) l(o)
    }

    private fun onAuth(s: TdApi.AuthorizationState) {
        when (s) {
            is TdApi.AuthorizationStateWaitTdlibParameters -> {
                val p = TdApi.SetTdlibParameters().apply {
                    useTestDc = false
                    databaseDirectory = File(tdDir, "db").apply { mkdirs() }.path
                    filesDirectory = File(tdDir, "files").apply { mkdirs() }.path
                    databaseEncryptionKey = dbKey()
                    useFileDatabase = true
                    useChatInfoDatabase = true
                    useMessageDatabase = true
                    useSecretChats = false
                    apiId = prefs.getInt("api_id", 0)
                    apiHash = secret("api_hash").orEmpty()
                    systemLanguageCode = Locale.getDefault().language.ifBlank { "en" }
                    deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}"
                    systemVersion = "Android ${Build.VERSION.RELEASE}"
                    applicationVersion = "filex ${BuildConfig.VERSION_NAME}"
                }
                // This update can arrive before Client.create() has returned: wait for the client.
                scope.launch {
                    var c = client; var n = 0
                    while (c == null && n++ < 250) { kotlinx.coroutines.delay(20); c = client }
                    c?.send(p) { r -> if (r is TdApi.Error) _auth.value = DriveAuth.Failed(friendly(r)) }
                }
            }
            is TdApi.AuthorizationStateWaitPhoneNumber -> _auth.value = DriveAuth.WaitPhone
            is TdApi.AuthorizationStateWaitCode -> _auth.value = DriveAuth.WaitCode(
                s.codeInfo.phoneNumber ?: phone.ifEmpty { secret("phone").orEmpty() },
                when (s.codeInfo.type) {
                    is TdApi.AuthenticationCodeTypeTelegramMessage -> "in your Telegram app"
                    is TdApi.AuthenticationCodeTypeSms -> "by SMS"
                    is TdApi.AuthenticationCodeTypeCall -> "by phone call"
                    else -> "by Telegram"
                },
            )
            is TdApi.AuthorizationStateWaitPassword -> _auth.value = DriveAuth.WaitPassword(s.passwordHint.orEmpty())
            is TdApi.AuthorizationStateWaitEmailAddress -> _auth.value = DriveAuth.WaitEmail
            is TdApi.AuthorizationStateWaitEmailCode -> _auth.value = DriveAuth.WaitEmailCode(s.codeInfo?.emailAddressPattern.orEmpty())
            is TdApi.AuthorizationStateWaitRegistration ->
                _auth.value = DriveAuth.Failed("This number has no Telegram account yet. Create one in the Telegram app first.")
            is TdApi.AuthorizationStateWaitOtherDeviceConfirmation ->
                _auth.value = DriveAuth.Failed("Confirm this sign-in in your Telegram app, then try again.")
            is TdApi.AuthorizationStateReady -> scope.launch { onReady() }
            is TdApi.AuthorizationStateLoggingOut, is TdApi.AuthorizationStateClosing -> _auth.value = DriveAuth.Starting
            is TdApi.AuthorizationStateClosed -> {
                client = null
                _index.value = null
                _chat.value = null
                if (signingOut) {
                    signingOut = false
                    forgetLocal()
                }
                _auth.value = if (hasKeys()) DriveAuth.Starting else DriveAuth.NeedsKeys
                if (hasKeys()) ensureStarted()
            }
        }
    }

    private suspend fun onReady() {
        try {
            val me = send(TdApi.GetMe())
            premium = me.isPremium
            val name = listOf(me.firstName, me.lastName).filter { it.isNotBlank() }.joinToString(" ").ifBlank { "Telegram" }
            val saved = prefs.getLong("chat_id", 0L)
            val chat = if (saved != 0L) runCatching { send(TdApi.GetChat(saved)) }.getOrNull() else null
            _chat.value = if (chat != null && chat.id != me.id) DriveChat(chat.id, chat.title, false)
            else DriveChat(send(TdApi.CreatePrivateChat(me.id, false)).id, "Saved Messages", true)
            _auth.value = DriveAuth.Ready(name, me.usernames?.activeUsernames?.firstOrNull(), me.isPremium)
            rescan()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            _auth.value = DriveAuth.Failed(e.message ?: "Couldn't connect to Telegram")
        }
    }

    private fun dbKey(): ByteArray {
        secret("db_key")?.let { k -> runCatching { Base64.decode(k, Base64.NO_WRAP) }.getOrNull()?.takeIf { it.size == 32 }?.let { return it } }
        // A database whose key is gone can't be opened again: started fresh (sign in again) instead of failing forever.
        if (File(tdDir, "db/td.binlog").exists()) runCatching { tdDir.deleteRecursively(); File(tdDir, "db").mkdirs(); File(tdDir, "files").mkdirs() }
        val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
        keep("db_key", Base64.encodeToString(key, Base64.NO_WRAP))
        return key
    }

    // ------------------------------------------------------------------ sign in / out

    suspend fun submitPhone(number: String) {
        phone = number.trim()
        keep("phone", phone)
        send(TdApi.SetAuthenticationPhoneNumber(phone, TdApi.PhoneNumberAuthenticationSettings()))
    }

    suspend fun submitCode(code: String) { send(TdApi.CheckAuthenticationCode(code.trim())) }
    suspend fun resendCode() { send(TdApi.ResendAuthenticationCode(null)) }
    suspend fun submitPassword(pw: String) { send(TdApi.CheckAuthenticationPassword(pw)) }
    suspend fun submitEmail(email: String) { send(TdApi.SetAuthenticationEmailAddress(email.trim())) }
    suspend fun submitEmailCode(code: String) { send(TdApi.CheckAuthenticationEmailCode(TdApi.EmailAddressAuthenticationCode(code.trim()))) }

    /** Starts again from the phone number step (e.g. typo in the number). */
    fun startOver() {
        signingOut = true
        client?.send(TdApi.LogOut()) {} ?: run { signingOut = false; forgetLocal(); ensureStarted() }
    }

    @Volatile private var signingOut = false

    /** Signs out of Telegram on this phone and deletes the local session and cache. Keeps the API keys. */
    fun signOut() {
        prefs.edit().remove("chat_id").remove("folders").remove("phone").apply()
        startOver()
    }

    /** Forgets the API keys too. */
    fun reset() {
        prefs.edit().clear().apply()
        signingOut = true
        client?.send(TdApi.LogOut()) {} ?: run { signingOut = false; forgetLocal(); _auth.value = DriveAuth.NeedsKeys }
    }

    /** The session, and every copy of a TeleDrive file filex still has in its cache. */
    private fun forgetLocal() {
        runCatching { tdDir.deleteRecursively() }
        runCatching { File(app.cacheDir, "teledrive-open").deleteRecursively() }
        runCatching { File(app.cacheDir, "teledrive-share").deleteRecursively() }
    }

    private companion object { const val SEALED = "sealed:" }

    fun clearFailure() {
        if (_auth.value is DriveAuth.Failed) restart()
    }

    // ------------------------------------------------------------------ storage chat

    /** Saved Messages plus channels / groups where this account can post. */
    suspend fun storageChoices(): List<DriveChat> {
        val me = send(TdApi.GetMe())
        val out = mutableListOf(DriveChat(send(TdApi.CreatePrivateChat(me.id, false)).id, "Saved Messages", true))
        runCatching { send(TdApi.LoadChats(TdApi.ChatListMain(), 200)) }
        val ids = send(TdApi.GetChats(TdApi.ChatListMain(), 200)).chatIds
        for (id in ids) {
            val c = runCatching { send(TdApi.GetChat(id)) }.getOrNull() ?: continue
            val t = c.type as? TdApi.ChatTypeSupergroup ?: continue
            val sg = runCatching { send(TdApi.GetSupergroup(t.supergroupId)) }.getOrNull() ?: continue
            val canPost = sg.status is TdApi.ChatMemberStatusCreator ||
                (sg.status as? TdApi.ChatMemberStatusAdministrator)?.rights?.let { it.canPostMessages || !t.isChannel } == true
            if (canPost) out += DriveChat(c.id, c.title, false)
        }
        return out
    }

    suspend fun createChannel(title: String): DriveChat {
        val c = send(TdApi.CreateNewSupergroupChat(title.trim().ifBlank { "filex drive" }, false, true, "Storage for filex TeleDrive", null, 0, false))
        return DriveChat(c.id, c.title, false).also { useChat(it) }
    }

    fun useChat(chat: DriveChat) {
        prefs.edit().putLong("chat_id", if (chat.savedMessages) 0L else chat.id).remove("folders").apply()
        _chat.value = chat
        _index.value = null
        scope.launch { runCatching { rescan() } }
    }

    // ------------------------------------------------------------------ index

    /** Re-reads every file in the storage chat. */
    suspend fun rescan() = scanLock.withLock {
        val chatId = _chat.value?.id ?: return@withLock
        _scanning.value = 0
        try {
            val files = HashMap<Long, DriveFile>()
            val markers = HashMap<Long, String>()
            val filters = listOf<TdApi.SearchMessagesFilter>(
                TdApi.SearchMessagesFilterDocument(), TdApi.SearchMessagesFilterVideo(), TdApi.SearchMessagesFilterAudio(),
            )
            for (filter in filters) {
                var from = 0L
                while (true) {
                    val found = send(TdApi.SearchChatMessages(chatId, null, "", null, from, 0, 100, filter))
                    found.messages.forEach { m -> parse(m)?.let { files[m.id] = it } }
                    _scanning.value = files.size
                    if (found.messages.isEmpty() || found.nextFromMessageId == 0L || found.nextFromMessageId == from) break
                    from = found.nextFromMessageId
                }
            }
            // Folder markers are plain text messages.
            var from = 0L
            while (true) {
                val found = send(TdApi.SearchChatMessages(chatId, null, DrivePaths.FOLDER_MARKER, null, from, 0, 100, null))
                found.messages.forEach { m ->
                    val t = (m.content as? TdApi.MessageText)?.text?.text
                    if (DrivePaths.isFolderMarker(t)) markers[m.id] = DrivePaths.parse(t).folder
                }
                if (found.messages.isEmpty() || found.nextFromMessageId == 0L || found.nextFromMessageId == from) break
                from = found.nextFromMessageId
            }
            if (_chat.value?.id == chatId) _index.value = DriveIndex(files, markers, localFolders())
        } finally {
            _scanning.value = null
        }
    }

    private fun localFolders(): Set<String> = prefs.getStringSet("folders", emptySet()).orEmpty().toSet()

    private fun addLocalFolder(f: String) {
        val set = localFolders() + DrivePaths.normalize(f)
        prefs.edit().putStringSet("folders", set).apply()
        _index.update { it?.copy(local = set) }
    }

    private fun put(m: TdApi.Message) {
        val file = parse(m)
        val markerText = (m.content as? TdApi.MessageText)?.text?.text
        _index.update { i ->
            when {
                i == null -> null
                file != null -> i.copy(files = i.files + (m.id to file))
                DrivePaths.isFolderMarker(markerText) -> i.copy(markers = i.markers + (m.id to DrivePaths.parse(markerText).folder))
                else -> i.copy(files = i.files - m.id, markers = i.markers - m.id)
            }
        }
    }

    private fun parse(m: TdApi.Message): DriveFile? {
        val (file, fileName, mime, caption) = when (val c = m.content) {
            is TdApi.MessageDocument -> Quad(c.document.document, c.document.fileName, c.document.mimeType, c.caption?.text)
            is TdApi.MessageVideo -> Quad(c.video.video, c.video.fileName.ifBlank { "video_${m.id}.mp4" }, c.video.mimeType, c.caption?.text)
            is TdApi.MessageAudio -> Quad(c.audio.audio, c.audio.fileName.ifBlank { "audio_${m.id}.mp3" }, c.audio.mimeType, c.caption?.text)
            else -> return null
        }
        val meta = DrivePaths.parse(caption)
        val docName = fileName.ifBlank { "file_${m.id}" }
        return DriveFile(
            messageId = m.id, fileId = file.id, name = meta.name ?: docName, folder = meta.folder,
            size = file.expectedSize.takeIf { it > 0 } ?: file.size, date = m.date * 1000L,
            mime = mime.orEmpty(), note = meta.note, documentName = docName,
        )
    }

    private data class Quad(val file: TdApi.File, val name: String, val mime: String?, val caption: String?)

    // ------------------------------------------------------------------ file operations

    /** Largest file Telegram accepts for this account. */
    val maxFileSize: Long get() = if (premium) 4000L * 1024 * 1024 else 2000L * 1024 * 1024

    private fun requireChat(): Long = _chat.value?.id ?: throw TdException(0, "TeleDrive isn't connected")

    /**
     * Starts TeleDrive if needed and waits (up to a minute) until it's signed in and knows its storage chat.
     * Uploads started right as filex opens (Retry after a kill) used to fail with "isn't connected".
     */
    suspend fun awaitReady() {
        ensureStarted()
        withTimeoutOrNull(60_000) {
            kotlinx.coroutines.flow.combine(auth, chat) { a, c -> a to c }.first { (a, c) ->
                (a is DriveAuth.Ready && c != null) || (a !is DriveAuth.Starting && a !is DriveAuth.Ready)
            }
        }
        val a = auth.value
        when {
            a is DriveAuth.Ready && chat.value != null -> return
            a is DriveAuth.Failed -> throw TdException(0, a.message)
            a is DriveAuth.Starting || a is DriveAuth.Ready -> throw TdException(0, "Couldn't connect to Telegram")
            else -> throw TdException(0, "Sign in to TeleDrive first")
        }
    }

    /** Waits (up to a minute) for the first full list of the storage chat. Null if it didn't come. */
    suspend fun awaitIndex(): DriveIndex? = withTimeoutOrNull(60_000) { index.first { it != null } }

    /** The message is still being sent (Telegram resumes unfinished sends by itself after a restart). */
    suspend fun stillSending(messageId: Long): Boolean =
        runCatching { send(TdApi.GetMessage(requireChat(), messageId)).sendingState != null }.getOrDefault(false)

    /** Stops a send Telegram resumed and removes its half-sent message. */
    suspend fun cancelSend(messageId: Long) { runCatching { send(TdApi.DeleteMessages(requireChat(), longArrayOf(messageId), true)) } }

    /** A file with this name and size is already in [folder]. */
    fun has(folder: String, name: String, size: Long): Boolean {
        val f = DrivePaths.normalize(folder)
        return index.value?.files?.values?.any { it.folder == f && it.name == name && it.size == size } == true
    }

    /**
     * Uploads one local file into [folder]. [onProgress] gets uploaded bytes. Cancelling the
     * coroutine stops the upload and removes the half-sent message.
     */
    suspend fun upload(local: File, folder: String, displayName: String = local.name, onQueued: (Long) -> Unit = {}, onProgress: (Long) -> Unit): DriveFile {
        val chatId = requireChat()
        if (!local.isFile) throw TdException(0, "Can't read ${local.name}")
        if (local.length() > maxFileSize) throw TdException(0, "${local.name} is larger than Telegram's ${if (premium) "4" else "2"} GB limit")
        if (local.length() == 0L) throw TdException(0, "${local.name} is empty — Telegram can't store empty files")
        val name = DrivePaths.cleanName(displayName)
        val caption = DrivePaths.format(folder, name.takeIf { it != local.name }, null)
        val content = TdApi.InputMessageDocument(TdApi.InputFileLocal(local.path), null, true, TdApi.FormattedText(caption, emptyArray()))
        return watch({ it is TdApi.UpdateFile || it is TdApi.UpdateMessageSendSucceeded || it is TdApi.UpdateMessageSendFailed }) { ch ->
            val pending = send(TdApi.SendMessage().apply { this.chatId = chatId; inputMessageContent = content })
            val fileId = (pending.content as? TdApi.MessageDocument)?.document?.document?.id ?: -1
            if (pending.sendingState == null) return@watch parse(pending) ?: throw TdException(0, "Telegram answered with an unexpected file type")
            onQueued(pending.id)
            try {
                while (true) {
                    when (val u = ch.receive()) {
                        is TdApi.UpdateFile -> if (u.file.id == fileId) onProgress(u.file.remote?.uploadedSize ?: 0)
                        is TdApi.UpdateMessageSendSucceeded -> if (u.oldMessageId == pending.id) {
                            onProgress(local.length())
                            return@watch parse(u.message) ?: throw TdException(0, "Uploaded, but Telegram changed the file type")
                        }
                        is TdApi.UpdateMessageSendFailed -> if (u.oldMessageId == pending.id) {
                            throw TdException(u.error.code, friendly(u.error))
                        }
                        else -> Unit
                    }
                }
                @Suppress("UNREACHABLE_CODE")
                error("unreachable")
            } catch (e: CancellationException) {
                withContext(NonCancellable) {
                    runCatching { send(TdApi.DeleteMessages(chatId, longArrayOf(pending.id), true)) }
                }
                throw e
            }
        }
    }

    /**
     * Downloads [f] into TDLib's cache and returns that file. The caller copies it where it should
     * go and then calls [forget] to free the cache. Cancelling stops the download.
     */
    suspend fun download(f: DriveFile, onProgress: (Long) -> Unit): File =
        watch({ it is TdApi.UpdateFile && it.file.id == f.fileId }) { ch ->
            try {
                var file = send(TdApi.DownloadFile(f.fileId, 16, 0, 0, false))
                while (!file.local.isDownloadingCompleted) {
                    if (!file.local.isDownloadingActive && !file.local.canBeDownloaded) throw TdException(0, "Telegram no longer has ${f.name}")
                    onProgress(file.local.downloadedSize)
                    // A stalled download (lost network) gets nudged again every 30 s.
                    val u = withTimeoutOrNull(30_000) { ch.receive() } as TdApi.UpdateFile?
                    file = u?.file ?: send(TdApi.DownloadFile(f.fileId, 16, 0, 0, false))
                    if (!file.local.isDownloadingActive && !file.local.isDownloadingCompleted && u != null) {
                        // Stopped without finishing (network dropped): wait a moment, then ask again.
                        // TDLib resumes from where it was.
                        kotlinx.coroutines.delay(1000)
                        file = send(TdApi.DownloadFile(f.fileId, 16, 0, 0, false))
                    }
                }
                onProgress(file.local.downloadedSize)
                File(file.local.path).takeIf { it.isFile } ?: throw TdException(0, "Download of ${f.name} went missing")
            } catch (e: CancellationException) {
                withContext(NonCancellable) { runCatching { send(TdApi.CancelDownloadFile(f.fileId, false)) } }
                throw e
            }
        }

    /** Deletes TDLib's cached copy of a downloaded file. */
    suspend fun forget(f: DriveFile) { runCatching { send(TdApi.DeleteFile(f.fileId)) } }

    suspend fun createFolder(parent: String, name: String): String {
        val chatId = requireChat()
        val clean = DrivePaths.cleanName(name)
        if (clean.isEmpty()) throw TdException(0, "Enter a folder name")
        val path = DrivePaths.join(parent, clean)
        addLocalFolder(path)
        val m = send(TdApi.SendMessage().apply {
            this.chatId = chatId
            inputMessageContent = TdApi.InputMessageText(TdApi.FormattedText(DrivePaths.folderMarker(path), emptyArray()), null, false)
        })
        put(m)
        return path
    }

    /** Rewrites a file's caption (rename and/or move). Telegram keeps the same message and file. */
    suspend fun relocate(f: DriveFile, folder: String, name: String) {
        val chatId = requireChat()
        val clean = DrivePaths.cleanName(name)
        val caption = DrivePaths.format(folder, clean.takeIf { it != f.documentName }, f.note)
        val m = send(TdApi.EditMessageCaption(chatId, f.messageId, null, TdApi.FormattedText(caption, emptyArray()), false))
        put(m)
    }

    /** Renames or moves a folder: every file and marker under it is rewritten. */
    suspend fun relocateFolder(old: String, new: String, onStep: (String) -> Unit) {
        val chatId = requireChat()
        val idx = _index.value ?: throw TdException(0, "Still loading")
        for (f in idx.filesUnder(old)) {
            onStep(f.name)
            relocate(f, DrivePaths.rebase(f.folder, old, new), f.name)
        }
        for ((id, path) in idx.markers) if (DrivePaths.isSameOrInside(path, old)) {
            val text = DrivePaths.folderMarker(DrivePaths.rebase(path, old, new))
            runCatching {
                put(send(TdApi.EditMessageText(chatId, id, null, TdApi.InputMessageText(TdApi.FormattedText(text, emptyArray()), null, false))))
            }
        }
        val local = localFolders()
        if (local.any { DrivePaths.isSameOrInside(it, old) }) {
            val set = local.map { if (DrivePaths.isSameOrInside(it, old)) DrivePaths.rebase(it, old, new) else it }.toSet()
            prefs.edit().putStringSet("folders", set).apply()
            _index.update { it?.copy(local = set) }
        }
        addLocalFolder(new)
    }

    /** Deletes files and folders (with everything inside) from Telegram. */
    suspend fun delete(files: List<DriveFile>, folders: List<String>, onStep: (Int) -> Unit) {
        val chatId = requireChat()
        val idx = _index.value
        val ids = LinkedHashSet<Long>()
        files.forEach { ids += it.messageId }
        for (folder in folders) {
            idx?.filesUnder(folder)?.forEach { ids += it.messageId }
            idx?.markers?.forEach { (id, p) -> if (DrivePaths.isSameOrInside(p, folder)) ids += id }
        }
        var done = 0
        for (batch in ids.chunked(100)) {
            send(TdApi.DeleteMessages(chatId, batch.toLongArray(), true))
            done += batch.size
            onStep(done)
        }
        _index.update { i -> i?.copy(files = i.files - ids, markers = i.markers - ids) }
        if (folders.isNotEmpty()) {
            val set = localFolders().filterNot { l -> folders.any { DrivePaths.isSameOrInside(l, it) } }.toSet()
            prefs.edit().putStringSet("folders", set).apply()
            _index.update { it?.copy(local = set) }
        }
    }
}
