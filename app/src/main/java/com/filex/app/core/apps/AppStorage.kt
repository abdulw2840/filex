package com.filex.app.core.apps

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.content.Context
import android.os.Process
import android.os.storage.StorageManager

/** App / data / cache sizes of an installed app (needs "Usage access"). */
object AppStorage {
    data class Sizes(val app: Long, val data: Long, val cache: Long)

    fun granted(ctx: Context): Boolean = runCatching {
        val ops = ctx.getSystemService(AppOpsManager::class.java)
        @Suppress("DEPRECATION")
        val mode = if (android.os.Build.VERSION.SDK_INT >= 29) ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        else ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        mode == AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    fun sizes(ctx: Context, pkg: String): Sizes? = runCatching {
        val s = ctx.getSystemService(StorageStatsManager::class.java).queryStatsForPackage(StorageManager.UUID_DEFAULT, pkg, Process.myUserHandle())
        Sizes(s.appBytes, s.dataBytes, s.cacheBytes)
    }.getOrNull()
}
