package com.filex.app.core.text

/** RFC 4180-style CSV/TSV parsing (quoted fields, "" escapes, newlines inside quotes) with delimiter detection. */
object Csv {
    fun detectDelimiter(text: String, ext: String): Char {
        if (ext == "tsv" || ext == "tab") return '\t'
        val sample = text.lineSequence().take(20).toList()
        return listOf(',', ';', '\t', '|').maxByOrNull { d ->
            val counts = sample.map { line -> line.count { it == d } }.filter { it > 0 }
            // Prefer a delimiter that appears consistently on every line.
            if (counts.isEmpty()) -1 else counts.size * 100 - (counts.max() - counts.min())
        } ?: ','
    }

    fun parse(text: String, delimiter: Char): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val field = StringBuilder()
        var quoted = false
        var i = 0
        val n = text.length
        if (n > 0 && text[0] == '﻿') i = 1
        while (i < n) {
            val c = text[i]
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < n && text[i + 1] == '"') { field.append('"'); i++ } else quoted = false
                } else field.append(c)
            } else when (c) {
                '"' -> if (field.isEmpty()) quoted = true else field.append(c)
                delimiter -> { row.add(field.toString()); field.setLength(0) }
                '\r' -> {}
                '\n' -> { row.add(field.toString()); field.setLength(0); rows.add(row); row = ArrayList() }
                else -> field.append(c)
            }
            i++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) { row.add(field.toString()); rows.add(row) }
        return rows
    }
}
