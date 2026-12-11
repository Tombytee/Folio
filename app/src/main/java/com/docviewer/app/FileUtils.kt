package com.docviewer.app

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

enum class DocType { PDF, DOCX, DOC, UNKNOWN }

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
            // ignore, fall back below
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

    fun detect(file: File): DocType {
        val buf = ByteArray(1024)
        val n = file.inputStream().use { it.read(buf) }
        if (n <= 0) return DocType.UNKNOWN
        val head = String(buf, 0, n, Charsets.ISO_8859_1)
        if (head.contains("%PDF")) return DocType.PDF
        val b0 = buf[0].toInt() and 0xFF
        val b1 = buf[1].toInt() and 0xFF
        if (b0 == 0x50 && b1 == 0x4B) {
            return try {
                ZipFile(file).use { z -> if (z.getEntry("word/document.xml") != null) DocType.DOCX else DocType.UNKNOWN }
            } catch (e: Exception) {
                DocType.UNKNOWN
            }
        }
        if (n >= 4 && b0 == 0xD0 && b1 == 0xCF && (buf[2].toInt() and 0xFF) == 0x11 && (buf[3].toInt() and 0xFF) == 0xE0) {
            return DocType.DOC
        }
        return DocType.UNKNOWN
    }
}
