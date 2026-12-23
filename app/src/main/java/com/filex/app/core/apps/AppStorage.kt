package com.filex.app.core.apps

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.content.Context
import android.os.Process
import android.os.storage.StorageManager

/**
 * Data and cache sizes of an installed app. Like a root manager should: root reads them straight from the disk,
 * else Shizuku asks Android's own disk statistics, else (no root, no Shizuku) the "Usage access" permission is
 * the only way and the user is asked for it.
 */
object AppStorage {
    data class Sizes(val app: Long, val data: Long, val cache: Long)

    /** [needsUsageAccess]: no sizes, and no root or Shizuku to get them with: only the permission can help. */
    data class Result(val sizes: Sizes?, val needsUsageAccess: Boolean)

    /** Blocking (runs shell commands). */
    fun load(ctx: Context, pkg: String): Result {
        val s = sizes(ctx, pkg)
        return Result(s, s == null && !RootShell.available() && !RootShell.hasShizuku() && !granted(ctx))
    }

    // ------------------------------------------------------------------ root

    /** Exact sizes from the disk: the app's data folder, its folder in Android/data, and the cache folders in both. */
    private fun rootSizes(pkg: String): Sizes? {
        if (pkg.isEmpty() || pkg.startsWith(".") || pkg.any { !(it.isLetterOrDigit() || it == '.' || it == '_') }) return null
        val u = runCatching { Process.myUserHandle().hashCode() }.getOrDefault(0)
        val internal = "/data/user/$u/$pkg"
        val external = "/data/media/$u/Android/data/$pkg"
        val paths = listOf(internal, external, "$internal/cache", "$internal/code_cache", "$external/cache")
        val r = RootShell.run(paths.joinToString("; ") { "du -sk '$it' 2>/dev/null" })
        val kb = HashMap<String, Long>()
        for (line in r.out) {
            val n = line.substringBefore('\t').trim().toLongOrNull() ?: continue
            kb[line.substringAfter('\t').trim()] = n * 1024
        }
        if (internal !in kb && external !in kb) return null
        val data = (kb[internal] ?: 0L) + (kb[external] ?: 0L)
        val cache = (kb["$internal/cache"] ?: 0L) + (kb["$internal/code_cache"] ?: 0L) + (kb["$external/cache"] ?: 0L)
        return Sizes(0, data, cache)
    }

    // ------------------------------------------------------------------ Shizuku

    /** From "dumpsys diskstats", which the ADB shell user may run. Android refreshes it now and then, so it can lag a little. */
    private fun shizukuSizes(pkg: String): Sizes? {
        val out = RootShell.shizukuExec("dumpsys diskstats").out.joinToString("\n")
        fun list(vararg labels: String): List<String>? = labels.firstNotNullOfOrNull { l ->
            Regex("$l: \\[(.*?)\\]", RegexOption.DOT_MATCHES_ALL).find(out)?.groupValues?.get(1)?.split(',')?.map { it.trim().trim('"') }
        }
        val names = list("Package Names") ?: return null
        val i = names.indexOf(pkg).takeIf { it >= 0 } ?: return null
        val data = list("App Data Size List", "App Data Sizes")?.getOrNull(i)?.toLongOrNull() ?: return null
        val cache = list("App Cache Size List", "Cache Sizes", "App Cache Sizes")?.getOrNull(i)?.toLongOrNull() ?: 0L
        // Android lists data without its cache; the other ways count the cache as part of the data.
        return Sizes(list("App Size List", "App Sizes")?.getOrNull(i)?.toLongOrNull() ?: 0L, data + cache, cache)
    }

    /** Sum of every app's cache, from the same disk statistics (Shizuku). Null when Android doesn't list them. */
    fun shizukuTotalCache(): Long? {
        val out = RootShell.shizukuExec("dumpsys diskstats").out.joinToString("\n")
        val body = listOf("App Cache Size List", "Cache Sizes", "App Cache Sizes").firstNotNullOfOrNull { l ->
            Regex("$l: \\[(.*?)\\]", RegexOption.DOT_MATCHES_ALL).find(out)?.groupValues?.get(1)
        } ?: return null
        val nums = body.split(',').mapNotNull { it.trim().trim('"').toLongOrNull() }
        return if (nums.isEmpty()) null else nums.sum()
    }

    fun granted(ctx: Context): Boolean = runCatching {
        val ops = ctx.getSystemService(AppOpsManager::class.java)
        @Suppress("DEPRECATION")
        val mode = if (android.os.Build.VERSION.SDK_INT >= 29) ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        else ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        mode == AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    fun sizes(ctx: Context, pkg: String): Sizes? {
        if (RootShell.available()) runCatching { rootSizes(pkg) }.getOrNull()?.let { return it }
        if (RootShell.hasShizuku()) runCatching { shizukuSizes(pkg) }.getOrNull()?.let { return it }
        return runCatching {
            val s = ctx.getSystemService(StorageStatsManager::class.java).queryStatsForPackage(StorageManager.UUID_DEFAULT, pkg, Process.myUserHandle())
            Sizes(s.appBytes, s.dataBytes, s.cacheBytes)
        }.getOrNull()
    }
}
