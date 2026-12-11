package com.docviewer.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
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
    onPick: () -> Unit,
    onOpen: (Recent) -> Unit,
    onRemove: (Recent) -> Unit
) {
    Scaffold(
        topBar = { TopAppBar(title = { Text("Doc Viewer") }) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onPick,
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text("Open file") }
            )
        }
    ) { pad ->
        if (recents.isEmpty()) {
            Box(
                Modifier.padding(pad).fillMaxSize().padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "Open a PDF, DOC or DOCX file to start reading.",
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyLarge
                )
            }
        } else {
            LazyColumn(Modifier.padding(pad)) {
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
            }
        }
    }
}

@Composable
private fun TypeBadge(name: String) {
    val ext = name.substringAfterLast('.', "DOC").uppercase().take(4)
    val color = if (ext == "PDF") Color(0xFFD32F2F) else Color(0xFF1976D2)
    Surface(shape = RoundedCornerShape(6.dp), color = color) {
        Text(
            ext,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelMedium,
            color = Color.White
        )
    }
}
