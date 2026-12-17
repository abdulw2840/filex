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
            val files = paths.flatMap { p -> File(p).walkTopDown().filter { it.isFile }.toList() }
            setTotals(files.size, files.sumOf { it.length() })
            vault.working {
                for (f in files) {
                    currentCoroutineContext().ensureActive()
                    status(f.name)
                    try {
                        runInterruptible { vault.add(f) { progressBytes(it) } }
                        if (!f.delete()) warn("${f.name}: locked in the vault, but the original couldn't be removed")
                        touched(f.parent ?: "/")
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        warn("${f.name}: ${e.message}")
                    }
                    step(f.name)
                }
            }
            // Folders that are now empty go too; then the gallery forgets the removed files.
            paths.map(::File).filter { it.isDirectory }.forEach { d ->
                d.walkBottomUp().filter { it.isDirectory && it.list()?.isEmpty() == true }.forEach { it.delete() }
            }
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
                for (item in items) {
                    currentCoroutineContext().ensureActive()
                    status(item.name)
                    val dir = toDir?.let(::File) ?: File(item.origin).parentFile ?: File(toDir ?: "/")
                    try {
                        dir.mkdirs()
                        val dest = DriveTasks.freeName(dir, item.name)
                        runInterruptible { vault.extract(item, dest) { progressBytes(it) } }
                        written += dest.path
                        touched(dir.path)
                        if (!keep) vault.remove(listOf(item.id))
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        warn("${item.name}: ${e.message}")
                    }
                    step(item.name)
                }
            }
            MediaScannerConnection.scanFile(app, written.toTypedArray(), null, null)
        }
    }

    /** Decrypts one item into app-private cache for viewing; wiped when the vault locks. */
    fun open(item: VaultItem, onReady: (String) -> Unit): Long? {
        val out = File(vault.viewDir(), "${item.id}/${item.name}")
        if (out.isFile && out.length() == item.size) { onReady(out.path); return null }
        return ops.custom(OpKind.VAULT_OUT, item.name, null, origin = "vault") {
            setTotals(1, item.size)
            vault.working { runInterruptible { vault.extract(item, out) { progressBytes(it) } } }
            step(item.name)
            onReady(out.path)
        }
    }
}
