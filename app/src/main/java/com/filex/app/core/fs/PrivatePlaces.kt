package com.filex.app.core.fs

import java.io.File
import java.nio.file.Files
import java.text.Normalizer
import java.util.Locale

/**
 * filex's own places on shared storage: the vault, the recycle bin and its folders under Android/. Other devices and
 * other apps never get at them through filex.
 *
 * Android's storage treats many spellings as the same name: capitals, look-alike letters ("ﬁ" for "fi"), invisible
 * characters, a dot at the end, and FAT's short names (FILEX_~1). They're all recognised here.
 */
object PrivatePlaces {
    const val PACKAGE = "com.filex.app"
    private val names = setOf(".filex_vault", ".filex_trash")
    private val appFolders = setOf("data", "obb", "media")

    /** True when [path] is one of filex's places, or anything inside one. */
    fun isPrivate(path: String): Boolean {
        val parts = path.split('/').filter { it.isNotEmpty() }
        val folded = parts.map(::fold)
        if (folded.any { it in names }) return true
        for (i in 0..folded.size - 3) {
            if (folded[i] == "android" && folded[i + 1] in appFolders && folded[i + 2] == PACKAGE) return true
        }
        // A short name says nothing about the long one: ask the storage whether it's the same folder.
        if (parts.any { '~' in it }) {
            var at = File("/")
            for ((i, p) in parts.withIndex()) {
                val here = File(at, p)
                if ('~' in p) {
                    if (names.any { same(here, File(at, it)) }) return true
                    if (i >= 2 && folded[i - 1] in appFolders && folded[i - 2] == "android" && same(here, File(at, PACKAGE))) return true
                }
                at = here
            }
        }
        return false
    }

    /** True when the folder [dir] has one of filex's places in it, so moving it would carry that place along. */
    fun holdsPrivate(dir: File): Boolean {
        // By the folder's real entries, compared the way the storage compares names, not by one spelling.
        fun inside(d: File, wanted: (String) -> Boolean) = d.list().orEmpty().filter { wanted(fold(it)) }.map { File(d, it) }
        if (inside(dir) { it in names }.isNotEmpty()) return true
        // Android doesn't let anyone look into these two, so what's in them can't be told: they count as holding it.
        fun closed(f: File) = fold(f.name) in setOf("data", "obb") && f.list().isNullOrEmpty()
        fun inAndroid(android: File) = inside(android) { it in appFolders }.any { f -> closed(f) || inside(f) { it == PACKAGE }.isNotEmpty() }
        val here = fold(dir.name)
        if (inside(dir) { it == "android" }.any(::inAndroid)) return true
        if (here == "android" && inAndroid(dir)) return true
        return here in appFolders && fold(dir.parentFile?.name ?: "") == "android" && (closed(dir) || inside(dir) { it == PACKAGE }.isNotEmpty())
    }

    private fun same(a: File, b: File) = runCatching { a.exists() && b.exists() && Files.isSameFile(a.toPath(), b.toPath()) }.getOrDefault(false)

    /** [name] as the storage compares it. */
    internal fun fold(name: String): String {
        if (name.all { it in '!'..'~' }) return name.lowercase(Locale.ROOT).trimEnd('.')
        val n = Normalizer.normalize(name, Normalizer.Form.NFKC)
        val sb = StringBuilder(n.length)
        var i = 0
        while (i < n.length) {
            val cp = n.codePointAt(i)
            if (!ignorable(cp)) sb.appendCodePoint(cp)
            i += Character.charCount(cp)
        }
        return Normalizer.normalize(sb.toString().uppercase(Locale.ROOT).lowercase(Locale.ROOT), Normalizer.Form.NFKC).trimEnd('.', ' ')
    }

    /** Characters file systems skip when comparing names (Unicode's "default ignorable"), and control characters. */
    private fun ignorable(cp: Int): Boolean = Character.isISOControl(cp) || Character.getType(cp) == Character.FORMAT.toInt() ||
        cp == 0x034F || cp == 0x115F || cp == 0x1160 || cp == 0x17B4 || cp == 0x17B5 || cp in 0x180B..0x180F ||
        cp in 0x2060..0x206F || cp == 0x3164 || cp in 0xFE00..0xFE0F || cp == 0xFFA0 || cp in 0xFFF0..0xFFF8 ||
        cp in 0x1BCA0..0x1BCA3 || cp in 0x1D173..0x1D17A || cp in 0xE0000..0xE0FFF
}
