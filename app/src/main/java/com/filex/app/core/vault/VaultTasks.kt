package com.filex.app.core.vault

import android.content.Context
import android.media.MediaScannerConnection
import com.filex.app.core.ops.OpKind
import com.filex.app.core.ops.OperationManager
import com.filex.app.core.teledrive.DriveTasks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import java.io.File

/** Vault work as filex tasks (progress, notification, cancel). */
class VaultTasks(private val app: Context, private val vault: Vault, private val ops: OperationManager) {

    /** Encrypts files (folders: everything inside) into the vault and removes the originals. */
    fun moveIn(paths: List<String>): Long {
        val title = if (paths.size == 1) File(paths.first()).name else "${paths.size} items"
        return ops.custom(OpKind.VAULT_IN, title, "Vault", origin = "vault") {
            status("Counting…")
            // Folder shortcuts (symlinks) aren't followed: they used to pull in, and then delete, files
            // from wherever the shortcut pointed.
            val files = paths.flatMap { p -> com.filex.app.util.FileTrees.walk(File(p)).filter { it.isFile } }
            setTotals(files.size, files.sumOf { it.length() })
            vault.working {
                // Encrypted files are recorded in the index in batches; originals are deleted only after
                // the index that lists them is safely written.
                val done = ArrayList<Pair<File, VaultItem>>()
                var savedAt = System.currentTimeMillis()
                fun commit() {
                    if (done.isEmpty()) return
                    vault.saveWith(done.map { it.second })
                    for ((f, item) in done) {
                        // Changed while it was being encrypted (still being written by another app): the newer one stays.
                        if (f.length() != item.size || f.lastModified() != item.modified) {
                            warn("${f.name}: it changed meanwhile, so the original was kept too")
                            continue
                        }
                        if (!f.delete()) warn("${f.name}: locked in the vault, but the original couldn't be removed")
                        touched(f.parent ?: "/")
                    }
                    done.clear()
                    savedAt = System.currentTimeMillis()
                }
                try {
                    for (f in files) {
                        currentCoroutineContext().ensureActive()
                        status(f.name)
                        try {
                            done += f to runInterruptible { vault.add(f, save = false) { progressBytes(it) } }
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                            warn("${f.name}: ${e.message}")
                        }
                        step(f.name)
                        if (done.size >= 40 || System.currentTimeMillis() - savedAt > 3000) commit()
                    }
                } finally {
                    commit()
                }
            }
            // Folders that are now empty go too (children first); then the gallery forgets the removed files.
            paths.map(::File).filter { it.isDirectory }.forEach { d ->
                com.filex.app.util.FileTrees.walk(d).asReversed().forEach { if (it.isDirectory && it.list()?.isEmpty() == true) it.delete() }
            }
            // Nothing of what's hidden now may be seen elsewhere: previews of videos go, the others are made again.
            if (files.isNotEmpty()) com.filex.app.util.FileTrees.delete(File(app.cacheDir, com.filex.app.ui.common.KEPT))
            MediaScannerConnection.scanFile(app, files.map { it.path }.toTypedArray(), null, null)
        }
    }

    /**
     * Decrypts items. [toDir] null = back where each came from, and out of the vault (Restore).
     * With [toDir] and [keep] = true it's an Export: a copy, the vault keeps its own.
     */
    fun takeOut(items: List<VaultItem>, toDir: String?, keep: Boolean): Long {
        val title = items.singleOrNull()?.name ?: "${items.size} items"
        return ops.custom(OpKind.VAULT_OUT, title, toDir ?: "original folders", origin = "vault") {
            setTotals(items.size, items.sumOf { it.size })
            val written = ArrayList<String>()
            vault.working {
                // Back on the storage for certain. They leave the vault a few at a time: its list is written anew each time.
                val back = ArrayList<String>()
                var since = System.currentTimeMillis()
                fun commit() { if (back.isNotEmpty()) vault.remove(back.toList()); back.clear(); since = System.currentTimeMillis() }
                try { for (item in items) {
                    currentCoroutineContext().ensureActive()
                    status(item.name)
                    val dir = toDir?.let(::File) ?: restoreDir(item.origin)
                    try {
                        dir.mkdirs()
                        val dest = DriveTasks.freeName(dir, item.name)
                        val free = dir.usableSpace
                        if (free in 1 until item.size + com.filex.app.core.fs.SpaceGuard.RESERVE) throw java.io.IOException("not enough free space there (${com.filex.app.util.Format.size(item.size)} needed)")
                        runInterruptible { vault.extract(item, dest, forGood = !keep) { progressBytes(it) } }
                        written += dest.path
                        touched(dir.path)
                        if (!keep) { back += item.id; if (back.size >= 40 || System.currentTimeMillis() - since > 3000) commit() }
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        warn("${item.name}: ${e.message}")
                    }
                    step(item.name)
                } } finally { commit() }
            }
            MediaScannerConnection.scanFile(app, written.toTypedArray(), null, null)
        }
    }

    /**
     * Where Restore puts an item: its old folder when that can still be written. A raw SD-card path
     * (/mnt/media_rw/ID/…) becomes the normal /storage/ID/… one; if the card or folder is gone, the file
     * goes to "Download/Restored from vault" instead of failing.
     */
    private fun restoreDir(origin: String): File {
        val parent = File(origin.replaceFirst(Regex("^/mnt/media_rw/"), "/storage/")).parentFile
        if (parent != null && (parent.isDirectory || parent.mkdirs()) && parent.canWrite()) return parent
        return File(com.filex.app.core.fs.StorageRoots.internal, "Download/Restored from vault")
    }

    /** Decrypts one item into app-private cache for viewing; wiped when the vault locks. */
    fun open(item: VaultItem, onReady: (String) -> Unit): Long? {
        // The name comes from the vault's index: never let it name another folder.
        val safeName = item.name.replace(Regex("[/\\\\\u0000]"), "_").let { if (it == "." || it == ".." || it.isBlank()) "file" else it }
        val safeId = item.id.replace(Regex("[^A-Za-z0-9_.-]"), "_").let { if (it == "." || it == ".." || it.isBlank()) "item" else it }
        val out = File(vault.viewDir(), "$safeId/$safeName")
        if (out.isFile && out.length() == item.size) { onReady(out.path); return null }
        // A second tap while this item is still being decrypted does nothing.
        val running = opening[item.id]
        if (running != null && ops.tasks.value.any { it.id == running && it.isActive }) return null
        val id = ops.custom(OpKind.VAULT_OUT, item.name, null, origin = "vault") {
            setTotals(1, item.size)
            vault.working { runInterruptible { vault.extractForView(item, out) { progressBytes(it) } } }
            step(item.name)
            if (vault.unlocked.value) onReady(out.path)
        }
        opening[item.id] = id
        return id
    }

    /** Item id -> the task decrypting it for viewing. */
    private val opening = java.util.concurrent.ConcurrentHashMap<String, Long>()
}
