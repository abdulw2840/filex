package com.filex.app

import com.filex.app.core.apps.ApkBundle
import com.filex.app.core.apps.ApkExport
import com.filex.app.core.apps.AppEntry
import com.filex.app.core.apps.AppState
import com.filex.app.core.apps.BundlePart
import com.filex.app.core.fs.LocalFileSystem
import com.filex.app.core.ops.OpKind
import com.filex.app.core.ops.OperationManager
import com.filex.app.core.ops.TaskStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class AppsTest {
    @Test fun exportSplitAppThenReadAsBundle() {
        val root = Files.createTempDirectory("filex-apps").toFile()
        try {
            val base = File(root, "base.apk").apply { writeText("BASE") }
            val abi = File(root, "split_config.arm64_v8a.apk").apply { writeText("ABI") }
            val lang = File(root, "split_config.en.apk").apply { writeText("EN") }
            val app = AppEntry(
                "com.example", "Example", "1.0", 1, false, true, AppState.INSTALLED,
                listOf(base.path, abi.path, lang.path), 11, 0, 0, 34, null,
            )
            val fs = LocalFileSystem()
            val ops = OperationManager(fs, CoroutineScope(SupervisorJob() + Dispatchers.Default)) {}
            val dest = File(root, "out").path
            val done = runBlocking {
                withTimeout(10_000) {
                    val d = async { ops.finished.first() }
                    yield()
                    ops.custom(OpKind.EXPORT, "Example", dest) { ApkExport.export(fs, listOf(app), dest, this) }
                    d.await()
                }
            }
            assertEquals(TaskStatus.Done, done.status)
            val apks = File(dest, "Example_1.0.apks")
            assertTrue(apks.exists())

            val bundle = ApkBundle.read(apks)
            assertTrue(bundle.isBundle)
            assertEquals(BundlePart.Kind.BASE, bundle.parts.first { it.name == "base.apk" }.kind)
            assertEquals(BundlePart.Kind.SPLIT_ABI, bundle.parts.first { it.name == abi.name }.kind)
            assertEquals(BundlePart.Kind.SPLIT_LANG, bundle.parts.first { it.name == lang.name }.kind)
            assertEquals("ABI", bundle.open(bundle.parts.first { it.name == abi.name }).use { it.readBytes().decodeToString() })
        } finally {
            root.deleteRecursively()
        }
    }
}
