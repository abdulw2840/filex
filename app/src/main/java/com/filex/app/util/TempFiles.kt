package com.filex.app.util

import android.content.Context
import java.io.File

/**
 * filex's temporary copies (cache): files opened from places other apps can't read, converted documents,
 * TeleDrive previews. They are only ever for viewing, so they're swept at start, capped by size, and can be cleared
 * from Settings.
 */
object TempFiles {
    private const val DAY = 24 * 60 * 60 * 1000L
    private const val MB = 1024L * 1024

    /** Folders that only hold copies made for a single look: gone at the next start. */
    private val throwaway = listOf("open", "teledrive-share", "teledrive-share-out", "share", "localsend")
    private val loosePrefixes = listOf("apkicon_", "bundle_base_", "antisplit_", "ssaid_", "filex_dec_", "filex_open_", "filex_view_", "filex_live_", "filex_pages_", "install_", "PDFBox", "~PDFBox")

    private fun roots(ctx: Context) = listOfNotNull(ctx.cacheDir, ctx.externalCacheDir)

    /** At app start (background): removes what earlier sessions left behind and trims the kept caches. */
    fun sweep(ctx: Context) {
        val now = System.currentTimeMillis()
        for (root in roots(ctx)) {
            throwaway.forEach { FileTrees.delete(File(root, it)) }
            root.listFiles()?.filter { f -> loosePrefixes.any { f.name.startsWith(it) } }?.forEach { FileTrees.delete(it) }
            File(root, "incoming").listFiles()?.filter { now - it.lastModified() > DAY }?.forEach { FileTrees.delete(it) }
        }
        // Live editing's own copies of documents without unsaved work, from when filex was ended in the middle of it.
        File(ctx.filesDir, "live").listFiles()?.filter { !File(it, "draft.json").exists() && now - it.lastModified() > DAY }?.forEach { FileTrees.delete(it) }
        trim(File(ctx.cacheDir, "teledrive-open"), 300 * MB)
        com.filex.app.core.update.UpdateInstall.sweep(ctx)
        trim(File(ctx.cacheDir, "docs"), 500 * MB)
        trim(File(ctx.cacheDir, com.filex.app.ui.common.KEPT), 60 * MB)
    }

    /** Deletes the oldest entries of [dir] until it holds at most [maxBytes]; never [keep]. */
    fun trim(dir: File, maxBytes: Long, keep: File? = null) {
        val entries = dir.listFiles()?.sortedBy { it.lastModified() } ?: return
        var total = entries.sumOf { FileTrees.size(it) }
        for (e in entries) {
            if (total <= maxBytes) break
            if (keep != null && e.canonicalPath == keep.canonicalPath) continue
            total -= FileTrees.size(e)
            FileTrees.delete(e)
        }
    }

    /** Drops entries of [dir] not touched for [olderThanMs]. */
    fun dropOlderThan(dir: File, olderThanMs: Long) {
        val now = System.currentTimeMillis()
        dir.listFiles()?.filter { now - it.lastModified() > olderThanMs }?.forEach { FileTrees.delete(it) }
    }

    fun size(ctx: Context): Long = roots(ctx).sumOf { FileTrees.size(it) }

    /**
     * Clears everything that can be made again. Left alone: the decrypted copies of an unlocked vault (the vault
     * wipes those itself) and the web engine's own cache (cleared with "Clear browsing data").
     */
    fun clear(ctx: Context) {
        for (root in roots(ctx)) {
            root.listFiles()?.filter { it.name != com.filex.app.core.vault.Vault.VIEW && it.name != "WebView" && it.name != "image_cache" }?.forEach { FileTrees.delete(it) }
        }
        runCatching {
            val loader = coil3.SingletonImageLoader.get(ctx)
            loader.memoryCache?.clear()
            loader.diskCache?.clear()
        }
    }
}
