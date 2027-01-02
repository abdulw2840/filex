package com.filex.app.core.rename

import com.filex.app.core.archive.ArchivePaths
import com.filex.app.core.fs.FileItem
import com.filex.app.core.fs.FileSystem
import com.filex.app.core.fs.PathUtils
import com.filex.app.core.fs.RemotePaths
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

/** [from] is the whole path, [to] only the new name. */
data class RenamePreview(val from: String, val to: String, val error: String?) {
    val changed get() = PathUtils.name(from) != to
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

    private val bad = Regex("[/\\u0000\\n\\r]")

    /**
     * The app's file system (root / Shizuku for Android/data and system folders), set by the dialog. [run] uses it
     * when no file system is passed (the undo path doesn't pass one); null = plain local files (tests).
     */
    @Volatile var defaultFs: FileSystem? = null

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
    class Snapshot(
        paths: List<String>,
        private val apkReader: ((String) -> ApkMeta?)? = null,
        /** The app's file system, so root / Shizuku-only folders (Android/data, /data) are read correctly; null = local. */
        fs: FileSystem? = null,
    ) {
        /** Items inside an archive ("a.zip!/x"): archives are read-only, so these can't be renamed. */
        val inArchive: Set<String> = paths.filterTo(HashSet()) { ArchivePaths.isInside(it) }
        /** Folders on a server that couldn't be read, and why: a name clash there couldn't be seen, so nothing is renamed. */
        val unread = HashMap<String, String>()
        /** Folders on a server, read once each (one question per file would take minutes over a slow line). */
        private val listed: Map<String, List<FileItem>> = if (fs == null) emptyMap() else
            paths.filter { RemotePaths.isInside(it) }.mapNotNull { File(it).parent }.distinct().associateWith { d ->
                runCatching { fs.list(d) }.getOrElse { e -> unread[d] = e.message ?: "The server can't be reached"; emptyList() }
            }
        private val stats: Map<String, FileItem?> = if (fs == null) emptyMap() else {
            val remote = listed.values.flatten().associateBy { it.path }
            paths.filter { it !in inArchive }.associateWith { p ->
                if (File(p).parent in listed) remote[p] else runCatching { fs.stat(p) }.getOrNull()
            }
        }
        val dirs: Set<String> = paths.filterTo(HashSet()) {
            if (it in inArchive) false
            else if (fs != null) stats[it]?.let { s -> s.isDirectory && !s.isSymlink } == true
            else java.nio.file.Files.isDirectory(File(it).toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)
        }
        val modified: Map<String, Long> = paths.associateWith { stats[it]?.lastModified ?: File(it).lastModified() }
        private val apks = HashMap<String, ApkMeta?>()
        /** Read once per APK, only when a template asks for it. */
        fun apk(path: String): ApkMeta? = synchronized(apks) { apks.getOrPut(path) { apkReader?.invoke(path) } }
        /** Each folder's names exactly as they are (a.txt and A.txt are two files on case-sensitive storage). */
        val rawNames: Map<String, Set<String>> = paths.filter { it !in inArchive }.mapNotNull { File(it).parent }.distinct()
            .associateWith { d ->
                listed[d]?.mapTo(HashSet()) { it.name } ?: (if (fs != null) runCatching { fs.list(d).mapTo(HashSet()) { it.name } }.getOrNull() else null)
                    ?: File(d).list()?.toHashSet() ?: emptySet()
            }
        val names: Map<String, Set<String>> = rawNames.mapValues { (_, s) -> s.mapTo(HashSet()) { it.lowercase() } }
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
        // On case-sensitive folders, renaming distinct items to a.txt and A.txt is valid.
        val caseSensitiveParents = snap.rawNames.filterValues { set ->
            set.size != set.mapTo(HashSet()) { it.lowercase() }.size
        }.keys
        fun countKey(i: Int): String {
            val parent = File(paths[i]).parent.orEmpty()
            val n = if (parent in caseSensitiveParents) names[i] else names[i].lowercase()
            return "$parent/$n"
        }
        // Same name twice only matters inside one folder.
        val counts = paths.indices.groupingBy(::countKey).eachCount()
        fun basicError(i: Int): String? {
            val to = names[i]
            return when {
                File(paths[i]).parent in snap.unread -> "Couldn't read the folder: ${snap.unread[File(paths[i]).parent]}"
                paths[i] in snap.inArchive -> "Can't rename inside an archive (extract it first)"
                regexError -> "Invalid pattern"
                replaceErrors[i] != null -> replaceErrors[i]
                to.isBlank() || to == "." || to == ".." -> "Empty name"
                bad.containsMatchIn(to) -> "Can't contain / or a line break"
                to.toByteArray(Charsets.UTF_8).size > 255 -> "Name too long"
                (File(paths[i]).parent ?: "") in snap.restricted && com.filex.app.core.fs.VolumeInfo.safeName(to) != to ->
                    "Not allowed on this drive (\\ : * ? \" < > | or a trailing dot)"
                else -> null
            }
        }
        fun twice(i: Int) = (counts[countKey(i)] ?: 0) > 1
        // The name is taken by something that stays where it is. A case-only change (a.txt -> A.txt) is the same
        // file only where storage ignores case; on case-sensitive storage a separate "A.txt" is a real clash
        // unless that exact-case entry is itself moving away in this same batch.
        fun taken(i: Int, sources: Set<String>, exactSources: Set<String>): Boolean {
            val f = File(paths[i])
            val to = names[i]
            if (to == f.name || snap.names[f.parent]?.contains(to.lowercase()) != true) return false
            val caseOnly = to.equals(f.name, ignoreCase = true)
            if (caseOnly) {
                return snap.rawNames[f.parent]?.contains(to) == true &&
                    File(f.parentFile, to).path !in exactSources
            }
            if (File(f.parentFile, to).path.lowercase() in sources) return false
            return true
        }
        // Only items that will really be renamed free up their old name; one that is itself blocked ("Already exists")
        // keeps its name, so whatever was to move into it is blocked too (repeated until nothing changes).
        var movers = paths.indices.filterTo(HashSet()) { names[it] != File(paths[it]).name && basicError(it) == null && !twice(it) }
        var sources: Set<String> = emptySet()
        var exactSources: Set<String> = emptySet()
        while (true) {
            sources = movers.mapTo(HashSet()) { paths[it].lowercase() }
            exactSources = movers.mapTo(HashSet()) { paths[it] }
            val blocked = movers.filter { taken(it, sources, exactSources) }
            if (blocked.isEmpty()) break
            movers = HashSet(movers - blocked.toSet())
        }
        return paths.mapIndexed { i, p ->
            val to = names[i]
            val error = when {
                basicError(i) != null -> basicError(i)
                twice(i) -> "Same name twice"
                taken(i, sources, exactSources) -> "Already exists"
                else -> null
            }
            RenamePreview(p, to, error)
        }
    }

