package com.filex.app.core.docs

import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.File
import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import javax.xml.parsers.SAXParserFactory

/**
 * XLSX reader (streaming SAX, so big sheets don't build a DOM). Produces displayed cell text:
 * shared/inline strings, booleans, errors, numbers without float noise, percentages and dates
 * from the cell's number format. Formulas show their cached value.
 */
class XlsxReader(file: File) : AutoCloseable {
    data class SheetRef(val name: String, val part: String, val hidden: Boolean)
    /** [rows] are dense; [rowNumbers] are the sheet's real row numbers (1-based). */
    class Sheet(val rows: List<Array<String>>, val rowNumbers: IntArray, val columns: Int)

    private val pkg = OoxmlPackage(file)
    private var date1904 = false
    private val shared: List<String> by lazy { readShared() }
    private val styleFormats: List<Fmt> by lazy { readStyles() }
    var sheets: List<SheetRef> = emptyList()
        private set

    private enum class Fmt { GENERAL, PERCENT, DATE, TIME, DATETIME }

    init {
        try { load() } catch (t: Throwable) { pkg.close(); throw t }
    }

    private fun load() {
        val wbPart = "xl/workbook.xml"
        val wb = pkg.xml(wbPart) ?: throw IllegalStateException("Not an Excel workbook (xl/workbook.xml missing)")
        date1904 = wb.child("workbookPr")?.attr("date1904").let { it == "1" || it == "true" }
        val rels = pkg.rels(wbPart)
        sheets = wb.child("sheets")?.children("sheet")?.mapNotNull { s ->
            val rel = s.attr("id")?.let { rels[it] } ?: return@mapNotNull null
            if (rel.type != "worksheet") return@mapNotNull null
            SheetRef(s.attr("name") ?: "Sheet", rel.target, s.attr("state").let { it == "hidden" || it == "veryHidden" })
        }?.toList().orEmpty()
    }

    private fun sax() = SAXParserFactory.newInstance().apply {
        isNamespaceAware = false
        runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
    }.newSAXParser()

    private fun local(q: String) = q.substringAfter(':')

    private fun readShared(): List<String> {
        val out = ArrayList<String>()
        val input = pkg.stream("xl/sharedStrings.xml") ?: return out
        val sb = StringBuilder()
        var inT = false; var inRph = 0
        input.use {
            sax().parse(it, object : DefaultHandler() {
                override fun startElement(uri: String?, ln: String?, q: String, a: Attributes?) {
                    when (local(q)) { "si" -> sb.setLength(0); "t" -> inT = true; "rPh" -> inRph++ }
                }
                override fun endElement(uri: String?, ln: String?, q: String) {
                    when (local(q)) { "si" -> out.add(sb.toString()); "t" -> inT = false; "rPh" -> inRph-- }
                }
                override fun characters(ch: CharArray, start: Int, length: Int) { if (inT && inRph == 0) sb.appendRange(ch, start, start + length) }
            })
        }
        return out
    }

    private fun readStyles(): List<Fmt> {
        val root = pkg.xml("xl/styles.xml") ?: return emptyList()
        val custom = root.child("numFmts")?.children("numFmt")?.associate { (it.attr("numFmtId")?.toIntOrNull() ?: -1) to (it.attr("formatCode") ?: "") }.orEmpty()
        return root.child("cellXfs")?.children("xf")?.map { xf ->
            val id = xf.attr("numFmtId")?.toIntOrNull() ?: 0
            classify(id, custom[id])
        }?.toList().orEmpty()
    }

    private fun classify(id: Int, code: String?): Fmt {
        when (id) {
            9, 10 -> return Fmt.PERCENT
            in 14..17, in 27..31, in 34..36, in 50..58 -> return Fmt.DATE
            18, 19, 20, 21, 45, 46, 47 -> return Fmt.TIME
            22 -> return Fmt.DATETIME
        }
        val c = code ?: return Fmt.GENERAL
        // Drop quoted literals, [colour]/[$-locale] tags and escaped chars before looking for date tokens.
        val bare = c.replace(Regex("\"[^\"]*\""), "").replace(Regex("""\[[^\]]*\]"""), "").replace(Regex("""\\."""), "").lowercase()
        if (bare.contains('%')) return Fmt.PERCENT
        val numeric = '0' in bare || '#' in bare
        val hasDate = 'y' in bare || 'd' in bare || ('m' in bare && 'h' !in bare && 's' !in bare && !numeric)
        val hasTime = 'h' in bare || ('s' in bare && !numeric)
        return when {
            hasDate && hasTime -> Fmt.DATETIME
            hasDate -> Fmt.DATE
            hasTime -> Fmt.TIME
            else -> Fmt.GENERAL
        }
    }

