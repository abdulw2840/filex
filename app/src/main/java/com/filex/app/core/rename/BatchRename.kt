package com.filex.app.core.rename

import java.io.File

enum class NameCase(val label: String) { KEEP("Keep"), LOWER("lower"), UPPER("UPPER"), TITLE("Title") }

/** Everything the batch-rename dialog can do, applied in this order. */
data class RenameRule(
    /**
     * MT Manager style name template for the whole name, e.g. "{P}{S}" (empty = not used):
     * {P} name without extension, {S} extension with its dot, {T} modified time ([datePattern]),
     * {N} a number counting up from N (e.g. {1}), {zN} the same padded with zeros (e.g. {z8} → 08, 09, 10),
     * {AN} {AP} {AV} {AC}: an APK's app name, package, version name and version code.
     */
    val template: String = "",
    val datePattern: String = "yyyy-MM-dd_HH.mm.ss",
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

/** What a template can read from an APK. */
data class ApkMeta(val label: String, val pkg: String, val versionName: String, val versionCode: Long)

object BatchRename {
    /** Reads an APK's name, package and version (for {AN} {AP} {AV} {AC}). */
    fun apkReader(ctx: android.content.Context): (String) -> ApkMeta? = { path ->
        if (!path.endsWith(".apk", true)) null else runCatching {
            val pm = ctx.packageManager
            @Suppress("DEPRECATION")
            val pi = pm.getPackageArchiveInfo(path, 0) ?: return@runCatching null
            val ai = pi.applicationInfo?.apply { sourceDir = path; publicSourceDir = path }
            val code = if (android.os.Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
            ApkMeta(ai?.loadLabel(pm)?.toString() ?: pi.packageName, pi.packageName, pi.versionName ?: "", code)
        }.getOrNull()
    }

    private val bad = Regex("[/\\u0000]")

    /** Thrown when a pattern takes too long (catastrophic backtracking): the preview must never hang. */
    private class TooSlow : RuntimeException()

    /** Text that stops a regex search once [until] (System.nanoTime) has passed. */
    private class Deadline(private val s: CharSequence, private val until: Long) : CharSequence {
        override val length: Int get() = s.length
        override fun get(index: Int): Char {
            if (System.nanoTime() > until) throw TooSlow()
            return s[index]
        }
        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = Deadline(s.subSequence(startIndex, endIndex), until)
        override fun toString(): String = s.toString()
    }

    /**
     * Facts read from disk once when the dialog opens: which items are folders and which names each
     * folder already has. The preview is rebuilt on every keystroke; it used to stat every file each time.
     */
    class Snapshot(paths: List<String>, private val apkReader: ((String) -> ApkMeta?)? = null) {
        val dirs: Set<String> = paths.filterTo(HashSet()) {
            java.nio.file.Files.isDirectory(File(it).toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)
        }
        val modified: Map<String, Long> = paths.associateWith { File(it).lastModified() }
        private val apks = HashMap<String, ApkMeta?>()
        /** Read once per APK, only when a template asks for it. */
        fun apk(path: String): ApkMeta? = synchronized(apks) { apks.getOrPut(path) { apkReader?.invoke(path) } }
        val names: Map<String, Set<String>> = paths.mapNotNull { File(it).parent }.distinct()
            .associateWith { d -> File(d).list()?.mapTo(HashSet()) { it.lowercase() } ?: emptySet() }
        /** Folders on FAT/exFAT/NTFS drives, which refuse  \ : * ? " < > |  in names. */
        val restricted: Set<String> = names.keys.filterTo(HashSet()) {
            runCatching { com.filex.app.core.fs.VolumeInfo.of(it).restrictsNames }.getOrDefault(false)
        }
    }

    fun apply(paths: List<String>, rule: RenameRule, snap: Snapshot = Snapshot(paths)): List<RenamePreview> {
        val regex = if (rule.regex && rule.find.isNotEmpty()) runCatching {
            Regex(rule.find, if (rule.ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet())
        }.getOrNull() else null
        val regexError = rule.regex && rule.find.isNotEmpty() && regex == null
        val fmt = runCatching { java.text.SimpleDateFormat(rule.datePattern.ifBlank { "yyyy-MM-dd_HH.mm.ss" }, java.util.Locale.US) }
            .getOrElse { java.text.SimpleDateFormat("yyyy-MM-dd_HH.mm.ss", java.util.Locale.US) }
        // Widest number any {zN} counter reaches, so every name gets the same number of digits.
        // One pass over the template: text that was substituted is never scanned for tokens again.
        val tokenRe = Regex("\\{(P|S|T|AN|AP|AV|AC|z?\\d+)\\}")
        // Per item: why its find/replace failed ("Invalid replacement", "Pattern too slow"), or null.
        val replaceErrors = arrayOfNulls<String>(paths.size)
        val names = paths.mapIndexed { i, p ->
            val f = File(p)
            val isDir = p in snap.dirs
            // A leading dot is not an extension separator (".bashrc"), but ".env.local" has the extension "local".
            var ext = if (!isDir && f.name.lastIndexOf('.') > 0) f.name.substringAfterLast('.') else ""
            var base = if (ext.isEmpty()) f.name else f.name.substringBeforeLast('.')
            if (rule.template.isNotBlank()) {
                val apk = if (rule.template.contains("{A")) snap.apk(p) else null
                val time = fmt.format(java.util.Date(snap.modified[p] ?: f.lastModified()))
                val origExt = ext; val origBase = base
                // Dots that come from the name, a date or a version ({P} {T} {AN} {AP} {AV} {AC}) never start the
                // extension; only {S} or a dot typed in the template does.
                val sb = StringBuilder()
                val opaque = ArrayList<IntRange>()
                var last = 0
                for (m in tokenRe.findAll(rule.template)) {
                    sb.append(rule.template, last, m.range.first)
                    last = m.range.last + 1
                    val t = m.groupValues[1]
                    val value = when (t) {
                        "P" -> origBase
                        "S" -> if (origExt.isEmpty()) "" else ".$origExt"
                        "T" -> time
                        "AN" -> apk?.label ?: ""
                        "AP" -> apk?.pkg ?: ""
                        "AV" -> apk?.versionName ?: ""
                        "AC" -> apk?.versionCode?.toString() ?: ""
                        else -> {
                            val pad = t.startsWith("z")
                            val digits = t.removePrefix("z")
                            val start = if (digits.length in 1..9) digits.toLongOrNull() else null
                            if (start == null) m.value else {
                                val n = start + i
                                // {z001} asks for at least three digits; wider numbers still line up.
                                if (pad) n.toString().padStart(maxOf(digits.length, (start + paths.size - 1).toString().length), '0') else n.toString()
                            }
                        }
                    }
                    val from = sb.length
                    sb.append(value)
                    if (t != "S" && value.isNotEmpty()) opaque += from until sb.length
                }
                sb.append(rule.template, last, rule.template.length)
                val full = sb.toString().replace(Regex("[/\\u0000]"), "_")
                var dot = full.length - 1
                while (dot > 0 && (full[dot] != '.' || opaque.any { dot in it })) dot--
                ext = if (!isDir && dot > 0) full.substring(dot + 1) else ""
                base = if (!isDir && dot > 0) full.substring(0, dot) else full
            }
            if (rule.newName.isNotBlank()) base = rule.newName
            if (rule.find.isNotEmpty()) base = when {
                regex != null -> try {
                    regex.replace(Deadline(base, System.nanoTime() + 200_000_000L), rule.replace)
                } catch (e: TooSlow) {
                    replaceErrors[i] = "Pattern too slow"; base
                } catch (e: StackOverflowError) {
                    replaceErrors[i] = "Pattern too complex"; base
                } catch (e: Exception) {
                    // "$9" with fewer groups, a lone "$", a trailing "\\": say so instead of silently keeping the name.
                    replaceErrors[i] = "Invalid replacement"; base
                }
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
            // Nothing before the extension: an error ("Empty name"), never a silent ".txt".
            if (base.isEmpty()) "" else if (newExt.isEmpty()) base else "$base.$newExt"
        }
        // Same name twice only matters inside one folder.
        val counts = paths.indices.groupingBy { File(paths[it]).parent.orEmpty() + "/" + names[it].lowercase() }.eachCount()
        fun basicError(i: Int): String? {
            val to = names[i]
            return when {
                regexError -> "Invalid pattern"
                replaceErrors[i] != null -> replaceErrors[i]
                to.isBlank() || to == "." || to == ".." -> "Empty name"
                bad.containsMatchIn(to) -> "Can't contain /"
                to.toByteArray(Charsets.UTF_8).size > 255 -> "Name too long"
                (File(paths[i]).parent ?: "") in snap.restricted && com.filex.app.core.fs.VolumeInfo.safeName(to) != to ->
                    "Not allowed on this drive (\\ : * ? \" < > | or a trailing dot)"
                else -> null
            }
        }
        // Only items that will really be renamed free up their old name.
        val sources = paths.indices.filter { names[it] != File(paths[it]).name && basicError(it) == null }
            .map { paths[it].lowercase() }.toSet()
        return paths.mapIndexed { i, p ->
            val f = File(p)
            val to = names[i]
            val exists = snap.names[f.parent]?.contains(to.lowercase()) == true
            val error = when {
                basicError(i) != null -> basicError(i)
                (counts[f.parent.orEmpty() + "/" + to.lowercase()] ?: 0) > 1 -> "Same name twice"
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
            var tmp = File(src.parentFile, ".filex_rename_${System.nanoTime()}_$i")
            while (java.nio.file.Files.exists(tmp.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                tmp = File(src.parentFile, ".filex_rename_${System.nanoTime()}_${i}_${java.util.UUID.randomUUID().toString().take(4)}")
            }
            if (src.renameTo(tmp)) temp += Triple(src, tmp, File(src.parentFile, it.to)) else errors += "${src.name}: couldn't rename"
        }
        val done = ArrayList<Pair<String, String>>()
        for ((src, tmp, dest) in temp) {
            // A link pointing nowhere still holds the name (File.exists() says no; rename would replace it).
            val taken = java.nio.file.Files.exists(dest.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)
            if (!taken && tmp.renameTo(dest)) { done += dest.path to src.path; onStep(dest.name) }
            else if (tmp.renameTo(src)) errors += "${src.name}: couldn't rename to ${dest.name}"
            // Couldn't even put the old name back: say where it is, it's hidden under the temporary name.
            else errors += "${src.name}: couldn't rename; it is now \"${tmp.name}\" in the same folder"
        }
        return done to errors
    }
}