    /**
     * Renames in two steps (everything to a temporary name, then to the final one) so swaps like
     * a→b, b→a work. Returns the done renames as (newPath, oldPath) for undo.
     */
    fun run(
        items: List<RenamePreview>,
        onStep: (String) -> Unit = {},
        fs: FileSystem? = defaultFs,
    ): Pair<List<Pair<String, String>>, List<String>> {
        // Through the app's file system when there is one: Android/data and root-only folders can't be renamed the plain way.
        /** Why the last rename didn't work, when it's known (": the server closed the connection"). */
        var why = ""
        fun mv(a: String, b: String): Boolean {
            why = ""
            return if (fs == null) File(a).renameTo(File(b))
            else runCatching { fs.rename(a, b) }.getOrElse { e -> why = e.message?.let { ": $it" }.orEmpty(); false }
        }
        // A link pointing nowhere still holds the name (File.exists() says no; rename would replace it).
        // Returns null if fs.stat throws so callers abort instead of looping forever when root/Shizuku drops.
        fun presentOrNull(p: String): Boolean? =
            if (java.nio.file.Files.exists(File(p).toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) true
            else if (fs == null) false
            else runCatching { fs.stat(p) != null }.getOrNull()
        val todo = items.filter { it.changed && it.error == null }
        val errors = ArrayList<String>()
        val temp = ArrayList<Triple<String, String, String>>() // original, temp, final
        for ((i, it) in todo.withIndex()) {
            val src = it.from
            val name = PathUtils.name(src)
            if (ArchivePaths.isInside(src)) { errors += "$name: can't rename inside an archive (extract it first)"; continue }
            val dir = PathUtils.parent(src) ?: "/"
            var tmp = PathUtils.join(dir, ".filex_rename_${System.nanoTime()}_$i")
            var attempts = 0
            var ready = false
            while (attempts < 8) {
                val exists = presentOrNull(tmp)
                if (exists == null) { errors += "$name: couldn't check destination folder"; break }
                if (!exists) { ready = true; break }
                tmp = PathUtils.join(dir, ".filex_rename_${System.nanoTime()}_${i}_${java.util.UUID.randomUUID().toString().take(4)}")
                attempts++
            }
            if (!ready) { if (attempts >= 8) errors += "$name: couldn't pick a temporary name"; continue }
            if (mv(src, tmp)) temp += Triple(src, tmp, PathUtils.join(dir, it.to)) else errors += "$name: couldn't rename$why"
        }
        val done = ArrayList<Pair<String, String>>()
        for ((src, tmp, dest) in temp) {
            val name = PathUtils.name(src)
            val exists = presentOrNull(dest)
            if (exists == false && mv(tmp, dest)) { done += dest to src; onStep(PathUtils.name(dest)); continue }
            val reason = if (exists == true) ": that name is taken" else why
            if (mv(tmp, src)) errors += "$name: couldn't rename to ${PathUtils.name(dest)}$reason"
            // Couldn't even put the old name back: say where it is, it's hidden under the temporary name. Said first.
            else errors.add(0, "$name: couldn't rename; it is now \"${PathUtils.name(tmp)}\" in the same folder$why")
        }
        return done to errors
    }
}