    fun read(sheet: SheetRef): Sheet {
        val rows = ArrayList<Array<String>>()
        val numbers = ArrayList<Int>()
        var maxCol = 0
        val input = pkg.stream(sheet.part) ?: return Sheet(emptyList(), IntArray(0), 0)
        var row = HashMap<Int, String>()
        var rowNum = 0
        var lastRow = 0
        var col = 0; var nextCol = 0
        var type: String? = null; var style = 0
        val value = StringBuilder(); var inV = false; var inIs = false; var inT = false
        input.use {
            sax().parse(it, object : DefaultHandler() {
                override fun startElement(uri: String?, ln: String?, q: String, a: Attributes) {
                    when (local(q)) {
                        "row" -> {
                            row = HashMap(); nextCol = 0
                            rowNum = a.getValue("r")?.toIntOrNull() ?: (lastRow + 1)
                        }
                        "c" -> {
                            col = a.getValue("r")?.let(::columnIndex)?.takeIf { it >= 0 } ?: nextCol
                            nextCol = col + 1
                            type = a.getValue("t"); style = a.getValue("s")?.toIntOrNull() ?: 0
                            value.setLength(0)
                        }
                        "v" -> inV = true
                        "is" -> inIs = true
                        "t" -> if (inIs) inT = true
                    }
                }
                override fun endElement(uri: String?, ln: String?, q: String) {
                    when (local(q)) {
                        "v" -> inV = false
                        "t" -> inT = false
                        "is" -> inIs = false
                        "c" -> {
                            val text = display(value.toString(), type, style)
                            if (text.isNotEmpty()) { row[col] = text; if (col + 1 > maxCol) maxCol = col + 1 }
                        }
                        "row" -> {
                            if (row.isNotEmpty()) {
                                val width = (row.keys.maxOrNull() ?: -1) + 1
                                rows.add(Array(width) { c -> row[c] ?: "" })
                                numbers.add(rowNum)
                            }
                            lastRow = rowNum
                        }
                    }
                }
                override fun characters(ch: CharArray, start: Int, length: Int) {
                    if (inV || inT) value.appendRange(ch, start, start + length)
                }
            })
        }
        return Sheet(rows, numbers.toIntArray(), maxCol)
    }

    private fun display(raw: String, type: String?, style: Int): String = when (type) {
        "s" -> raw.trim().toIntOrNull()?.let { shared.getOrNull(it) } ?: ""
        "b" -> if (raw.trim() == "1") "TRUE" else "FALSE"
        "e", "str", "inlineStr" -> raw
        else -> {
            val d = raw.trim().toDoubleOrNull()
            if (d == null) raw
            else when (styleFormats.getOrNull(style) ?: Fmt.GENERAL) {
                Fmt.PERCENT -> number(d * 100) + "%"
                Fmt.DATE -> date(d)?.format(DATE) ?: number(d)
                Fmt.TIME -> date(d)?.format(TIME) ?: number(d)
                Fmt.DATETIME -> date(d)?.format(DATETIME) ?: number(d)
                Fmt.GENERAL -> number(d)
            }
        }
    }

    private fun date(serial: Double): LocalDateTime? {
        if (serial < 0 || serial > 2_958_465) return null
        val base = if (date1904) LocalDate.of(1904, 1, 1) else LocalDate.of(1899, 12, 30)
        val days = kotlin.math.floor(serial).toLong()
        val secs = ((serial - days) * 86400).let { kotlin.math.round(it).toLong() }.coerceIn(0, 86399)
        return LocalDateTime.of(base.plusDays(days), LocalTime.ofSecondOfDay(secs))
    }

    override fun close() = pkg.close()

    companion object {
        private val DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd")
        private val TIME = DateTimeFormatter.ofPattern("HH:mm:ss")
        private val DATETIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

        /** 0.30000000000000004 → 0.3, 1.0 → 1, 1E10 → 10000000000. */
        fun number(d: Double): String {
            if (d.isNaN() || d.isInfinite()) return d.toString()
            if (d == kotlin.math.floor(d) && kotlin.math.abs(d) < 1e15) return d.toLong().toString()
            return BigDecimal(d).round(MathContext(15)).stripTrailingZeros().toPlainString()
        }

        /** "AB12" → 27 (0-based column). */
        fun columnIndex(ref: String): Int {
            var n = 0
            for (ch in ref) { if (ch !in 'A'..'Z') break; n = n * 26 + (ch - 'A' + 1) }
            return n - 1
        }

        fun columnName(index: Int): String {
            var n = index + 1
            val sb = StringBuilder()
            while (n > 0) { val r = (n - 1) % 26; sb.append('A' + r); n = (n - 1) / 26 }
            return sb.reverse().toString()
        }
    }
}
