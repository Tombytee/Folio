package com.folio.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

enum class DocKind {
    PDF, DOCX, DOC, ODT, XLSX, PPTX, EPUB, RTF, IMAGE, HTML, MARKDOWN, CSV, TEXT, UNSUPPORTED
}

/** The 35 formats Folio officially supports (shown in the app). */
object Formats {
    val groups: List<Pair<String, List<String>>> = listOf(
        "Documents" to listOf("PDF", "DOC", "DOCX", "DOCM", "ODT", "RTF", "EPUB"),
        "Sheets & slides" to listOf("XLSX", "CSV", "TSV", "PPTX"),
        "Web & markup" to listOf("HTML", "HTM", "MD", "XML"),
        "Text & config" to listOf("TXT", "LOG", "JSON", "YAML", "YML", "INI", "SRT"),
        "Code" to listOf("PY", "JS", "JAVA", "KT", "C", "CPP", "SQL", "SH"),
        "Images" to listOf("PNG", "JPG", "JPEG", "WEBP", "GIF")
    )
    val total: Int = groups.sumOf { it.second.size }
}

object FileUtils {

    fun displayName(ctx: Context, uri: Uri): String {
        try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (i >= 0) {
                        val n = c.getString(i)
                        if (!n.isNullOrBlank()) return n
                    }
                }
            }
        } catch (e: Exception) {
            // fall through
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "Document"
    }

    fun copyToCache(ctx: Context, uri: Uri): File {
        val dir = File(ctx.cacheDir, "docs")
        dir.mkdirs()
        dir.listFiles()?.forEach { it.delete() }
        val out = File(dir, "doc_" + System.nanoTime() + ".bin")
        val input = ctx.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open file")
        input.use { ins -> out.outputStream().use { ins.copyTo(it) } }
        return out
    }

    fun detect(file: File, name: String): DocKind {
        val buf = ByteArray(2048)
        val n = file.inputStream().use { it.read(buf) }
        if (n <= 0) return DocKind.UNSUPPORTED
        val ext = name.substringAfterLast('.', "").lowercase()
        val head = String(buf, 0, n, Charsets.ISO_8859_1)
        val b0 = buf[0].toInt() and 0xFF
        val b1 = if (n > 1) buf[1].toInt() and 0xFF else 0
        val b2 = if (n > 2) buf[2].toInt() and 0xFF else 0
        val b3 = if (n > 3) buf[3].toInt() and 0xFF else 0

        if (head.startsWith("%PDF-") || (ext == "pdf" && head.contains("%PDF-"))) return DocKind.PDF
        if (b0 == 0x50 && b1 == 0x4B) return zipKind(file)
        if (b0 == 0xD0 && b1 == 0xCF && b2 == 0x11 && b3 == 0xE0) return DocKind.DOC
        if (head.startsWith("{\\rtf")) return DocKind.RTF
        if (b0 == 0x89 && head.startsWith("\u0089PNG")) return DocKind.IMAGE
        if (b0 == 0xFF && b1 == 0xD8 && b2 == 0xFF) return DocKind.IMAGE
        if (head.startsWith("GIF8")) return DocKind.IMAGE
        if (head.startsWith("RIFF") && n >= 12 && head.substring(8, 12) == "WEBP") return DocKind.IMAGE
        if (head.startsWith("BM") && ext == "bmp") return DocKind.IMAGE

        for (i in 0 until n) if (buf[i].toInt() == 0) return DocKind.UNSUPPORTED

        return when (ext) {
            "html", "htm", "xhtml" -> DocKind.HTML
            "md", "markdown" -> DocKind.MARKDOWN
            "csv", "tsv" -> DocKind.CSV
            else -> DocKind.TEXT
        }
    }

    private fun zipKind(file: File): DocKind {
        return try {
            ZipFile(file).use { z ->
                when {
                    z.getEntry("word/document.xml") != null -> DocKind.DOCX
                    z.getEntry("xl/workbook.xml") != null -> DocKind.XLSX
                    z.getEntry("ppt/presentation.xml") != null -> DocKind.PPTX
                    z.getEntry("META-INF/container.xml") != null -> DocKind.EPUB
                    z.getEntry("content.xml") != null -> DocKind.ODT
                    else -> DocKind.UNSUPPORTED
                }
            }
        } catch (e: Exception) {
            DocKind.UNSUPPORTED
        }
    }

    fun decodeImage(file: File): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (maxDim / sample > 2560) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeFile(file.path, opts)
    }
}
