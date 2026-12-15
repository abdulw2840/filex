package com.filex.app

import android.content.Context
import com.filex.app.core.fs.FileSystem
import com.filex.app.core.fs.LocalFileSystem
import com.filex.app.core.ops.OperationManager
import com.filex.app.core.ops.OperationService
import com.filex.app.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob

/**
 * Hand-written dependency container (no DI framework needed at this size).
 * Future backends (RootFileSystem via libsu, Shizuku, archives, TeleDrive) get wired here.
 */
class AppGraph(context: Context) {
    private val app = context.applicationContext
    val appScope = CoroutineScope(SupervisorJob())
    val settings = SettingsRepository(app)
    val fs: FileSystem = LocalFileSystem()
    val operations = OperationManager(fs, appScope) { OperationService.start(app) }
}
