package com.folio.app

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

sealed interface LoadState {
    object Loading : LoadState
    class Pdf(val holder: PdfHolder) : LoadState
    class Html(val html: String, val raw: Boolean) : LoadState
    class Image(val bitmap: Bitmap) : LoadState
    class Error(val message: String) : LoadState
}

private fun loadFile(ctx: Context, uri: Uri, name: String): LoadState {
    return try {
        val file = FileUtils.copyToCache(ctx, uri)
        when (val kind = FileUtils.detect(file, name)) {
            DocKind.PDF -> LoadState.Pdf(PdfHolder(file))
            DocKind.IMAGE -> LoadState.Image(
                FileUtils.decodeImage(file) ?: throw IOException("Could not decode image")
            )
            DocKind.HTML -> LoadState.Html(Converters.readText(file), raw = true)
            DocKind.UNSUPPORTED -> {
                val ext = name.substringAfterLast('.', "")
                LoadState.Error(
                    "Folio can't open this file type" + (if (ext.isNotEmpty()) " (.$ext)" else "") + ".\n" +
                        "Tap the info icon on the home screen to see supported formats."
                )
            }
            else -> LoadState.Html(Converters.toHtml(kind, file, name), raw = false)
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
    val ctx = LocalContext.current
    val name = remember(uri) { FileUtils.displayName(ctx, uri) }
    val state by produceState<LoadState>(LoadState.Loading, uri) {
        value = withContext(Dispatchers.IO) { loadFile(ctx, uri, name) }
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
                is LoadState.Html -> HtmlViewer(content = s.html, raw = s.raw)
                is LoadState.Image -> ImageViewer(s.bitmap)
                is LoadState.Error -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(s.message, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

@Composable
fun HtmlViewer(content: String, raw: Boolean) {
    val dark = isSystemInDarkTheme()
    val html = remember(content, raw, dark) { if (raw) content else Converters.wrapHtml(content, dark) }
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
                settings.blockNetworkLoads = true
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true
                }
                setBackgroundColor(if (dark && !raw) 0xFF121212.toInt() else 0xFFFFFFFF.toInt())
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

@Composable
fun ImageViewer(bitmap: Bitmap) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    Box(
        Modifier
            .fillMaxSize()
            .clipToBounds()
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    scale = (scale * zoom).coerceIn(1f, 6f)
                    offset = if (scale <= 1f) Offset.Zero else offset + pan
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(
                    scaleX = scale,
                    scaleY = scale,
                    translationX = offset.x,
                    translationY = offset.y
                )
        )
    }
}
