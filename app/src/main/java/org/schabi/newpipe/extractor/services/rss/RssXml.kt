/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.rss

import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import javax.xml.parsers.SAXParserFactory
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.SAXParseException
import org.xml.sax.ext.DefaultHandler2

/** Bounded XML with no DTDs, external entities, or network resolution. */
internal object RssXml {
    const val ATOM = "http://www.w3.org/2005/Atom"
    const val ITUNES = "http://www.itunes.com/dtds/podcast-1.0.dtd"
    const val CONTENT = "http://purl.org/rss/1.0/modules/content/"
    const val MEDIA = "http://search.yahoo.com/mrss/"
    const val DC = "http://purl.org/dc/elements/1.1/"
    private const val MAX_NODES = 50000

    class Node(
        val name: String,
        val namespace: String,
        val attributes: Map<String, String>,
        val baseUrl: String?
    ) {
        val children = mutableListOf<Node>()
        private val content = mutableListOf<Any>()
        private var textLength = 0

        fun addChild(node: Node) {
            children.add(node)
            content.add(node)
        }

        fun addText(characters: CharArray, start: Int, length: Int) {
            val remaining = RssLimits.DESCRIPTION_LENGTH + 1 - textLength
            if (remaining <= 0) return
            val amount = minOf(length, remaining)
            val text = content.lastOrNull() as? StringBuilder ?: StringBuilder().also(content::add)
            text.append(characters, start, amount)
            textLength += amount
        }

        fun child(name: String, namespace: String = ""): Node? = children.firstOrNull { it.name == name && it.namespace == namespace }

        fun value(limit: Int = RssLimits.DESCRIPTION_LENGTH): String {
            val result = StringBuilder()
            fun append(node: Node) {
                if (result.length >= limit) return
                node.content.forEach {
                    if (result.length < limit) {
                        if (it is Node) append(it) else result.append(it.toString().take(limit - result.length))
                    }
                }
            }
            append(this)
            return result.toString().trim()
        }

        fun url(value: String?): String? = baseUrl?.let { RssLinks.resolveUrl(it, value) }
            ?: value?.let { runCatching { RssLinks.normalizeHttpUrl(it) }.getOrNull() }
    }

    fun read(input: InputStream, maxBytes: Int, baseUrl: String? = null, onEntry: ((Node) -> Unit)? = null): Node {
        val handler = Handler(baseUrl, onEntry)
        try {
            val factory = SAXParserFactory.newInstance().apply { isNamespaceAware = true }
            val reader = factory.newSAXParser().xmlReader
            // Android's Expat reader and the JVM reader both support this property. Refuse to
            // parse if another implementation cannot report DTD declarations before expansion.
            reader.setProperty("http://xml.org/sax/properties/lexical-handler", handler)
            reader.contentHandler = handler
            reader.entityResolver = handler
            reader.errorHandler = handler
            reader.parse(InputSource(LimitedInputStream(input, maxBytes)))
            return handler.root ?: throw ParsingException("The XML document is empty")
        } catch (error: ParsingException) {
            throw error
        } catch (error: Exception) {
            throw ParsingException("Could not read podcast XML: ${error.message}", error)
        }
    }

    private class Handler(private val initialBase: String?, private val onEntry: ((Node) -> Unit)?) : DefaultHandler2() {
        var root: Node? = null
        private val stack = ArrayDeque<Node>()
        private var nodes = 0
        private var channel: Node? = null
        private var entry: Node? = null

        // Mirror the parser's direct-child rules. OPML has no callback and keeps its tree.
        private fun isFeedEntry(node: Node): Boolean {
            val document = root ?: return false
            if (document.name == "feed" && document.namespace == ATOM) {
                return stack.size == 1 && node.name == "entry" && node.namespace == ATOM
            }
            if (document.name != "rss" || document.namespace.isNotEmpty() || node.namespace.isNotEmpty()) return false
            if (stack.size == 1 && node.name == "channel" && channel == null) channel = node
            return stack.last() === channel && node.name == "item"
        }

        override fun startDTD(name: String?, publicId: String?, systemId: String?) {
            throw SAXException("DTD declarations are not supported")
        }

        override fun resolveEntity(publicId: String?, systemId: String?): InputSource = throw SAXException("External entities are not supported")

        override fun resolveEntity(name: String?, publicId: String?, baseURI: String?, systemId: String?): InputSource = throw SAXException("External entities are not supported")

        override fun error(error: SAXParseException) = throw error

        override fun fatalError(error: SAXParseException) = throw error

        override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
            if (stack.size >= RssLimits.XML_DEPTH || ++nodes > MAX_NODES || attributes.length > 128) throw SAXException("Podcast XML is too complex")
            val inheritedBase = stack.lastOrNull()?.baseUrl ?: initialBase
            val declaredBase = attributes.getValue("http://www.w3.org/XML/1998/namespace", "base")
            val base = declaredBase?.let {
                inheritedBase?.let { parent -> RssLinks.resolveUrl(parent, declaredBase) }
                    ?: runCatching { RssLinks.normalizeHttpUrl(declaredBase) }.getOrNull()
            } ?: inheritedBase
            val attrs = linkedMapOf<String, String>()
            for (index in 0 until attributes.length) {
                if (attributes.getURI(index).isNullOrEmpty()) {
                    val value = attributes.getValue(index)
                    if (value.length > RssLimits.URL_LENGTH) throw SAXException("Podcast XML attribute is too long")
                    attrs[attributes.getLocalName(index).ifEmpty { attributes.getQName(index) }] = value
                }
            }
            val node = Node(localName.ifEmpty { qName }, uri, attrs, base)
            if (stack.isEmpty()) {
                if (root != null) throw SAXException("Multiple XML roots")
                root = node
            } else if (onEntry != null && isFeedEntry(node)) {
                // Do not retain a completed entry in either parent.children or parent.content.
                entry = node
            } else {
                stack.last().addChild(node)
            }
            stack.addLast(node)
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            stack.lastOrNull()?.addText(ch, start, length)
        }

        override fun endElement(uri: String?, localName: String?, qName: String?) {
            val completed = stack.removeLast()
            if (completed === entry) {
                entry = null
                onEntry?.invoke(completed)
            }
        }
    }

    private class LimitedInputStream(input: InputStream, private val maximum: Int) : FilterInputStream(input) {
        private var count = 0

        override fun read(): Int = super.read().also { if (it >= 0) record(1) }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = `in`.read(buffer, offset, minOf(length, maximum - count + 1)).also {
            if (it > 0) record(it)
        }

        private fun record(amount: Int) {
            count += amount
            if (count > maximum) throw IOException("Podcast XML exceeds $maximum bytes")
        }

        // The caller owns the response or document stream.
        override fun close() = Unit
    }
}
