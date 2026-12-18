package com.filex.app.core.rename

import java.io.File

enum class NameCase(val label: String) { KEEP("Keep"), LOWER("lower"), UPPER("UPPER"), TITLE("Title") }

/** Everything the batch-rename dialog can do, applied in this order. */
data class RenameRule(
    /** Replaces the whole name (before numbering). Empty = keep the original name. */
    val newName: String = "",
    val find: String = "",
    val replace: String = "",
    val regex: Boolean = false,
    val ignoreCase: Boolean = true,
    val prefix: String = "",
    val suffix: String = "",
    val numbering: Boolean = false,
    val start: Int = 1,
    val digits: Int = 2,
    val numberFirst: Boolean = false,
    val separator: String = "_",
    val case: NameCase = NameCase.KEEP,
    /** New extension without the dot; null = keep. Folders never get one. */
    val extension: String? = null,
)

data class RenamePreview(val from: String, val to: String, val error: String?) {
    val changed get() = from != to
}

object BatchRename {
    private val bad = Regex("[/\\u0000]")

    /**
     * Facts read from disk once when the dialog opens: which items are folders and which names each
     * folder already has. The preview is rebuilt on every keystroke; it used to stat every file each time.
     */
    class Snapshot(paths: List<String>) {
        val dirs: Set<String> = paths.filterTo(HashSet()) { File(it).isDirectory }
        val names: Map<String, Set<String>> = paths.mapNotNull { File(it).parent }.distinct()
            .associateWith { d -> File(d).list()?.mapTo(HashSet()) { it.lowercase() } ?: emptySet() }
    }

    fun apply(paths: List<String>, rule: RenameRule, snap: Snapshot = Snapshot(paths)): List<RenamePreview> {
        val regex = if (rule.regex && rule.find.isNotEmpty()) runCatching {
            Regex(rule.find, if (rule.ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet())
        }.getOrNull() else null
        val regexError = rule.regex && rule.find.isNotEmpty() && regex == null
        val names = paths.mapIndexed { i, p ->
            val f = File(p)
            val isDir = p in snap.dirs
            val ext = if (!isDir && f.name.contains('.') && !f.name.startsWith('.')) f.name.substringAfterLast('.') else ""
            var base = if (ext.isEmpty()) f.name else f.name.substringBeforeLast('.')
            if (rule.newName.isNotBlank()) base = rule.newName
            if (rule.find.isNotEmpty()) base = when {
                regex != null -> runCatching { base.replace(regex, rule.replace) }.getOrDefault(base)
                rule.regex -> base
                else -> base.replace(rule.find, rule.replace, rule.ignoreCase)
            }
            base = when (rule.case) {
                NameCase.KEEP -> base
                NameCase.LOWER -> base.lowercase()
                NameCase.UPPER -> base.uppercase()
                NameCase.TITLE -> base.split(' ').joinToString(" ") { w -> w.lowercase().replaceFirstChar { it.titlecase() } }
            }
            base = rule.prefix + base + rule.suffix
            if (rule.numbering) {
                val n = (rule.start + i).toString().padStart(rule.digits.coerceIn(1, 6), '0')
                base = if (rule.numberFirst) "$n${rule.separator}$base" else "$base${rule.separator}$n"
            }
            val newExt = if (isDir) "" else rule.extension?.trim()?.trimStart('.') ?: ext
            if (newExt.isEmpty()) base else "$base.$newExt"
        }
        val counts = names.groupingBy { it.lowercase() }.eachCount()
        val sources = paths.map { it.lowercase() }.toSet()
        return paths.mapIndexed { i, p ->
            val f = File(p)
            val to = names[i]
            val exists = snap.names[f.parent]?.contains(to.lowercase()) == true
            val error = when {
                regexError -> "Invalid pattern"
                to.isBlank() || to == "." || to == ".." -> "Empty name"
                bad.containsMatchIn(to) -> "Can't contain /"
                to.length > 255 -> "Name too long"
                (counts[to.lowercase()] ?: 0) > 1 -> "Same name twice"
                to != f.name && exists && File(f.parentFile, to).path.lowercase() !in sources && !to.equals(f.name, ignoreCase = true) -> "Already exists"
                else -> null
            }
            RenamePreview(p, to, error)
        }
    }

    /**
     * Renames in two steps (everything to a temporary name, then to the final one) so swaps like
     * a→b, b→a work. Returns the done renames as (newPath, oldPath) for undo.
     */
    fun run(items: List<RenamePreview>, onStep: (String) -> Unit = {}): Pair<List<Pair<String, String>>, List<String>> {
        val todo = items.filter { it.changed && it.error == null }
        val errors = ArrayList<String>()
        val temp = ArrayList<Triple<File, File, File>>() // original, temp, final
        for ((i, it) in todo.withIndex()) {
            val src = File(it.from)
            val tmp = File(src.parentFile, ".filex_rename_${System.nanoTime()}_$i")
            if (src.renameTo(tmp)) temp += Triple(src, tmp, File(src.parentFile, it.to)) else errors += "${src.name}: couldn't rename"
        }
        val done = ArrayList<Pair<String, String>>()
        for ((src, tmp, dest) in temp) {
            if (!dest.exists() && tmp.renameTo(dest)) { done += dest.path to src.path; onStep(dest.name) }
            else if (tmp.renameTo(src)) errors += "${src.name}: couldn't rename to ${dest.name}"
            // Couldn't even put the old name back: say where it is, it's hidden under the temporary name.
            else errors += "${src.name}: couldn't rename; it is now \"${tmp.name}\" in the same folder"
        }
        return done to errors
    }
}
