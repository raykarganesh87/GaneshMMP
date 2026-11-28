package com.example.tvplayer

import android.content.Context
import android.net.Uri
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

/** Pulls readable text out of plain-text and Office / OpenDocument files. */
object DocText {

    private val PLAIN = setOf("txt", "csv", "md", "json", "xml", "log")
    private val ZIPPED = setOf("docx", "pptx", "xlsx", "odt", "ods", "odp")

    fun supports(ext: String) = ext in PLAIN || ext in ZIPPED

    fun extract(ctx: Context, uri: Uri, ext: String, maxChars: Int): String? {
        val text = when (ext) {
            in PLAIN -> readPlain(ctx, uri, maxChars)
            "docx" -> docx(ctx, uri, maxChars)
            "pptx" -> pptx(ctx, uri, maxChars)
            "xlsx" -> xlsx(ctx, uri, maxChars)
            "odt", "ods", "odp" -> odf(ctx, uri, maxChars)
            else -> return null
        }
        return if (text.length > maxChars) text.substring(0, maxChars) else text
    }

    private fun readPlain(ctx: Context, uri: Uri, max: Int): String {
        ctx.contentResolver.openInputStream(uri)?.use { ins ->
            val reader = ins.bufferedReader(Charsets.UTF_8)
            val buf = CharArray(8192)
            val sb = StringBuilder()
            while (sb.length < max) {
                val n = reader.read(buf, 0, minOf(buf.size, max - sb.length))
                if (n <= 0) break
                sb.append(buf, 0, n)
            }
            return sb.toString()
        }
        return ""
    }

    private fun entries(ctx: Context, uri: Uri, wanted: (String) -> Boolean): Map<String, ByteArray> {
        val map = LinkedHashMap<String, ByteArray>()
        ctx.contentResolver.openInputStream(uri)?.use { ins ->
            ZipInputStream(ins.buffered()).use { zip ->
                var e = zip.nextEntry
                while (e != null) {
                    if (wanted(e.name)) map[e.name] = zip.readBytes()
                    e = zip.nextEntry
                }
            }
        }
        return map
    }

    private fun parser(bytes: ByteArray): XmlPullParser =
        Xml.newPullParser().also { it.setInput(ByteArrayInputStream(bytes), null) }

    private fun numKey(name: String): Int =
        Regex("(\\d+)\\.xml$").find(name)?.groupValues?.get(1)?.toIntOrNull() ?: 0

