package com.docviewer.app

import android.util.Xml
import org.apache.poi.hwpf.extractor.WordExtractor
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.util.zip.ZipFile

object Converters {

    private fun esc(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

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
        while (ev != XmlPullParser.END_DOCUMENT) {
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

    fun wrapHtml(body: String, dark: Boolean): String {
        val bg = if (dark) "#121212" else "#ffffff"
        val fg = if (dark) "#e6e6e6" else "#1a1a1a"
        val border = if (dark) "#777777" else "#999999"
        return """<!DOCTYPE html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<style>
body{margin:0;padding:16px;background:$bg;color:$fg;font-family:sans-serif;font-size:16px;line-height:1.55;word-wrap:break-word}
p{margin:0 0 10px 0;white-space:pre-wrap}
p.li{padding-left:12px}
h1,h2,h3,h4,h5,h6{margin:16px 0 8px 0;line-height:1.25}
table{border-collapse:collapse;max-width:100%;margin:8px 0}
td{border:1px solid $border;padding:4px 6px;vertical-align:top}
</style></head><body>$body</body></html>"""
    }
}
