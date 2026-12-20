package com.filex.app.core.text

/**
 * Splits Markdown into independent blocks so huge files can be rendered lazily, a few blocks at a time.
 * Splits only at blank lines outside fenced code blocks, and keeps tables / lists / quotes whole.
 */
object MarkdownChunks {
    private val headingRe = Regex("#{1,6}([ \\t].*)?")

    fun split(text: String, targetLines: Int = 60): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var lines = 0
        var fence: String? = null
        for (line in text.lineSequence()) {
            val t = line.trimStart()
            // The line that closes a code block is still part of it.
            var closesFence = false
            if (fence == null && (t.startsWith("```") || t.startsWith("~~~"))) {
                // The opening fence is its run of ` or ~ characters (3 or more).
                fence = t.takeWhile { it == t[0] }
            } else if (fence != null) {
                // Closing fence: same character, at least as long, nothing but spaces after it.
                val run = t.takeWhile { it == fence!![0] }
                if (run.length >= fence!!.length && t.substring(run.length).isBlank()) { fence = null; closesFence = true }
            }
            // A heading ("#"s then a space, at most 3 spaces of indent) always starts a new block (outside code).
            val indent = line.length - t.length
            val heading = indent < 4 && headingRe.matches(t)
            if (fence == null && !closesFence && heading && lines > 0) { out += cur.toString(); cur.setLength(0); lines = 0 }
            cur.append(line).append('\n')
            lines++
            if (fence == null && line.isBlank() && lines >= targetLines) { out += cur.toString(); cur.setLength(0); lines = 0 }
        }
        if (cur.isNotBlank()) out += cur.toString()
        return out
    }
}
