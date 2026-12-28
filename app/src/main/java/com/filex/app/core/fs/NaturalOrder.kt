package com.filex.app.core.fs

/** "file2" < "file10", case-insensitive. */
object NaturalOrder : Comparator<String> {
    private fun Char.isAsciiDigit() = this in '0'..'9'

    override fun compare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isAsciiDigit() && cb.isAsciiDigit()) {
                val si = i; val sj = j
                while (i < a.length && a[i].isAsciiDigit()) i++
                while (j < b.length && b[j].isAsciiDigit()) j++
                // Compared where they are: this runs hundreds of thousands of times for a big folder.
                var x = si; var y = sj
                while (x < i && a[x] == '0') x++
                while (y < j && b[y] == '0') y++
                if (i - x != j - y) return (i - x) - (j - y)
                while (x < i) { val c = a[x] - b[y]; if (c != 0) return c; x++; y++ }
            } else {
                if (ca != cb) { val c = ca.lowercaseChar().compareTo(cb.lowercaseChar()); if (c != 0) return c }
                i++; j++
            }
        }
        val r = (a.length - i) - (b.length - j)
        return if (r != 0) r else a.compareTo(b)
    }
}
