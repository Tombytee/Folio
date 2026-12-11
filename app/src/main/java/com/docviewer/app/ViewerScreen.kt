package com.docviewer.app

import android.content.Context
import android.net.Uri
import android.webkit.WebView
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed interface LoadState {
    object Loading : LoadState
    class Pdf(val holder: PdfHolder) : LoadState
    class Doc(val body: String) : LoadState
    class Error(val message: String) : LoadState
}

private fun loadFile(ctx: Context, uri: Uri): LoadState {
    return try {
        val file = FileUtils.copyToCache(ctx, uri)
        when (FileUtils.detect(file)) {
            DocType.PDF -> LoadState.Pdf(PdfHolder(file))
            DocType.DOCX -> LoadState.Doc(Converters.docxToHtml(file))
            DocType.DOC -> LoadState.Doc(Converters.docToHtml(file))
            DocType.UNKNOWN -> LoadState.Error("Unsupported file. Please open a PDF, DOC or DOCX file.")
        }
    } catch (e: SecurityException) {
        LoadState.Error("This file is password protected or access was denied.")
    } catch (e: Throwable) {
        LoadState.Error("Could not open this file.\n(${e.javaClass.simpleName}: ${e.message})")
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewerScreen(uri: Uri, onBack: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val name = remember(uri) { FileUtils.displayName(ctx, uri) }
    val state by produceState<LoadState>(LoadState.Loading, uri) {
        value = withContext(Dispatchers.IO) { loadFile(ctx, uri) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (val s = state) {
                is LoadState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                is LoadState.Pdf -> PdfViewer(holder = s.holder, prefKey = uri.toString())
                is LoadState.Doc -> DocViewer(body = s.body)
                is LoadState.Error -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(s.message, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

@Composable
fun DocViewer(body: String) {
    val dark = isSystemInDarkTheme()
    val html = remember(body, dark) { Converters.wrapHtml(body, dark) }
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { c ->
            WebView(c).apply {
                settings.javaScriptEnabled = false
                settings.setSupportZoom(true)
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                setBackgroundColor(if (dark) 0xFF121212.toInt() else 0xFFFFFFFF.toInt())
            }
        },
        update = { wv ->
            if (wv.tag != html) {
                wv.tag = html
                wv.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
            }
        },
        onRelease = { it.destroy() }
    )
}
