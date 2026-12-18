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

    @Suppress("DEPRECATION")
    private fun load(context: Context, key: String, apkPath: String?): ImageBitmap? {
        cache.get(key)?.let { return it }
        val pm = context.packageManager
        val drawable = runCatching {
            if (apkPath != null) {
                val ai = pm.getPackageArchiveInfo(apkPath, 0)?.applicationInfo ?: return null
                ai.sourceDir = apkPath
                ai.publicSourceDir = apkPath
                ai.loadIcon(pm)
            } else pm.getApplicationIcon(key)
        }.getOrNull() ?: return null
        val px = (48 * context.resources.displayMetrics.density).toInt().coerceAtLeast(48)
        val bmp = runCatching { drawable.toBitmap(px, px).asImageBitmap() }.getOrNull() ?: return null
        cache.put(key, bmp)
        return bmp
    }

    @Composable
    fun forPackage(pkg: String): ImageBitmap? {
        val ctx = LocalContext.current
        return produceState(cache.get(pkg), pkg) { value = withContext(Dispatchers.IO) { load(ctx, pkg, null) } }.value
    }

    @Composable
    fun forApk(path: String, modified: Long): ImageBitmap? {
        val ctx = LocalContext.current
        val key = "apk:$path:$modified"
        return produceState(cache.get(key), key) { value = withContext(Dispatchers.IO) { load(ctx, key, path) } }.value
    }
}