    // ---------- DOCX ----------
    private fun docx(ctx: Context, uri: Uri, max: Int): String {
        val bytes = entries(ctx, uri) { it == "word/document.xml" }["word/document.xml"] ?: return ""
        val p = parser(bytes)
        val sb = StringBuilder()
        var inT = false
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT && sb.length < max) {
            when (ev) {
                XmlPullParser.START_TAG -> when (p.name) {
                    "w:t" -> inT = true
                    "w:tab" -> sb.append('\t')
                    "w:br" -> sb.append('\n')
                }
                XmlPullParser.END_TAG -> when (p.name) {
                    "w:t" -> inT = false
                    "w:p" -> sb.append('\n')
                }
                XmlPullParser.TEXT -> if (inT) sb.append(p.text)
            }
            ev = p.next()
        }
        return sb.toString()
    }

    // ---------- PPTX ----------
    private fun pptx(ctx: Context, uri: Uri, max: Int): String {
        val map = entries(ctx, uri) { it.startsWith("ppt/slides/slide") && it.endsWith(".xml") }
        val sb = StringBuilder()
        for (name in map.keys.sortedBy { numKey(it) }) {
            if (sb.length >= max) break
            sb.append("--- Slide ").append(numKey(name)).append(" ---\n")
            val p = parser(map.getValue(name))
            var inT = false
            var ev = p.eventType
            while (ev != XmlPullParser.END_DOCUMENT && sb.length < max) {
                when (ev) {
                    XmlPullParser.START_TAG -> if (p.name == "a:t") inT = true
                    XmlPullParser.END_TAG -> when (p.name) {
                        "a:t" -> inT = false
                        "a:p" -> sb.append('\n')
                    }
                    XmlPullParser.TEXT -> if (inT) sb.append(p.text)
                }
                ev = p.next()
            }
            sb.append('\n')
        }
        return sb.toString()
    }

    // ---------- XLSX ----------
    private fun colIndex(ref: String): Int {
        var c = 0
        for (ch in ref) {
            if (ch in 'A'..'Z') c = c * 26 + (ch - 'A' + 1) else break
        }
        return c - 1
    }

    private fun xlsx(ctx: Context, uri: Uri, max: Int): String {
        val map = entries(ctx, uri) {
            it == "xl/sharedStrings.xml" || (it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml"))
        }
        val shared = ArrayList<String>()
        map["xl/sharedStrings.xml"]?.let { bytes ->
            val p = parser(bytes)
            val cur = StringBuilder()
            var inT = false
            var ev = p.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                when (ev) {
                    XmlPullParser.START_TAG -> when (p.name) {
                        "si" -> cur.setLength(0)
                        "t" -> inT = true
                    }
                    XmlPullParser.END_TAG -> when (p.name) {
                        "t" -> inT = false
                        "si" -> shared.add(cur.toString())
                    }
                    XmlPullParser.TEXT -> if (inT) cur.append(p.text)
                }
                ev = p.next()
            }
        }

        val sb = StringBuilder()
        for (name in map.keys.filter { it.startsWith("xl/worksheets/") }.sortedBy { numKey(it) }) {
            if (sb.length >= max) break
            sb.append("--- Sheet ").append(numKey(name)).append(" ---\n")
            val p = parser(map.getValue(name))
            var type = ""
            var col = 0
            var lastCol = -1
            var inV = false
            var inT = false
            var rows = 0
            val cell = StringBuilder()
            var ev = p.eventType
            while (ev != XmlPullParser.END_DOCUMENT && sb.length < max && rows < 300) {
                when (ev) {
                    XmlPullParser.START_TAG -> when (p.name) {
                        "row" -> lastCol = -1
                        "c" -> {
                            type = p.getAttributeValue(null, "t") ?: ""
                            col = colIndex(p.getAttributeValue(null, "r") ?: "")
                            cell.setLength(0)
                        }
                        "v" -> inV = true
                        "t" -> inT = true
                    }
                    XmlPullParser.TEXT -> if (inV || inT) cell.append(p.text)
                    XmlPullParser.END_TAG -> when (p.name) {
                        "v" -> inV = false
                        "t" -> inT = false
                        "c" -> {
                            val value = if (type == "s")
                                shared.getOrNull(cell.toString().trim().toIntOrNull() ?: -1) ?: ""
                            else cell.toString()
                            val target = if (col >= 0) col else lastCol + 1
                            val tabs = if (lastCol < 0) target else target - lastCol
                            repeat(maxOf(tabs, 0)) { sb.append('\t') }
                            sb.append(value)
                            lastCol = target
                        }
                        "row" -> { sb.append('\n'); rows++ }
                    }
                }
                ev = p.next()
            }
            sb.append('\n')
        }
        return sb.toString()
    }

    // ---------- ODT / ODS / ODP ----------
    private fun odf(ctx: Context, uri: Uri, max: Int): String {
        val bytes = entries(ctx, uri) { it == "content.xml" }["content.xml"] ?: return ""
        val p = parser(bytes)
        val sb = StringBuilder()
        var tableDepth = 0
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT && sb.length < max) {
            when (ev) {
                XmlPullParser.START_TAG -> when (p.name) {
                    "table:table" -> tableDepth++
                    "text:tab" -> sb.append('\t')
                    "text:line-break" -> sb.append('\n')
                }
                XmlPullParser.END_TAG -> when (p.name) {
                    "table:table" -> tableDepth--
                    "text:p", "text:h" -> sb.append(if (tableDepth > 0) ' ' else '\n')
                    "table:table-cell" -> sb.append('\t')
                    "table:table-row" -> sb.append('\n')
                }
                XmlPullParser.TEXT -> sb.append(p.text)
            }
            ev = p.next()
        }
        return sb.toString()
    }
}
