package com.filex.app.core.apps

import com.filex.app.core.fs.FileSystem
import com.filex.app.core.fs.PathUtils
import com.filex.app.core.ops.TaskContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import net.lingala.zip4j.io.outputstream.ZipOutputStream
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.CompressionMethod
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/** Backs up installed apps: single APK as .apk, split apps as an .apks bundle (base.apk + split_*.apk). */
object ApkExport {
    private fun safe(s: String) = s.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifEmpty { "app" }

    fun fileName(app: AppEntry) =
        safe("${app.label}_${app.versionName}") + if (app.isSplit) ".apks" else ".apk"

    suspend fun export(fs: FileSystem, apps: List<AppEntry>, destDir: String, task: TaskContext) {
        fs.mkdirs(destDir)
        task.setTotals(apps.sumOf { it.apks.size }, apps.sumOf { it.apkSize })
        task.touched(destDir)
        for (app in apps) {
            currentCoroutineContext().ensureActive()
            var name = fileName(app)
            if (fs.exists(PathUtils.join(destDir, name))) {
                name = PathUtils.uniqueName(destDir, name, false) { fs.exists(it) }
            }
            val target = PathUtils.join(destDir, name)
            try {
                fs.openWrite(target).use { out ->
                    if (!app.isSplit) {
                        copy(File(app.apks[0]).inputStream(), out, task)
                        task.step(app.label)
                    } else {
                        ZipOutputStream(out).use { zip ->
                            app.apks.forEachIndexed { i, apk ->
                                val entry = if (i == 0) "base.apk" else File(apk).name
                                // APKs are already compressed: store them (fast, and installers prefer it).
                                zip.putNextEntry(ZipParameters().apply {
                                    fileNameInZip = entry
                                    compressionMethod = CompressionMethod.STORE
                                    entrySize = File(apk).length()
                                })
                                copy(File(apk).inputStream(), zip, task, closeOut = false)
                                zip.closeEntry()
                                task.step("${app.label}: $entry")
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                runCatching { fs.deleteSingle(target) }
                if (e is kotlinx.coroutines.CancellationException) throw e
                task.warn("${app.label}: ${e.message}")
            }
        }
    }

    private suspend fun copy(input: InputStream, out: OutputStream, task: TaskContext, closeOut: Boolean = false) {
        val buf = ByteArray(256 * 1024)
        input.use {
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = it.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                task.progressBytes(n.toLong())
            }
        }
        if (closeOut) out.close()
    }
}
