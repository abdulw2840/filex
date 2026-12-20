package com.filex.app.core.docs

import org.w3c.dom.Element
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile

data class Rel(val id: String, val type: String, val target: String, val external: Boolean)

/** A zip-based document (docx/xlsx/pptx/epub): random access to parts, relationships, media extraction. */
class OoxmlPackage(file: File) : Closeable {
    private val zip = ZipFile(file)
    private val relCache = HashMap<String, Map<String, Rel>>()

    fun has(name: String) = zip.getEntry(name) != null
    fun stream(name: String): InputStream? = zip.getEntry(name)?.let { zip.getInputStream(it) }
    fun xml(name: String): Element? = stream(name)?.let { runCatching { Xml.parse(it) }.getOrNull() }
    fun names(): Sequence<String> = zip.entries().asSequence().map { it.name }

    /** Relationships of [part], targets resolved to package paths. */
    fun rels(part: String): Map<String, Rel> = relCache.getOrPut(part) {
        val dir = part.substringBeforeLast('/', "")
        val relPart = (if (dir.isEmpty()) "" else "$dir/") + "_rels/" + part.substringAfterLast('/') + ".rels"
        val root = xml(relPart) ?: return@getOrPut emptyMap()
        root.children("Relationship").mapNotNull { r ->
            val id = r.getAttribute("Id").ifEmpty { return@mapNotNull null }
            val external = r.getAttribute("TargetMode").equals("External", true)
            val target = r.getAttribute("Target")
            id to Rel(id, r.getAttribute("Type").substringAfterLast('/'), if (external) target else resolve(dir, target), external)
        }.toMap()
    }

    /** Copies a part (e.g. an image) to [dest] once; returns false if it doesn't exist. */
    fun extract(name: String, dest: File): Boolean {
        if (dest.exists() && dest.length() > 0) return true
        val input = stream(name) ?: return false
        dest.parentFile?.mkdirs()
        input.use { i -> dest.outputStream().use { o -> i.copyTo(o, 256 * 1024) } }
        return true
    }

    override fun close() = zip.close()

    companion object {
        /** Resolves [target] against package folder [baseDir] ("word" + "media/a.png", "ppt/slides" + "../media/x.png", "/xl/a.xml"). */
        fun resolve(baseDir: String, target: String): String {
            val raw = if (target.startsWith("/")) target.drop(1) else if (baseDir.isEmpty()) target else "$baseDir/$target"
            val out = ArrayList<String>()
            // A literal "%" (not an escape) makes the decoder throw: then the raw text is the name.
            val decoded = runCatching { java.net.URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8") }.getOrDefault(raw)
            for (seg in decoded.split('/')) when (seg) {
                "", "." -> Unit
                ".." -> if (out.isNotEmpty()) out.removeAt(out.lastIndex)
                else -> out.add(seg)
            }
            return out.joinToString("/")
        }
    }
}

/** Media file name that is safe to write in the output folder. */
internal fun safeMediaName(part: String): String =
    part.replace('/', '_').replace(Regex("[^A-Za-z0-9._-]"), "_").takeLast(120)
