package com.filex.app

import com.filex.app.core.apps.SystemPackages
import com.filex.app.core.fs.FileItem
import com.filex.app.core.fs.NaturalOrder
import com.filex.app.data.SortBy
import com.filex.app.data.SortOptions
import com.filex.app.ui.browser.sortFiles
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.sign
import kotlin.random.Random

/** Lists are sorted off the screen's thread and without making strings; the order has to be the one it always was. */
class FileSortTest {
    /** The plain way: numbers cut out and compared. */
    private fun plain(a: String, b: String): Int {
        var i = 0; var j = 0
        fun d(c: Char) = c in '0'..'9'
        while (i < a.length && j < b.length) {
            if (d(a[i]) && d(b[j])) {
                val x = a.substring(i).takeWhile(::d); val y = b.substring(j).takeWhile(::d)
                i += x.length; j += y.length
                val p = x.trimStart('0'); val q = y.trimStart('0')
                if (p.length != q.length) return p.length - q.length
                p.compareTo(q).let { if (it != 0) return it }
            } else {
                val c = a[i].lowercaseChar().compareTo(b[j].lowercaseChar())
                if (c != 0) return c
                i++; j++
            }
        }
        val r = (a.length - i) - (b.length - j)
        return if (r != 0) r else a.compareTo(b)
    }

    private val random = Random(7)
    private val letters = "aAbB0012.\u0130é"
    private fun name() = String(CharArray(random.nextInt(1, 9)) { letters[random.nextInt(letters.length)] })

    @Test fun namesCompareAsBefore() = repeat(200_000) {
        val a = name(); val b = name()
        assertEquals("$a / $b", plain(a, b).sign, NaturalOrder.compare(a, b).sign)
    }

    @Test fun everyWayToSort() {
        val items = List(3000) { val n = name() + it; FileItem("/x/$n", n, random.nextInt(4) == 0, random.nextLong(5), random.nextLong(5)) }
        for (by in listOf(SortBy.NAME, SortBy.SIZE, SortBy.DATE)) for (up in listOf(true, false)) for (folders in listOf(true, false)) {
            val byName = Comparator<FileItem> { a, b -> plain(a.name, b.name) }
            var c: Comparator<FileItem> = when (by) { SortBy.SIZE -> compareBy<FileItem> { it.size }.then(byName); SortBy.DATE -> compareBy<FileItem> { it.lastModified }.then(byName); else -> byName }
            if (!up) c = c.reversed()
            if (folders) c = compareBy<FileItem> { !it.isDirectory }.then(c)
            assertEquals("$by $up $folders", items.sortedWith(c), sortFiles(items, SortOptions(by, up, folders)))
        }
    }

    @Test fun packagesAreReadFromTheSystemsList() {
        val l = listOf("package:/system_ext/priv-app/AxSandbox/AxSandbox.apk=com.android.axion.sandbox", "package:/data/app/~~Zm9v==/org.x-YmFy==/base.apk=org.x", "", "Error: no", "package:broken")
        assertEquals(mapOf("com.android.axion.sandbox" to "/system_ext/priv-app/AxSandbox/AxSandbox.apk", "org.x" to "/data/app/~~Zm9v==/org.x-YmFy==/base.apk"), SystemPackages.parse(l))
        assertEquals(setOf("a.b", "c"), SystemPackages.names(listOf("package:a.b", " package:c ", "x")))
    }
}
