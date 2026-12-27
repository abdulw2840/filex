package com.filex.app

import android.content.Context
import com.filex.app.core.archive.ArchiveFileSystem
import com.filex.app.core.fs.FileSystem
import com.filex.app.core.fs.LocalFileSystem
import com.filex.app.core.fs.RootFileSystem
import com.filex.app.core.fs.RoutingFileSystem
import com.filex.app.core.ops.OperationManager
import com.filex.app.core.ops.OperationService
import com.filex.app.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Hand-written dependency container (no DI framework needed at this size).
 * Future backends (RootFileSystem via libsu, Shizuku, archives, TeleDrive) get wired here.
 */
class AppGraph(context: Context) {
    private val app = context.applicationContext
    /** Background work that outlives screens. A stray failure in it (a settings write on a full disk) is logged, not fatal. */
    val appScope = CoroutineScope(
        SupervisorJob() + kotlinx.coroutines.Dispatchers.Default +
            kotlinx.coroutines.CoroutineExceptionHandler { _, e -> android.util.Log.w("filex", "Background work failed", e) },
    )
    val settings = SettingsRepository(app)
    val root = RootFileSystem()

    /** Mirrors the "Root access" setting; read on every routed call, so it must be cheap. */
    @Volatile var rootEnabled = false

    val archives = ArchiveFileSystem { app.cacheDir }

    val shizukuFs = com.filex.app.core.fs.ShizukuFileSystem()

    /** Saved FTP / FTPS / SFTP servers (passwords sealed by the Keystore), and the questions their connections ask. */
    val remoteStore by lazy { com.filex.app.core.net.RemoteStore(app).also { s -> s.onChanged = { id -> remoteFsOrNull?.disconnect(id) } } }
    val remotePrompt = com.filex.app.core.net.RemotePrompt()
    @Volatile private var remoteFsOrNull: com.filex.app.core.net.RemoteFileSystem? = null
    /** The servers as folders under /~servers; the SSH library is set up for Android on first use. */
    val remoteFs: com.filex.app.core.net.RemoteFileSystem by lazy {
        com.filex.app.core.net.SshSetup.android(app)
        com.filex.app.core.net.RemoteFileSystem(remoteStore, remotePrompt).also { remoteFsOrNull = it }
    }
    /** Servers just disconnected or removed: a pane still showing one goes back to this phone. */
    val serversLeft = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 16)
    /** "Disconnect", or the server was removed. Not on the main thread. */
    fun leaveServer(id: String) { remoteFs.leave(id); serversLeft.tryEmit(id) }

    /** "Share this phone": FTP / SFTP servers on this phone, run by a foreground service while on. */
    // Sharing runs the SSH library too: it needs the same Android setup first, whichever is used first.
    val share by lazy { com.filex.app.core.net.SshSetup.android(app); com.filex.app.core.net.share.Share(app) }

    val fs: FileSystem = RoutingFileSystem(LocalFileSystem(), root, archives, { rootEnabled }, shizukuFs, remote = { remoteFs })

    init {
        com.filex.app.core.apps.RootShell.allowed = { rootEnabled }
        appScope.launch { settings.settings.map { it.rootEnabled }.distinctUntilChanged().collect { rootEnabled = it } }
    }
    val operations = OperationManager(fs, appScope) { OperationService.start(app) }

    /** Telegram storage; TDLib only starts when TeleDrive is first used. */
    val teleDrive by lazy { com.filex.app.core.teledrive.TeleDrive(app, appScope) }
    val localSend by lazy { com.filex.app.core.localsend.LocalSend(app, operations) }
    val terminals by lazy { com.filex.app.core.terminal.Terminals(app) }
    val downloads by lazy { com.filex.app.core.download.Downloads(app, operations, appScope) }
    val recycleBin by lazy { com.filex.app.core.trash.RecycleBin(app) }
    val vault by lazy { com.filex.app.core.vault.Vault(app) }
    val vaultTasks by lazy { com.filex.app.core.vault.VaultTasks(app, vault, operations) }
    val driveTasks by lazy { com.filex.app.core.teledrive.DriveTasks(app, teleDrive, operations) }
}
