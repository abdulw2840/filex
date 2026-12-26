package com.filex.app.core.search

import java.text.Normalizer

/**
 * How search compares a file name with what was typed.
 *
 * - Exact (the default): the name contains the text, ignoring case. Results keep the folder's sort order.
 * - Wildcards, in either mode: `*` = any run of characters, `?` = one character, matched against the whole name.
 * - Fuzzy: every word typed (split at spaces) must be found in the name, ignoring case and accents, in the best of
 *   these ways, each one scoring lower than the one before so the closest matches come first:
 *   1. as written: "2024" in "IMG_2024.jpg" (the start of the name or of a word scores highest);
 *   2. letters in order, some skipped: "inv24" for "Invoice_2024.pdf", "bp" for "Boarding pass.pdf". Numbers typed
 *      stay whole, so "2024" never finds "20230401". Loose spreads are refused (see [inOrder]);
 *   3. one small typo (two in words of 9+ letters): "reciept" for "Receipt.pdf". Only for words of 5+ letters with
 *      no digits, and the first letter must be right.
 *
 * Pure Kotlin (no Android), so it is unit tested; an instance holds no mutable state and any thread can use it.
 */
class NameMatcher private constructor(
    private val mode: Int,
    private val exact: String,
    private val tokens: Array<Token>,
) {
    /** Results are listed best match first (fuzzy); otherwise they keep the folder's sort order. */
    val ranked: Boolean get() = mode == FUZZY

    /** Score for [name], or -1 when it doesn't match. Higher is better; only fuzzy scores differ between names. */
    fun score(name: String): Int = when (mode) {
        EXACT -> if (name.contains(exact, ignoreCase = true)) 0 else -1
        WILDCARD -> if (glob(name, exact)) 0 else -1
        else -> fuzzy(name, null)
    }

    /** Positions in [name] to highlight (ascending), or null when it doesn't match or nothing can be shown (wildcards). */
    fun positions(name: String): IntArray? = when (mode) {
        EXACT -> name.indexOf(exact, ignoreCase = true).takeIf { it >= 0 }?.let { i -> IntArray(exact.length) { i + it } }
        WILDCARD -> null
        else -> {
            val marks = BooleanArray(name.length)
            if (fuzzy(name, marks) < 0) null else marks.indices.filter { marks[it] }.toIntArray()
        }
    }

    private class Token(val chars: CharArray, val parts: Array<CharArray>, val lettersOnly: Boolean)

    private fun fuzzy(name: String, marks: BooleanArray?): Int {
        if (name.isEmpty()) return -1
        val n = CharArray(name.length) { fold(name[it]) }
        var total = 0
        for (t in tokens) {
            var s = substring(t, n, name, marks)
            if (s < 0) s = inOrder(t, n, name, marks)
            if (s < 0) s = typo(t, n, name, marks)
            if (s < 0) return -1
            total += s
        }
        return total
    }

    /** 1. The word as written: 1000+, more at the start of the name or a word, most for the whole name. */
    private fun substring(t: Token, n: CharArray, name: String, marks: BooleanArray?): Int {
        val m = t.chars.size
        val base = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        var best = -1
        var bestAt = -1
        var from = 0
        var tries = 0
        while (tries < 16) {
            val i = indexOf(n, t.chars, from)
            if (i < 0) break
            var s = 1000
            if (i == 0) s += 400 else if (isWordStart(name, i)) s += 250
            val end = i + m
            if (end == n.size || !name[end].isLetterOrDigit() || isWordStart(name, end)) s += 50
            if (m == n.size) s += 600 else if (i == 0 && end == base) s += 500
            if (s > best) { best = s; bestAt = i }
            from = i + 1
            tries++
        }
        if (best >= 0 && marks != null) for (j in bestAt until bestAt + m) marks[j] = true
        return best
    }

    /**
     * 2. Letters in order (numbers kept whole): 300..999. Works inside the tightest stretch of the name that holds
     * them. Every jump must land at the start of a word or stay inside the same word (a number may also be matched
     * by its end: "24" in "2024"), at most two words may be passed over, a match that starts inside a word stays in
     * it, and skipped letters come from at most two words (initials may use more); anything looser is noise.
     */
    private fun inOrder(t: Token, n: CharArray, name: String, marks: BooleanArray?): Int {
        val m = t.chars.size
        if (m < 2) return -1
        val parts = t.parts
        val count = parts.size
        // Earliest end: every part as far left as it goes.
        var from = 0
        var end = -1
        for (p in parts) {
            val i = indexOf(n, p, from)
            if (i < 0) return -1
            from = i + p.size
            end = from - 1
        }
        // Latest start of each part that still lets the rest fit before that end.
        val latest = IntArray(count)
        var limit = end
        for (k in count - 1 downTo 0) {
            val i = lastIndexOf(n, parts[k], limit)
            if (i < 0) return -1
            latest[k] = i
            limit = i - 1
        }
        // Starts: the tightest one, and the closest word start before it ("bp" → B·p even with another b nearer).
        var wordStartFirst = -1
        var q = latest[0]
        while (q >= 0) { if (isWordStart(name, q) && regionMatches(n, q, parts[0])) { wordStartFirst = q; break }; q-- }
        // Two tries each: word starts first ("wapp" → W·App), then the same word first ("fnl" → f·n·l in "final").
        var best = -1
        var bestAt: IntArray? = null
        for ((i, first) in intArrayOf(latest[0], wordStartFirst).withIndex()) {
            if (first < 0 || (i == 1 && first == latest[0])) continue
            for (sameWordFirst in booleanArrayOf(false, true)) {
                val at = align(parts, n, name, first, latest, sameWordFirst, wordStartsOnly = m <= 2) ?: continue
                val s = alignScore(parts, at, name)
                if (s > best) { best = s; bestAt = at }
            }
        }
        val at = bestAt ?: return -1
        if (marks != null) for (k in 0 until count) for (j in parts[k].indices) marks[at[k] + j] = true
        return 300 + best.coerceIn(0, 699)
    }

    private fun align(parts: Array<CharArray>, n: CharArray, name: String, first: Int, latest: IntArray, sameWordFirst: Boolean, wordStartsOnly: Boolean): IntArray? {
        val count = parts.size
        val at = IntArray(count)
        at[0] = first
        // Started inside a word: the rest must stay in that word ("voice" + "24" from the middle of a name is noise).
        val midWord = !isWordStart(name, first)
        if (wordStartsOnly && midWord) return null
        var prevEnd = at[0] + parts[0].size - 1
        var passed = 0  // words jumped over
        var switches = 0  // moves to another word
        var skips = 0  // letters skipped inside a word
        for (k in 1 until count) {
            val p = parts[k]
            // Any place up to latest[k] still leaves room for the parts after it.
            val lim = latest[k]
            var pick: Int
            if (regionMatches(n, prevEnd + 1, p)) {
                pick = prevEnd + 1
            } else {
                var nextWord = prevEnd + 1
                while (nextWord < n.size && !isWordStart(name, nextWord)) nextWord++
                var same = -1
                if (!wordStartsOnly) {
                    var q = prevEnd + 1
                    while (q <= lim && q < nextWord) { if (regionMatches(n, q, p)) { same = q; break }; q++ }
                }
                var start = -1
                var q = nextWord
                while (q <= lim) { if (isWordStart(name, q) && regionMatches(n, q, p)) { start = q; break }; q++ }
                if (midWord) start = -1
                pick = if (sameWordFirst) (if (same >= 0) same else start) else (if (start >= 0) start else same)
                if (pick >= 0 && pick == start) { passed += wordStartsBetween(name, prevEnd + 1, pick); switches++ }
                if (pick >= 0 && pick == same) skips++
                if (pick < 0 && !wordStartsOnly && !midWord && p[0].isDigit()) {
                    // The end of a number: "24" for 2024.
                    q = prevEnd + 1
                    while (q <= lim) {
                        if (regionMatches(n, q, p) && (q + p.size == n.size || !n[q + p.size].isDigit())) { pick = q; break }
                        q++
                    }
                    if (pick >= 0) {
                        var numStart = pick
                        while (numStart > 0 && n[numStart - 1].isDigit()) numStart--
                        passed += wordStartsBetween(name, prevEnd + 1, numStart)
                        switches++
                    }
                }
                if (pick < 0) return null
            }
            at[k] = pick
            prevEnd = pick + p.size - 1
        }
        // Initials and word starts ("wai", "img2024"), or pieces of at most two words ("inv24", "scrnsht").
        return if (passed <= 2 && (skips == 0 || switches <= 1)) at else null
    }

    private fun wordStartsBetween(name: String, from: Int, until: Int): Int {
        var c = 0
        for (x in from until until) if (isWordStart(name, x)) c++
        return c
    }

    /** Per letter: a base, more at a word start, more right after the previous one, less after a gap. */
    private fun alignScore(parts: Array<CharArray>, at: IntArray, name: String): Int {
        var s = 0
        var prev = -2
        var first = true
        for (k in parts.indices) for (j in parts[k].indices) {
            val q = at[k] + j
            s += 16
            if (isWordStart(name, q)) s += 24
            if (q == prev + 1) s += 20 else if (!first) s -= minOf(3 + (q - prev - 1), 12)
            prev = q
            first = false
        }
        if (at[0] == 0) s += 30
        return s
    }

    /** 3. One small typo in a word, or the start of a word (two in long words): 100..299. */
    private fun typo(t: Token, n: CharArray, name: String, marks: BooleanArray?): Int {
        val m = t.chars.size
        if (m < 5 || !t.lettersOnly) return -1
        val k = if (m >= 9) 2 else 1
        var best = -1
        var bestAt = -1
        var bestLen = 0
        var p = 0
        while (p < n.size) {
            if (!isWordStart(name, p)) { p++; continue }
            var q = p + 1
            while (q < n.size && name[q].isLetterOrDigit() && !isWordStart(name, q)) q++
            val len = q - p
            if (len >= m - k && n[p] == t.chars[0]) {
                val r = prefixDistance(t.chars, n, p, minOf(len, m + k), m - k, k)
                if (r >= 0) {
                    val d = r ushr 16
                    val s = 100 + (k - d) * 60 + (if (p == 0) 30 else 0) + minOf(m, 9)
                    if (s > best) { best = s; bestAt = p; bestLen = r and 0xFFFF }
                }
            }
            p = q
        }
        if (best >= 0 && marks != null) for (j in bestAt until bestAt + bestLen) marks[j] = true
        return best
    }

    companion object {
        private const val EXACT = 0
        private const val WILDCARD = 1
        private const val FUZZY = 2

        /**
         * The whole of [name] against [pattern]: "*" is any run of characters, "?" exactly one. Steps through both once,
         * going back only to the last "*", so a pattern like "*a*a*a*b" can't make a search hang on a long name.
         */
        internal fun glob(name: String, pattern: String): Boolean {
            var n = 0
            var p = 0
            var star = -1
            var mark = 0
            while (n < name.length) {
                when {
                    p < pattern.length && pattern[p] == '*' -> { star = p++; mark = n }
                    p < pattern.length && (pattern[p] == '?' || pattern[p].equals(name[n], ignoreCase = true)) -> { p++; n++ }
                    star >= 0 -> { p = star + 1; n = ++mark }
                    else -> return false
                }
            }
            while (p < pattern.length && pattern[p] == '*') p++
            return p == pattern.length
        }

        /** [query] as typed; blank queries are the caller's to skip. */
        fun compile(query: String, fuzzy: Boolean): NameMatcher {
            val q = query.trim()
            if ('*' in q || '?' in q) {
                return NameMatcher(WILDCARD, q.replace(Regex("\\*+"), "*"), emptyArray())
            }
            if (!fuzzy) return NameMatcher(EXACT, q, emptyArray())
            val tokens = q.split(' ', '\t').filter { it.isNotEmpty() }.map(::token).toTypedArray()
            return if (tokens.isEmpty()) NameMatcher(EXACT, q, emptyArray()) else NameMatcher(FUZZY, q, tokens)
        }

        private fun token(s: String): Token {
            val chars = CharArray(s.length) { fold(s[it]) }
            val parts = ArrayList<CharArray>()
            var i = 0
            while (i < chars.size) {
                if (chars[i].isDigit()) {
                    var j = i
                    while (j < chars.size && chars[j].isDigit()) j++
                    parts += chars.copyOfRange(i, j)
                    i = j
                } else {
                    parts += charArrayOf(chars[i])
                    i++
                }
            }
            return Token(chars, parts.toTypedArray(), chars.all { it.isLetter() })
        }

        /** A word starts at the beginning, after a space or symbol, at a capital after a small letter, and where letters meet digits. */
        internal fun isWordStart(name: String, p: Int): Boolean {
            val c = name[p]
            if (!c.isLetterOrDigit()) return false
            if (p == 0) return true
            val b = name[p - 1]
            return !b.isLetterOrDigit() || (b.isLowerCase() && c.isUpperCase()) || (b.isDigit() != c.isDigit())
        }

        // Accents are dropped for Latin and Greek letters only (é → e); other scripts keep their letters (й is not и).
        private val latin: CharArray by lazy { CharArray(0x250 - 0x80) { stripAccent((it + 0x80).toChar()) } }
        private val greek: CharArray by lazy { CharArray(0x400 - 0x370) { stripAccent((it + 0x370).toChar()) } }
        private val latinMore: CharArray by lazy { CharArray(0x1F00 - 0x1E00) { stripAccent((it + 0x1E00).toChar()) } }

        private fun stripAccent(c: Char): Char {
            val lower = Character.toLowerCase(c)
            val d = Normalizer.normalize(lower.toString(), Normalizer.Form.NFD)
            return if (d.length > 1 && d[0].isLetter()) d[0] else lower
        }

        /** Lower case without accents, one character for one, so positions found in the folded name fit the real one. */
        internal fun fold(c: Char): Char = when {
            c < '\u0080' -> if (c in 'A'..'Z') c + 32 else c
            c < 'ɐ' -> latin[c.code - 0x80]
            c in 'Ͱ'..'Ͽ' -> greek[c.code - 0x370]
            c in 'Ḁ'..'ỿ' -> latinMore[c.code - 0x1E00]
            else -> Character.toLowerCase(c)
        }

        private fun indexOf(h: CharArray, nd: CharArray, from: Int): Int {
            val last = h.size - nd.size
            var i = maxOf(from, 0)
            while (i <= last) {
                if (h[i] == nd[0]) {
                    var j = 1
                    while (j < nd.size && h[i + j] == nd[j]) j++
                    if (j == nd.size) return i
                }
                i++
            }
            return -1
        }

        /** Start of the last place [nd] fits that ends at or before [endInclusive]. */
        private fun lastIndexOf(h: CharArray, nd: CharArray, endInclusive: Int): Int {
            var i = minOf(endInclusive, h.size - 1) - nd.size + 1
            while (i >= 0) {
                if (regionMatches(h, i, nd)) return i
                i--
            }
            return -1
        }

        private fun regionMatches(h: CharArray, at: Int, nd: CharArray): Boolean {
            if (at < 0 || at + nd.size > h.size) return false
            for (j in nd.indices) if (h[at + j] != nd[j]) return false
            return true
        }

        /**
         * Smallest edit distance (swapped neighbours count as one) between [t] and a start of the word at [off]
         * with a length from [minLen] to [cols]. Returns (distance shl 16) or length, or -1 when more than [k].
         */
        private fun prefixDistance(t: CharArray, n: CharArray, off: Int, cols: Int, minLen: Int, k: Int): Int {
            val m = t.size
            var prev2 = IntArray(cols + 1)
            var prev = IntArray(cols + 1) { it }
            var cur = IntArray(cols + 1)
            for (i in 1..m) {
                cur[0] = i
                var rowMin = i
                for (j in 1..cols) {
                    val cost = if (t[i - 1] == n[off + j - 1]) 0 else 1
                    var v = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
                    if (i > 1 && j > 1 && t[i - 1] == n[off + j - 2] && t[i - 2] == n[off + j - 1]) v = minOf(v, prev2[j - 2] + 1)
                    cur[j] = v
                    if (v < rowMin) rowMin = v
                }
                if (rowMin > k) return -1
                val tmp = prev2; prev2 = prev; prev = cur; cur = tmp
            }
            var bestD = Int.MAX_VALUE
            var bestJ = -1
            for (j in maxOf(1, minLen)..cols) {
                val d = prev[j]
                if (d < bestD || (d == bestD && kotlin.math.abs(j - m) < kotlin.math.abs(bestJ - m))) { bestD = d; bestJ = j }
            }
            return if (bestJ > 0 && bestD <= k) (bestD shl 16) or bestJ else -1
        }
    }
}
