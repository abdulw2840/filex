package com.filex.app.core.net

import android.content.Context
import java.io.File

/**
 * What the SSH library needs on Android before its first use (from its Android notes): there's no user name, home
 * or working folder as on a computer, and Android's built-in "BC" crypto provider is a stripped-down one it must
 * not try to use.
 */
object SshSetup {
    @Volatile private var done = false

    fun android(context: Context) {
        if (done) return
        synchronized(this) {
            if (done) return
            val home = File(context.filesDir, "net").apply { mkdirs() }.toPath()
            System.setProperty("org.apache.sshd.security.provider.BC.enabled", "false")
            org.apache.sshd.common.util.OsUtils.setAndroid(true)
            org.apache.sshd.common.util.OsUtils.setCurrentUser("filex")
            org.apache.sshd.common.util.OsUtils.setCurrentWorkingDirectoryResolver { home }
            org.apache.sshd.common.util.io.PathUtils.setUserHomeFolderResolver { home }
            done = true
        }
    }
}
