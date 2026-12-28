package com.filex.app

import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.filex.app.core.apps.AppRepository
import com.filex.app.core.apps.SystemPackages
import com.filex.app.core.fs.FileItem
import com.filex.app.core.fs.FileTypes
import com.filex.app.data.SortBy
import com.filex.app.data.SortOptions
import com.filex.app.ui.browser.sortFiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppListTest {
    /** What decides whether an app's data is "left over" knows every app there is, without root. */
    @Test fun theSystemsListIsComplete() {
        val listed = SystemPackages.listed()
        @Suppress("DEPRECATION") val known = Samples.ctx.packageManager.getInstalledPackages(PackageManager.MATCH_UNINSTALLED_PACKAGES).map { it.packageName }
        assertEquals("missing", emptyList<String>(), known.filter { it !in listed })
        assertTrue(listed.getValue(Samples.ctx.packageName).endsWith(".apk"))
    }

    @Test fun nobodyIsHiddenHere() {
        val all = AppRepository.load(Samples.ctx)
        assertTrue(all.none { it.concealed }); assertTrue(all.any { it.system }); assertEquals(all.size, all.map { it.pkg }.toSet().size)
    }

    @Test fun byKindAndQuickly() {
        val ext = listOf("jpg", "PDF", "zip", "kt", "mp3", "", "apk")
        val items = List(10_000) { i -> val n = "File ${(i * 7919) % 10_000}.${ext[i % ext.size]}"; FileItem("/x/$n", n, i % 50 == 0, i.toLong(), 0) }
        val from = SystemClock.elapsedRealtime()
        val out = sortFiles(items, SortOptions(SortBy.TYPE))
        android.util.Log.i("filex", "10000 files by kind: ${SystemClock.elapsedRealtime() - from} ms")
        assertEquals(items.toSet(), out.toSet())
        val files = out.dropWhile { it.isDirectory }
        assertTrue(files.none { it.isDirectory })
        val kinds = files.map { FileTypes.kindOf(it).ordinal }
        assertEquals(kinds.sorted(), kinds)
    }
}
