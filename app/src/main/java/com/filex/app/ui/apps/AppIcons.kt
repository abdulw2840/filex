package com.filex.app.ui.apps

import android.content.Context
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Icons for installed packages and for .apk files, decoded off the main thread and cached. */
object AppIcons {
    /** Sized by memory (8 MB), not count: 300 icons could hold ~25 MB on a sharp screen. */
    private val cache = object : LruCache<String, ImageBitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }

    /** A fling past hundreds of APKs reads a few at a time; those that are gone from the screen by then aren't read at all. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val few = Dispatchers.IO.limitedParallelism(4)

    @Suppress("DEPRECATION")
    private fun load(context: Context, key: String, apkPath: String?): ImageBitmap? {
        cache.get(key)?.let { return it }
        // An .apk only root / Shizuku can read (Android/data…): read from a short-lived copy in cache.
        var temp: java.io.File? = null
        val path = if (apkPath == null || java.io.File(apkPath).canRead()) apkPath else {
            temp = copyForIcon(context, apkPath) ?: return null
            temp.path
        }
        try { return loadFrom(context, key, path) } finally { temp?.delete() }
    }

    private fun copyForIcon(context: Context, apk: String): java.io.File? = runCatching {
        val fs = (context.applicationContext as com.filex.app.FilexApp).graph.fs
        if ((fs.stat(apk)?.size ?: Long.MAX_VALUE) > 80L * 1024 * 1024) return null
        val out = java.io.File(context.cacheDir, "apkicon_${System.nanoTime()}.apk")
        try { fs.openRead(apk).use { i -> out.outputStream().use { o -> i.copyTo(o, 256 * 1024) } }; out } catch (e: Exception) { out.delete(); null }
    }.getOrNull()

    private fun loadFrom(context: Context, key: String, apkPath: String?): ImageBitmap? {
        val pm = context.packageManager
        val drawable = runCatching {
            if (apkPath != null) {
                val ai = pm.getPackageArchiveInfo(apkPath, 0)?.applicationInfo ?: return null
                ai.sourceDir = apkPath
                ai.publicSourceDir = apkPath
                ai.loadIcon(pm)
            } else runCatching { pm.getApplicationIcon(key) }.getOrElse {
                // Hidden from filex by the system: from its APK instead.
                val apk = com.filex.app.core.apps.AppRepository.concealedApk(key) ?: return null
                pm.getPackageArchiveInfo(apk, 0)?.applicationInfo?.apply { sourceDir = apk; publicSourceDir = apk }?.loadIcon(pm) ?: return null
            }
        }.getOrNull() ?: return null
        val px = (48 * context.resources.displayMetrics.density).toInt().coerceAtLeast(48)
        val bmp = runCatching { drawable.toBitmap(px, px).asImageBitmap() }.getOrNull() ?: return null
        cache.put(key, bmp)
        return bmp
    }

    @Composable
    fun forPackage(pkg: String): ImageBitmap? {
        val ctx = LocalContext.current
        return produceState(cache.get(pkg), pkg) { value = cache.get(pkg) ?: withContext(few) { load(ctx, pkg, null) } }.value
    }

    @Composable
    fun forApk(path: String, modified: Long): ImageBitmap? {
        val ctx = LocalContext.current
        val key = "apk:$path:$modified"
        return produceState(cache.get(key), key) { value = cache.get(key) ?: withContext(few) { load(ctx, key, path) } }.value
    }
}
