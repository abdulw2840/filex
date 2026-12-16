package com.filex.app.core.text

/**
 * Splits Markdown into independent blocks so huge files can be rendered lazily, a few blocks at a time.
 * Splits only at blank lines outside fenced code blocks, and keeps tables / lists / quotes whole.
 */
object MarkdownChunks {
    fun split(text: String, targetLines: Int = 60): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var lines = 0
        var fence: String? = null
        for (line in text.lineSequence()) {
            val t = line.trimStart()
            if (fence == null && (t.startsWith("```") || t.startsWith("~~~"))) fence = t.take(3)
            else if (fence != null && t.startsWith(fence)) fence = null
            // A heading always starts a new block (outside code).
            if (fence == null && t.startsWith("#") && lines > 0) { out += cur.toString(); cur.setLength(0); lines = 0 }
            cur.append(line).append('\n')
            lines++
            if (fence == null && line.isBlank() && lines >= targetLines) { out += cur.toString(); cur.setLength(0); lines = 0 }
        }
        if (cur.isNotBlank()) out += cur.toString()
        return out
    }
}
