package com.filex.app

import com.filex.app.core.apps.CorePackages
import com.filex.app.core.apps.CorePackages.Action
import com.filex.app.core.cleaner.CleanCategory
import com.filex.app.core.cleaner.CleanItem
import com.filex.app.core.cleaner.Cleaner
import com.filex.app.core.cleaner.CopyCheck
import com.filex.app.data.SettingsBackup
import com.filex.app.util.Shortcuts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The guards added after the 2026-12-23 audit: shortcuts, core apps, backups, duplicates. */
class SafetyGuardsTest {

    // ------------------------------------------------------------------ shortcuts

    private val key = ByteArray(32) { it.toByte() }

    @Test
    fun shortcutSignatureOnlyMatchesItsOwnPath() {
        val sig = Shortcuts.mac(key, "/storage/emulated/0/Download/a.pdf")
        assertTrue(Shortcuts.matches(key, "/storage/emulated/0/Download/a.pdf", sig))
        assertFalse(Shortcuts.matches(key, "/data/data/com.other/databases/secret.db", sig))
        assertFalse(Shortcuts.matches(key, "/storage/emulated/0/Download/a.pdf ", sig))
    }

    @Test
    fun shortcutSignatureNeedsThisInstallsKey() {
        val sig = Shortcuts.mac(key, "/storage/emulated/0/x")
        val otherKey = ByteArray(32) { (it + 1).toByte() }
        assertFalse(Shortcuts.matches(otherKey, "/storage/emulated/0/x", sig))
        assertFalse(Shortcuts.matches(key, "/storage/emulated/0/x", ByteArray(0)))
    }

    // ------------------------------------------------------------------ core apps

    @Test
    fun coreSystemAppsAreNeverFrozenHiddenOrRemoved() {
        for (a in listOf(Action.FREEZE, Action.HIDE, Action.REMOVE)) {
            assertNotNull(CorePackages.reason("com.android.systemui", a))
            assertNotNull(CorePackages.reason("com.android.settings", a))
            assertNotNull(CorePackages.reason("com.google.android.permissioncontroller", a))
        }
        // Clearing System UI's data is harmless: only the data stores are protected from that.
        assertNull(CorePackages.reason("com.android.systemui", Action.CLEAR_DATA))
        assertNotNull(CorePackages.reason("com.android.providers.telephony", Action.CLEAR_DATA))
        assertNotNull(CorePackages.reason("com.android.providers.contacts", Action.CLEAR_DATA))
    }

    @Test
    fun rootAndShizukuStayReachableButCanBeUninstalled() {
        assertNotNull(CorePackages.reason("com.topjohnwu.magisk", Action.FREEZE))
        assertNotNull(CorePackages.reason("moe.shizuku.privileged.api", Action.HIDE))
        assertNull(CorePackages.reason("moe.shizuku.privileged.api", Action.REMOVE))
    }

    @Test
    fun ordinaryAppsAreNotBlocked() {
        for (a in Action.entries) assertNull(CorePackages.reason("com.example.notes", a))
    }

    // ------------------------------------------------------------------ settings backup folders

    private val internal = "/storage/emulated/0"
    private fun folder(raw: String) = SettingsBackup.storageFolder(raw, internal) { it.lowercase().contains("/android/data/com.filex.app") }

    @Test
    fun backupFoldersMustBeOnPhoneStorage() {
        assertEquals("/storage/emulated/0/Download", folder("/storage/emulated/0/Download/"))
        assertEquals("/storage/emulated/0/LocalSend", folder("/sdcard/LocalSend"))
        assertEquals("/storage/1A2B-3C4D/Files", folder("/storage/1A2B-3C4D/Files"))
        assertNull(folder("/data/data/com.filex.app/shared_prefs"))
        assertNull(folder("/storage/emulated/0/../../data/data/com.filex.app"))
        assertNull(folder("/storage/emulated/0/./Download"))
        assertNull(folder("/storage/emulated//0/Download"))
        assertNull(folder("/storage/emulated/0/Down\nload"))
        assertNull(folder("/storage/emulated/0/Android/data/com.filex.app/files"))
        assertNull(folder("Download"))
    }

    // ------------------------------------------------------------------ duplicates

    private fun dupe(path: String, keep: Boolean = false, group: Int = 1) =
        CleanItem(path, 100, CleanCategory.DUPLICATES, group = group, keep = keep)

    private val a = dupe("/storage/emulated/0/a.jpg", keep = true)
    private val b = dupe("/storage/emulated/0/DCIM/b.jpg")
    private val c = dupe("/storage/emulated/0/Download/c.jpg")
    private val all = listOf(a, b, c)

    @Test
    fun anUntickedCopyStaysSoTickedOnesGo() {
        val (go, kept) = Cleaner.keepLastCopies(listOf(b, c), all) { CopyCheck.SAME }
        assertEquals(listOf(b, c), go)
        assertTrue(kept.isEmpty())
    }

    @Test
    fun tickingEveryCopyKeepsTheKeptOne() {
        val (go, kept) = Cleaner.keepLastCopies(listOf(a, b, c), all) { CopyCheck.SAME }
        assertEquals(listOf(b, c), go)
        assertEquals(listOf(a), kept)
    }

    @Test
    fun aKeptCopyGoneSinceTheScanMeansATickedOneStays() {
        val (go, kept) = Cleaner.keepLastCopies(listOf(b, c), all) { if (it == a) CopyCheck.GONE else CopyCheck.SAME }
        assertEquals(1, go.size)
        assertEquals(1, kept.size)
        assertFalse(go.first() == kept.first())
    }

    @Test
    fun aChangedCopyIsNeverDeleted() {
        val (go, kept) = Cleaner.keepLastCopies(listOf(b, c), all) { if (it == c) CopyCheck.CHANGED else CopyCheck.SAME }
        assertEquals(listOf(b), go)
        assertEquals(listOf(c), kept)
    }

    @Test
    fun aCopyAlreadyGoneIsDroppedQuietly() {
        val (go, kept) = Cleaner.keepLastCopies(listOf(b), all) { if (it == b) CopyCheck.GONE else CopyCheck.SAME }
        assertTrue(go.isEmpty())
        assertTrue(kept.isEmpty())
    }

    @Test
    fun otherCategoriesPassThrough() {
        val junk = CleanItem("/storage/emulated/0/x.log", 10, CleanCategory.JUNK)
        val (go, kept) = Cleaner.keepLastCopies(listOf(junk, a, b, c), all) { CopyCheck.SAME }
        assertEquals(listOf(junk, b, c), go)
        assertEquals(listOf(a), kept)
    }
}
