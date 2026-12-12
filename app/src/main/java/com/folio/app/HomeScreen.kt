package com.folio.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    recents: List<Recent>,
    updater: UpdateController,
    onPick: () -> Unit,
    onOpen: (Recent) -> Unit,
    onRemove: (Recent) -> Unit
) {
    var showFormats by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Folio") },
                actions = {
                    IconButton(onClick = { showFormats = true }) {
                        Icon(Icons.Default.Info, contentDescription = "Supported formats")
                    }
                }
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onPick,
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text("Open file") }
            )
        }
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize()) {
            item {
                UpdateCard(updater, Modifier.padding(16.dp, 8.dp, 16.dp, 8.dp))
            }
            if (recents.isEmpty()) {
                item {
                    Box(
                        Modifier.fillMaxWidth().padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "Open any of ${Formats.total} file types to start reading.",
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }
                }
            } else {
                item {
                    Text(
                        "Recent",
                        modifier = Modifier.padding(16.dp, 12.dp, 16.dp, 4.dp),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                items(recents, key = { it.uri }) { r ->
                    ListItem(
                        headlineContent = { Text(r.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = {
                            Text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(r.time)))
                        },
                        leadingContent = { TypeBadge(r.name) },
                        trailingContent = {
                            IconButton(onClick = { onRemove(r) }) {
                                Icon(Icons.Default.Close, contentDescription = "Remove")
                            }
                        },
                        modifier = Modifier.clickable { onOpen(r) }
                    )
                }
                item { Box(Modifier.padding(40.dp)) {} }
            }
        }
    }

    if (showFormats) {
        AlertDialog(
            onDismissRequest = { showFormats = false },
            title = { Text("${Formats.total} supported formats") },
            text = {
                Column {
                    Formats.groups.forEach { (group, exts) ->
                        Text(group, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                        Text(
                            exts.joinToString("  ·  "),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(bottom = 10.dp)
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showFormats = false }) { Text("Close") } }
        )
    }
}

@Composable
private fun TypeBadge(name: String) {
    val ext = name.substringAfterLast('.', "FILE").uppercase().take(4)
    val color = when (ext) {
        "PDF" -> Color(0xFFD32F2F)
        "DOC", "DOCX", "DOCM", "ODT", "RTF" -> Color(0xFF1976D2)
        "XLSX", "CSV", "TSV" -> Color(0xFF2E7D32)
        "PPTX" -> Color(0xFFE65100)
        "EPUB" -> Color(0xFF6A1B9A)
        "PNG", "JPG", "JPEG", "WEBP", "GIF" -> Color(0xFF00838F)
        else -> Color(0xFF546E7A)
    }
    Surface(shape = RoundedCornerShape(6.dp), color = color) {
        Text(
            ext,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelMedium,
            color = Color.White
        )
    }
}
