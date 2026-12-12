package com.folio.app

import android.util.Xml
import org.apache.poi.hwpf.extractor.WordExtractor
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.net.URLDecoder
import java.util.Collections
import java.util.zip.ZipFile

object Converters {

    private const val MAX_TEXT_BYTES = 2_000_000
    private const val MAX_ROWS = 1000
    private const val MAX_OUT = 4_000_000

    fun esc(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    fun toHtml(kind: DocKind, file: File, name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (kind) {
            DocKind.DOCX -> docxToHtml(file)
            DocKind.DOC -> docToHtml(file)
            DocKind.ODT -> odtToHtml(file)
            DocKind.XLSX -> xlsxToHtml(file)
            DocKind.PPTX -> pptxToHtml(file)
            DocKind.EPUB -> epubToHtml(file)
            DocKind.RTF -> rtfToHtml(file)
            DocKind.MARKDOWN -> markdownToHtml(file)
            DocKind.CSV -> csvToHtml(file, if (ext == "tsv") '\t' else ',')
            DocKind.TEXT -> textToHtml(file, ext)
            else -> throw IllegalStateException("Unsupported")
        }
    }

    // ---------------------------------------------------------------- text helpers

    fun readText(file: File, max: Int = MAX_TEXT_BYTES): String {
        val size = minOf(file.length(), max.toLong()).toInt()
        val buf = ByteArray(size)
        file.inputStream().use { ins ->
            var off = 0
            while (off < size) {
                val r = ins.read(buf, off, size - off)
                if (r < 0) break
                off += r
            }
        }
        var s = String(buf, Charsets.UTF_8)
        if (s.startsWith("\uFEFF")) s = s.substring(1)
        return s
    }

    private fun truncatedNote(file: File): String =
        if (file.length() > MAX_TEXT_BYTES) "<p><i>… file truncated for display (first 2 MB shown)</i></p>" else ""

    private fun textToHtml(file: File, ext: String): String {
        var text = readText(file)
        if (ext == "json") {
            try {
                val t = text.trim()
                text = if (t.startsWith("[")) JSONArray(t).toString(2) else JSONObject(t).toString(2)
            } catch (e: Exception) {
                // show raw
            }
        }
        return "<pre>" + esc(text) + "</pre>" + truncatedNote(file)
    }

    // ---------------------------------------------------------------- markdown

    private val mdHeading = Regex("^(#{1,6})\\s+(.*)$")
    private val mdBullet = Regex("^[-*+]\\s+(.*)$")
    private val mdNumber = Regex("^\\d+[.)]\\s+(.*)$")
    private val mdRule = Regex("^([-*_]\\s*){3,}$")
    private val mdCode = Regex("`([^`]+)`")
    private val mdBold = Regex("\\*\\*(.+?)\\*\\*")
    private val mdItalic = Regex("(?<![*\\w])\\*(.+?)\\*(?!\\w)")
    private val mdLink = Regex("\\[([^\\]]+)\\]\\(([^)]+)\\)")

    private fun inlineMd(raw: String): String {
        var s = esc(raw)
        s = mdCode.replace(s, "<code>\$1</code>")
        s = mdBold.replace(s, "<b>\$1</b>")
        s = mdItalic.replace(s, "<i>\$1</i>")
        s = mdLink.replace(s, "<a href=\"\$2\">\$1</a>")
        return s
    }

    private fun markdownToHtml(file: File): String {
        val sb = StringBuilder()
        var inCode = false
        var inList = false
        for (line in readText(file).lines()) {
            if (line.trimStart().startsWith("```")) {
                if (inList) { sb.append("</ul>"); inList = false }
                sb.append(if (inCode) "</pre>" else "<pre>")
                inCode = !inCode
                continue
            }
            if (inCode) { sb.append(esc(line)).append('\n'); continue }
            val t = line.trim()
            val h = mdHeading.find(t)
            val li = mdBullet.find(t) ?: mdNumber.find(t)
            if (li == null && inList) { sb.append("</ul>"); inList = false }
            when {
                h != null -> {
                    val lvl = h.groupValues[1].length
                    sb.append("<h$lvl>").append(inlineMd(h.groupValues[2])).append("</h$lvl>")
                }
                li != null -> {
                    if (!inList) { sb.append("<ul>"); inList = true }
                    sb.append("<li>").append(inlineMd(li.groupValues[1])).append("</li>")
                }
                t.startsWith(">") -> sb.append("<blockquote>").append(inlineMd(t.removePrefix(">").trim())).append("</blockquote>")
                mdRule.matches(t) -> sb.append("<hr>")
                t.isEmpty() -> {}
                else -> sb.append("<p>").append(inlineMd(t)).append("</p>")
            }
        }
        if (inList) sb.append("</ul>")
        if (inCode) sb.append("</pre>")
        return sb.toString() + truncatedNote(file)
    }

    // ---------------------------------------------------------------- csv / tsv

    private fun parseCsv(text: String, delim: Char, maxRows: Int): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        while (i < text.length && rows.size < maxRows) {
            val c = text[i]
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') { cell.append('"'); i++ } else quoted = false
                } else cell.append(c)
            } else if (c == '"') {
                quoted = true
            } else if (c == delim) {
                row.add(cell.toString()); cell.setLength(0)
            } else if (c == '\n') {
                row.add(cell.toString()); cell.setLength(0)
                rows.add(row); row = ArrayList()
            } else if (c != '\r') {
                cell.append(c)
            }
            i++
        }
        if (rows.size < maxRows && (cell.isNotEmpty() || row.isNotEmpty())) {
            row.add(cell.toString()); rows.add(row)
        }
        return rows
    }

    private fun csvToHtml(file: File, delim: Char): String {
        val rows = parseCsv(readText(file), delim, MAX_ROWS)
        if (rows.isEmpty()) return "<p>(Empty file)</p>"
        val sb = StringBuilder("<table>")
        rows.forEachIndexed { idx, r ->
            sb.append("<tr>")
            val tag = if (idx == 0) "th" else "td"
            for (c in r) sb.append("<$tag>").append(esc(c)).append("</$tag>")
            sb.append("</tr>")
        }
        sb.append("</table>")
        if (rows.size >= MAX_ROWS) sb.append("<p><i>… showing first $MAX_ROWS rows</i></p>")
        return sb.toString()
    }

    // ---------------------------------------------------------------- docx

    fun docxToHtml(file: File): String {
        return ZipFile(file).use { zip ->
            val entry = zip.getEntry("word/document.xml")
                ?: throw IllegalStateException("Not a valid DOCX file")
            zip.getInputStream(entry).use { parseDocx(it) }
        }
    }

    private fun isOn(p: XmlPullParser): Boolean {
        val v = p.getAttributeValue(null, "w:val") ?: return true
        return !(v == "0" || v == "false" || v == "none")
    }

    private fun headingTag(style: String): String? {
        val s = style.lowercase()
        return when {
            s == "title" -> "h1"
            s == "subtitle" -> "h2"
            s.startsWith("heading") -> {
                val d = s.removePrefix("heading").trim().firstOrNull()?.digitToIntOrNull() ?: 2
                "h" + d.coerceIn(1, 6)
            }
            else -> null
        }
    }

    private fun parseDocx(input: InputStream): String {
        val p = Xml.newPullParser()
        p.setInput(input, "UTF-8")
        val out = StringBuilder()
        val para = StringBuilder()
        val run = StringBuilder()
        var style = ""
        var align = ""
        var isList = false
        var bold = false
        var italic = false
        var underline = false
        var strike = false
        var inText = false

        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT && out.length < MAX_OUT) {
            when (ev) {
                XmlPullParser.START_TAG -> {
                    when (p.name) {
                        "w:p" -> { para.setLength(0); style = ""; align = ""; isList = false }
                        "w:pStyle" -> style = p.getAttributeValue(null, "w:val") ?: ""
                        "w:jc" -> align = p.getAttributeValue(null, "w:val") ?: ""
                        "w:numPr" -> isList = true
                        "w:r" -> { run.setLength(0); bold = false; italic = false; underline = false; strike = false }
                        "w:b" -> bold = isOn(p)
                        "w:i" -> italic = isOn(p)
                        "w:u" -> underline = isOn(p)
                        "w:strike" -> strike = isOn(p)
                        "w:t" -> inText = true
                        "w:tab" -> run.append("&emsp;")
                        "w:br", "w:cr" -> run.append("<br>")
                        "w:tbl" -> out.append("<table>")
                        "w:tr" -> out.append("<tr>")
                        "w:tc" -> out.append("<td>")
                        else -> {}
                    }
                }
                XmlPullParser.TEXT -> {
                    if (inText) run.append(esc(p.text))
                }
                XmlPullParser.END_TAG -> {
                    when (p.name) {
                        "w:t" -> inText = false
                        "w:r" -> {
                            if (run.isNotEmpty()) {
                                var s = run.toString()
                                if (bold) s = "<b>$s</b>"
                                if (italic) s = "<i>$s</i>"
                                if (underline) s = "<u>$s</u>"
                                if (strike) s = "<s>$s</s>"
                                para.append(s)
                            }
                        }
                        "w:p" -> {
                            val content = para.toString()
                            val tag = headingTag(style)
                            val styleAttr = when (align) {
                                "center" -> " style=\"text-align:center\""
                                "right", "end" -> " style=\"text-align:right\""
                                "both" -> " style=\"text-align:justify\""
                                else -> ""
                            }
                            if (content.isEmpty()) {
                                out.append("<p>&nbsp;</p>")
                            } else if (tag != null) {
                                out.append("<$tag$styleAttr>$content</$tag>")
                            } else if (isList) {
                                out.append("<p class=\"li\"$styleAttr>&bull;&nbsp;$content</p>")
                            } else {
                                out.append("<p$styleAttr>$content</p>")
                            }
                            para.setLength(0)
                        }
                        "w:tc" -> out.append("</td>")
                        "w:tr" -> out.append("</tr>")
                        "w:tbl" -> out.append("</table>")
                        else -> {}
                    }
                }
                else -> {}
            }
            ev = p.next()
        }
        return if (out.isEmpty()) "<p>(Empty document)</p>" else out.toString()
    }

    // ---------------------------------------------------------------- legacy doc

    fun docToHtml(file: File): String {
        return FileInputStream(file).use { fis ->
            val ex = WordExtractor(fis)
            try {
                val sb = StringBuilder()
                for (t in ex.paragraphText) {
                    val clean = t.replace("\r", "").replace("\u0007", "").replace("\u000c", "").trim()
                    if (clean.isEmpty()) sb.append("<p>&nbsp;</p>") else sb.append("<p>").append(esc(clean)).append("</p>")
                }
                if (sb.isEmpty()) "<p>(Empty document)</p>" else sb.toString()
            } finally {
                ex.close()
            }
        }
    }

    // ---------------------------------------------------------------- odt / ods / odp

    private fun odtToHtml(file: File): String {
        return ZipFile(file).use { zip ->
            val entry = zip.getEntry("content.xml") ?: throw IllegalStateException("Not a valid ODF file")
            zip.getInputStream(entry).use { parseOdt(it) }
        }
    }

    private fun parseOdt(input: InputStream): String {
        val p = Xml.newPullParser()
        p.setInput(input, "UTF-8")
        val out = StringBuilder()
        val buf = StringBuilder()
        var inPara = false
        var heading = 0
        var listDepth = 0
        var noteDepth = 0

        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT && out.length < MAX_OUT) {
            when (ev) {
                XmlPullParser.START_TAG -> {
                    when (p.name) {
                        "text:note" -> noteDepth++
                        "text:p" -> if (noteDepth == 0) { inPara = true; buf.setLength(0); heading = 0 }
                        "text:h" -> if (noteDepth == 0) {
                            inPara = true; buf.setLength(0)
                            heading = (p.getAttributeValue(null, "text:outline-level")?.toIntOrNull() ?: 1).coerceIn(1, 6)
                        }
                        "text:list" -> listDepth++
                        "text:s" -> if (inPara && noteDepth == 0) {
                            val c = (p.getAttributeValue(null, "text:c")?.toIntOrNull() ?: 1).coerceIn(1, 200)
                            buf.append("&nbsp;".repeat(c))
                        }
                        "text:tab" -> if (inPara && noteDepth == 0) buf.append("&emsp;")
                        "text:line-break" -> if (inPara && noteDepth == 0) buf.append("<br>")
                        "table:table" -> out.append("<table>")
                        "table:table-row" -> out.append("<tr>")
                        "table:table-cell" -> out.append("<td>")
                        else -> {}
                    }
                }
                XmlPullParser.TEXT -> {
                    if (inPara && noteDepth == 0) buf.append(esc(p.text))
                }
                XmlPullParser.END_TAG -> {
                    when (p.name) {
                        "text:note" -> if (noteDepth > 0) noteDepth--
                        "text:p", "text:h" -> if (noteDepth == 0) {
                            val content = buf.toString()
                            if (content.isEmpty()) out.append("<p>&nbsp;</p>")
                            else if (heading > 0) out.append("<h$heading>$content</h$heading>")
                            else if (listDepth > 0) out.append("<p class=\"li\">&bull;&nbsp;$content</p>")
                            else out.append("<p>$content</p>")
                            buf.setLength(0)
                            inPara = false
                        }
                        "text:list" -> if (listDepth > 0) listDepth--
                        "table:table" -> out.append("</table>")
                        "table:table-row" -> out.append("</tr>")
                        "table:table-cell" -> out.append("</td>")
                        else -> {}
                    }
                }
                else -> {}
            }
            ev = p.next()
        }
        return if (out.isEmpty()) "<p>(Empty document)</p>" else out.toString()
    }

    // ---------------------------------------------------------------- xlsx

    private fun sheetOrder(name: String): Int =
        name.removePrefix("xl/worksheets/sheet").removeSuffix(".xml").toIntOrNull() ?: 0

    private fun xlsxToHtml(file: File): String {
        return ZipFile(file).use { z ->
            val shared = ArrayList<String>()
            z.getEntry("xl/sharedStrings.xml")?.let { e -> z.getInputStream(e).use { parseSharedStrings(it, shared) } }
            val names = ArrayList<String>()
            z.getEntry("xl/workbook.xml")?.let { e -> z.getInputStream(e).use { parseSheetNames(it, names) } }
            val sheets = Collections.list(z.entries())
                .map { it.name }
                .filter { it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml") }
                .sortedBy { sheetOrder(it) }
            val sb = StringBuilder()
            sheets.forEachIndexed { idx, path ->
                if (sb.length < MAX_OUT) {
                    sb.append("<h3>").append(esc(names.getOrNull(idx) ?: "Sheet ${idx + 1}")).append("</h3>")
                    val entry = z.getEntry(path)
                    if (entry != null) z.getInputStream(entry).use { parseSheet(it, shared, sb) }
                }
            }
            if (sb.isEmpty()) "<p>(Empty workbook)</p>" else sb.toString()
        }
    }

    private fun parseSharedStrings(input: InputStream, out: MutableList<String>) {
        val p = Xml.newPullParser()
        p.setInput(input, "UTF-8")
        val cur = StringBuilder()
        var inT = false
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> when (p.name) {
                    "si" -> cur.setLength(0)
                    "t" -> inT = true
                    else -> {}
                }
                XmlPullParser.TEXT -> if (inT) cur.append(p.text)
                XmlPullParser.END_TAG -> when (p.name) {
                    "t" -> inT = false
                    "si" -> out.add(cur.toString())
                    else -> {}
                }
                else -> {}
            }
            ev = p.next()
        }
    }

    private fun parseSheetNames(input: InputStream, out: MutableList<String>) {
        val p = Xml.newPullParser()
        p.setInput(input, "UTF-8")
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG && p.name == "sheet") {
                out.add(p.getAttributeValue(null, "name") ?: "Sheet ${out.size + 1}")
            }
            ev = p.next()
        }
    }

    private fun colIndex(ref: String): Int {
        var n = 0
        for (ch in ref) {
            if (ch.isLetter()) n = n * 26 + (ch.uppercaseChar() - 'A' + 1) else break
        }
        return n - 1
    }

    private fun parseSheet(input: InputStream, shared: List<String>, out: StringBuilder) {
        val p = Xml.newPullParser()
        p.setInput(input, "UTF-8")
        var rows = 0
        var tableOpen = false
        var cellType = ""
        var cellRef = ""
        val value = StringBuilder()
        var inV = false
        var row = ArrayList<String>()

        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT && rows < MAX_ROWS) {
            when (ev) {
                XmlPullParser.START_TAG -> when (p.name) {
                    "row" -> row = ArrayList()
                    "c" -> {
                        cellType = p.getAttributeValue(null, "t") ?: ""
                        cellRef = p.getAttributeValue(null, "r") ?: ""
                        value.setLength(0)
                    }
                    "v", "t" -> inV = true
                    else -> {}
                }
                XmlPullParser.TEXT -> if (inV) value.append(p.text)
                XmlPullParser.END_TAG -> when (p.name) {
                    "v", "t" -> inV = false
                    "c" -> {
                        val idx = (if (cellRef.isEmpty()) row.size else colIndex(cellRef)).coerceIn(0, 200)
                        while (row.size < idx) row.add("")
                        val raw = value.toString()
                        val text = when (cellType) {
                            "s" -> shared.getOrNull(raw.trim().toIntOrNull() ?: -1) ?: ""
                            "b" -> if (raw.trim() == "1") "TRUE" else "FALSE"
                            else -> raw
                        }
                        row.add(text)
                    }
                    "row" -> {
                        if (!tableOpen) { out.append("<table>"); tableOpen = true }
                        out.append("<tr>")
                        for (c in row) out.append("<td>").append(esc(c)).append("</td>")
                        out.append("</tr>")
                        rows++
                    }
                    else -> {}
                }
                else -> {}
            }
            ev = p.next()
        }
        if (tableOpen) out.append("</table>")
        if (rows >= MAX_ROWS) out.append("<p><i>… showing first $MAX_ROWS rows</i></p>")
    }

    // ---------------------------------------------------------------- pptx

    private fun slideOrder(name: String): Int =
        name.removePrefix("ppt/slides/slide").removeSuffix(".xml").toIntOrNull() ?: 0

    private fun pptxToHtml(file: File): String {
        return ZipFile(file).use { z ->
            val slides = Collections.list(z.entries())
                .map { it.name }
                .filter { it.startsWith("ppt/slides/slide") && it.endsWith(".xml") }
                .sortedBy { slideOrder(it) }
            val sb = StringBuilder()
            slides.forEachIndexed { idx, path ->
                sb.append("<h3>Slide ").append(idx + 1).append("</h3>")
                val entry = z.getEntry(path)
                if (entry != null) z.getInputStream(entry).use { parseSlide(it, sb) }
                sb.append("<hr>")
            }
            if (sb.isEmpty()) "<p>(Empty presentation)</p>" else sb.toString()
        }
    }

    private fun parseSlide(input: InputStream, out: StringBuilder) {
        val p = Xml.newPullParser()
        p.setInput(input, "UTF-8")
        val buf = StringBuilder()
        var inT = false
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> when (p.name) {
                    "a:p" -> buf.setLength(0)
                    "a:t" -> inT = true
                    "a:br" -> buf.append("<br>")
                    else -> {}
                }
                XmlPullParser.TEXT -> if (inT) buf.append(esc(p.text))
                XmlPullParser.END_TAG -> when (p.name) {
                    "a:t" -> inT = false
                    "a:p" -> if (buf.isNotEmpty()) { out.append("<p>").append(buf).append("</p>"); buf.setLength(0) }
                    else -> {}
                }
                else -> {}
            }
            ev = p.next()
        }
    }

    // ---------------------------------------------------------------- epub

    private fun readEntry(z: ZipFile, name: String): String? {
        val e = z.getEntry(name) ?: return null
        return z.getInputStream(e).use { String(it.readBytes(), Charsets.UTF_8) }
    }

    private fun attr(tag: String, name: String): String? =
        Regex("\\b$name\\s*=\\s*[\"']([^\"']*)[\"']").find(tag)?.groupValues?.get(1)

    private fun resolvePath(base: String, rel: String): String {
        val parts = ArrayList<String>()
        if (base.isNotEmpty()) parts.addAll(base.split('/'))
        for (seg in rel.split('/')) {
            when (seg) {
                "", "." -> {}
                ".." -> { if (parts.isNotEmpty()) parts.removeAt(parts.size - 1) }
                else -> parts.add(seg)
            }
        }
        return parts.joinToString("/")
    }

    private val bodyRegex = Regex("<body[^>]*>([\\s\\S]*?)</body>", RegexOption.IGNORE_CASE)
    private val scriptStyleRegex = Regex("<(script|style)[\\s\\S]*?</\\1>", RegexOption.IGNORE_CASE)
    private val mediaRegex = Regex("<img[^>]*>|<image[^>]*>|<svg[\\s\\S]*?</svg>", RegexOption.IGNORE_CASE)

    private fun epubToHtml(file: File): String {
        return ZipFile(file).use { z ->
            val container = readEntry(z, "META-INF/container.xml") ?: throw IllegalStateException("Invalid EPUB")
            val opfPath = Regex("full-path=\"([^\"]+)\"").find(container)?.groupValues?.get(1)
                ?: throw IllegalStateException("Invalid EPUB")
            val opf = readEntry(z, opfPath) ?: throw IllegalStateException("Invalid EPUB")
            val base = opfPath.substringBeforeLast('/', "")

            val manifest = HashMap<String, String>()
            for (m in Regex("<item\\b[^>]*>").findAll(opf)) {
                val id = attr(m.value, "id")
                val href = attr(m.value, "href")
                if (id != null && href != null) manifest[id] = href
            }
            val spine = Regex("<itemref\\b[^>]*>").findAll(opf).mapNotNull { attr(it.value, "idref") }.toList()

            val sb = StringBuilder()
            for (id in spine) {
                val href = manifest[id] ?: continue
                val path = resolvePath(base, URLDecoder.decode(href.substringBefore('#'), "UTF-8"))
                val html = readEntry(z, path) ?: continue
                var body = bodyRegex.find(html)?.groupValues?.get(1) ?: html
                body = scriptStyleRegex.replace(body, "")
                body = mediaRegex.replace(body, "")
                sb.append(body).append("<hr>")
                if (sb.length > MAX_OUT) break
            }
            if (sb.isEmpty()) "<p>(Empty book)</p>" else sb.toString()
        }
    }

    // ---------------------------------------------------------------- rtf

    private val rtfSkipWords = setOf(
        "fonttbl", "colortbl", "stylesheet", "info", "pict", "header", "footer", "footnote",
        "generator", "themedata", "colorschememapping", "latentstyles", "datastore",
        "xmlnstbl", "listtable", "listoverridetable", "rsidtbl"
    )

    private fun rtfToHtml(file: File): String {
        val text = String(file.readBytes().let { if (it.size > MAX_TEXT_BYTES * 2) it.copyOf(MAX_TEXT_BYTES * 2) else it }, Charsets.ISO_8859_1)
        val sb = StringBuilder()
        val stack = ArrayList<Boolean>()
        var skip = false
        var uc = 1
        var i = 0
        val n = text.length
        while (i < n) {
            val ch = text[i]
            if (ch == '{') {
                stack.add(skip); i++
            } else if (ch == '}') {
                if (stack.isNotEmpty()) skip = stack.removeAt(stack.size - 1)
                i++
            } else if (ch == '\\') {
                i++
                if (i < n) {
                    val c = text[i]
                    if (c == '\\' || c == '{' || c == '}') {
                        if (!skip) sb.append(c)
                        i++
                    } else if (c == '\'') {
                        val hex = text.substring(minOf(i + 1, n), minOf(i + 3, n))
                        val v = hex.toIntOrNull(16)
                        if (!skip && v != null) {
                            sb.append(String(byteArrayOf(v.toByte()), charset("windows-1252")))
                        }
                        i += 3
                    } else if (c == '*') {
                        skip = true
                        i++
                    } else if (c.isLetter()) {
                        var j = i
                        while (j < n && text[j].isLetter()) j++
                        val word = text.substring(i, j)
                        var k = j
                        if (k < n && text[k] == '-') k++
                        while (k < n && text[k].isDigit()) k++
                        val param = text.substring(j, k).toIntOrNull()
                        i = k
                        if (i < n && text[i] == ' ') i++
                        if (word in rtfSkipWords) {
                            skip = true
                        } else if (word == "par" || word == "line") {
                            if (!skip) sb.append('\n')
                        } else if (word == "tab") {
                            if (!skip) sb.append(' ')
                        } else if (word == "uc") {
                            uc = param ?: 1
                        } else if (word == "u") {
                            if (param != null && !skip) {
                                sb.append((if (param < 0) param + 65536 else param).toChar())
                            }
                            var skipCount = uc
                            while (skipCount > 0 && i < n) {
                                if (text[i] == '\\' && i + 1 < n && text[i + 1] == '\'') i += 4 else i++
                                skipCount--
                            }
                        }
                    } else {
                        i++
                    }
                }
            } else if (ch == '\r' || ch == '\n') {
                i++
            } else {
                if (!skip) sb.append(ch)
                i++
            }
        }
        val html = StringBuilder()
        for (line in sb.toString().split('\n')) {
            val t = line.trim()
            if (t.isEmpty()) html.append("<p>&nbsp;</p>") else html.append("<p>").append(esc(t)).append("</p>")
        }
        return html.toString()
    }

    // ---------------------------------------------------------------- page wrapper

    fun wrapHtml(body: String, dark: Boolean): String {
        val bg = if (dark) "#121212" else "#ffffff"
        val fg = if (dark) "#e6e6e6" else "#1a1a1a"
        val border = if (dark) "#777777" else "#999999"
        val codeBg = if (dark) "#1e1e1e" else "#f3f3f3"
        val link = if (dark) "#8ab4f8" else "#1a5fb4"
        return """<!DOCTYPE html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<style>
body{margin:0;padding:16px;background:$bg;color:$fg;font-family:sans-serif;font-size:16px;line-height:1.55;word-wrap:break-word}
p{margin:0 0 10px 0;white-space:pre-wrap}
p.li{padding-left:12px}
h1,h2,h3,h4,h5,h6{margin:16px 0 8px 0;line-height:1.25}
a{color:$link}
table{border-collapse:collapse;max-width:100%;margin:8px 0}
td,th{border:1px solid $border;padding:4px 6px;vertical-align:top;text-align:left}
th{font-weight:bold}
pre{white-space:pre-wrap;word-wrap:break-word;font-family:monospace;font-size:13px;line-height:1.45;background:$codeBg;padding:10px;border-radius:6px;margin:0}
code{font-family:monospace;background:$codeBg;padding:1px 4px;border-radius:4px}
blockquote{margin:8px 0;padding-left:12px;border-left:3px solid $border}
hr{border:0;border-top:1px solid $border;margin:16px 0}
img{max-width:100%}
</style></head><body>$body</body></html>"""
    }
}
