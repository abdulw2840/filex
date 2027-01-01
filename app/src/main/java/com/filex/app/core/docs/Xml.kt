package com.filex.app.core.docs

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.InputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Small DOM helpers. Documents are parsed namespace-unaware and matched by *local* name
 * (the part after "w:", "a:", "p:" …) so unusual prefixes still work. Plain JDK APIs only,
 * so the parsers also run in JVM unit tests.
 */
internal object Xml {
    private val factory: DocumentBuilderFactory by lazy {
        DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            isValidating = false
            isExpandEntityReferences = false
            // No DTDs / external entities: documents are untrusted.
            // EPUB XHTML often carries a DOCTYPE, so DOCTYPEs stay allowed, but entity expansion is capped
            // (secure processing) and external entities / DTDs are never loaded.
            runCatching { setFeature(javax.xml.XMLConstants.FEATURE_SECURE_PROCESSING, true) }
            runCatching { setAttribute("http://www.oracle.com/xml/jaxp/properties/entityExpansionLimit", "2000") }
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        }
    }

    fun parse(input: InputStream): Element = input.use {
        val b = synchronized(factory) { factory.newDocumentBuilder() }
        b.setEntityResolver { _, _ -> org.xml.sax.InputSource(java.io.StringReader("")) }
        b.parse(NoEntities(it)).documentElement
    }

    /**
     * Stops at a file that defines its own shorthands (<!ENTITY …>): a few lines of them can unfold into gigabytes, and
     * Android's reader has no limit for that. Zero bytes are skipped, so UTF-16 is seen too.
     */
    private class NoEntities(input: InputStream) : java.io.FilterInputStream(input) {
        private val word = "<!ENTITY".map { it.code }.toIntArray()
        private var at = 0

        private fun look(b: Int) {
            if (b == 0) return
            at = if (b == word[at]) at + 1 else if (b == word[0]) 1 else 0
            if (at == word.size) throw java.io.IOException("This document defines its own entities, which filex doesn't open")
        }
        override fun read(): Int = super.read().also { if (it >= 0) look(it) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { n -> for (i in off until off + n) look(b[i].toInt() and 0xFF) }
        override fun markSupported() = false
    }
}

internal val Node.local: String get() = nodeName.substringAfter(':')

internal fun Element.children(): Sequence<Element> = sequence {
    var n = firstChild
    while (n != null) { if (n is Element) yield(n); n = n.nextSibling }
}

internal fun Element.children(name: String): Sequence<Element> = children().filter { it.local == name }
internal fun Element.child(name: String): Element? = children().firstOrNull { it.local == name }
internal fun Element.path(vararg names: String): Element? = names.fold(this as Element?) { e, n -> e?.child(n) }

/** All descendants with local [name], depth-first. */
internal fun Element.descendants(name: String): Sequence<Element> = descendants(name, 0)

private const val MAX_XML_DEPTH = 64

private fun Element.descendants(name: String, depth: Int): Sequence<Element> = sequence {
    if (depth >= MAX_XML_DEPTH) return@sequence
    for (c in children()) {
        if (c.local == name) yield(c)
        yieldAll(c.descendants(name, depth + 1))
    }
}

/** Attribute by local name ("w:val" / "val"). */
internal fun Element.attr(name: String): String? {
    if (hasAttribute(name)) return getAttribute(name)
    val a = attributes
    for (i in 0 until a.length) {
        val n = a.item(i)
        if (n.nodeName.substringAfter(':') == name) return n.nodeValue
    }
    return null
}

/** Relationship id ("r:id"), never a plain "id" attribute that may sit next to it. */
internal fun Element.relId(): String? {
    val a = attributes
    for (i in 0 until a.length) {
        val n = a.item(i)
        if (n.nodeName.endsWith(":id")) return n.nodeValue
    }
    return null
}

/** OOXML on/off property: present = on, unless w:val is 0/false/off. */
internal fun Element?.flag(): Boolean = this != null && attr("val")?.lowercase() !in setOf("0", "false", "off", "none")

internal fun esc(s: String): String {
    val sb = StringBuilder(s.length + 16)
    for (ch in s) when (ch) {
        '<' -> sb.append("&lt;"); '>' -> sb.append("&gt;"); '&' -> sb.append("&amp;")
        '"' -> sb.append("&quot;"); '\'' -> sb.append("&#39;")
        else -> sb.append(ch)
    }
    return sb.toString()
}

/** Only #RRGGBB passes into CSS. */
internal fun cssColor(hex: String?): String? = hex?.takeIf { it.length == 6 && it.all { c -> c.isDigit() || c.lowercaseChar() in 'a'..'f' } }?.let { "#$it" }
