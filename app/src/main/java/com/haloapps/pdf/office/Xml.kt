package com.haloapps.pdf.office

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

/** Small namespace-tolerant DOM helpers: everything is matched by local name (w:p → "p"). */
object Xml {
    fun parse(bytes: ByteArray): Document {
        val f = DocumentBuilderFactory.newInstance()
        f.isNamespaceAware = true
        f.isExpandEntityReferences = false
        try { f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) } catch (_: Exception) {}
        return f.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
    }

    fun serialize(doc: Document): ByteArray {
        val t = TransformerFactory.newInstance().newTransformer()
        t.setOutputProperty(OutputKeys.ENCODING, "UTF-8")
        t.setOutputProperty(OutputKeys.STANDALONE, "yes")
        val out = java.io.ByteArrayOutputStream()
        t.transform(DOMSource(doc), StreamResult(out))
        return out.toByteArray()
    }

    fun local(n: Node): String = n.localName ?: n.nodeName.substringAfter(':')

    fun kids(e: Element?, name: String? = null): List<Element> {
        if (e == null) return emptyList()
        val out = ArrayList<Element>()
        var c = e.firstChild
        while (c != null) {
            if (c is Element && (name == null || local(c) == name)) out += c
            c = c.nextSibling
        }
        return out
    }

    fun kid(e: Element?, name: String): Element? {
        if (e == null) return null
        var c = e.firstChild
        while (c != null) {
            if (c is Element && local(c) == name) return c
            c = c.nextSibling
        }
        return null
    }

    /** Follows a path of direct children: path(e, "spPr", "xfrm", "off"). */
    fun path(e: Element?, vararg names: String): Element? {
        var cur = e
        for (n in names) cur = kid(cur, n) ?: return null
        return cur
    }

    fun desc(e: Element?, name: String): List<Element> {
        if (e == null) return emptyList()
        val out = ArrayList<Element>()
        fun walk(n: Node) {
            var c = n.firstChild
            while (c != null) {
                if (c is Element) {
                    if (local(c) == name) out += c
                    walk(c)
                }
                c = c.nextSibling
            }
        }
        walk(e)
        return out
    }

    fun attr(e: Element?, name: String): String? {
        if (e == null) return null
        val a = e.attributes
        for (i in 0 until a.length) {
            val n = a.item(i)
            if (local(n) == name) return n.nodeValue
        }
        return null
    }

    /** A relationship-id attribute (r:id / r:embed), ignoring same-named plain attributes. */
    fun rel(e: Element?, name: String = "id"): String? {
        if (e == null) return null
        val a = e.attributes
        for (i in 0 until a.length) {
            val n = a.item(i)
            if (local(n) == name && (n.namespaceURI ?: "").contains("relationships")) return n.nodeValue
        }
        return null
    }

    fun esc(s: String): String {
        val sb = StringBuilder(s.length + 16)
        for (ch in s) {
            when (ch) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                else -> if (ch.code < 0x20 && ch != '\t' && ch != '\n' && ch != '\r') {
                    // characters not allowed in XML 1.0
                } else sb.append(ch)
            }
        }
        return sb.toString()
    }
}

/** A zip package (docx/pptx/xlsx) read fully into memory. */
class Pkg(val entries: LinkedHashMap<String, ByteArray>) {
    operator fun get(name: String): ByteArray? = entries[name.removePrefix("/")]
    fun xml(name: String): Document? = get(name)?.let { Xml.parse(it) }

    /** Relationship id → resolved part path, for the part at [partPath]. */
    fun rels(partPath: String): Map<String, String> {
        val dir = partPath.substringBeforeLast('/', "")
        val file = partPath.substringAfterLast('/')
        val relPath = (if (dir.isEmpty()) "" else "$dir/") + "_rels/$file.rels"
        val doc = xml(relPath) ?: return emptyMap()
        val map = HashMap<String, String>()
        for (r in Xml.kids(doc.documentElement, "Relationship")) {
            val id = Xml.attr(r, "Id") ?: continue
            val target = Xml.attr(r, "Target") ?: continue
            if (Xml.attr(r, "TargetMode") == "External") continue
            map[id] = resolve(dir, target)
        }
        return map
    }

    companion object {
        fun read(f: File): Pkg {
            val map = LinkedHashMap<String, ByteArray>()
            ZipFile(f).use { z ->
                val en = z.entries()
                while (en.hasMoreElements()) {
                    val e = en.nextElement()
                    if (!e.isDirectory) map[e.name] = z.getInputStream(e).use { it.readBytes() }
                }
            }
            return Pkg(map)
        }

        fun resolve(baseDir: String, target: String): String {
            if (target.startsWith("/")) return target.removePrefix("/")
            val parts = ArrayList<String>()
            if (baseDir.isNotEmpty()) parts.addAll(baseDir.split('/'))
            for (p in target.split('/')) {
                when (p) {
                    ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
                    ".", "" -> {}
                    else -> parts += p
                }
            }
            return parts.joinToString("/")
        }

        fun write(out: File, files: List<Pair<String, ByteArray>>) {
            ZipOutputStream(out.outputStream().buffered()).use { z ->
                for ((name, data) in files) {
                    z.putNextEntry(ZipEntry(name))
                    z.write(data)
                    z.closeEntry()
                }
            }
        }
    }
}
