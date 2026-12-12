package com.folio.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.util.Locale

private fun formatSize(bytes: Long): String =
    String.format(Locale.US, "%.1f MB", bytes / 1048576.0)

@Composable
fun UpdateCard(c: UpdateController, modifier: Modifier = Modifier) {
    val s = c.state
    val status: String = when (s) {
        is UpdateState.Idle -> "Keep Folio up to date"
        is UpdateState.Checking -> "Checking for updates…"
        is UpdateState.UpToDate -> "You're on the latest version"
        is UpdateState.CheckFailed -> s.message
        is UpdateState.Available -> "Version ${s.info.version} is available"
        is UpdateState.Downloading -> if (s.progress >= 0) "Downloading update… ${s.progress}%" else "Downloading update…"
        is UpdateState.NeedsPermission -> "Permission needed to install"
        is UpdateState.ReadyToInstall -> "Update ready to install"
        is UpdateState.DownloadFailed -> "Update failed"
    }
    val label: String = when (s) {
        is UpdateState.Available, is UpdateState.Downloading,
        is UpdateState.NeedsPermission, is UpdateState.DownloadFailed -> "View update"
        is UpdateState.ReadyToInstall -> "Install"
        else -> "Check for updates"
    }
    val checking = s is UpdateState.Checking

    Card(modifier = modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("Folio ${c.currentVersion}", style = MaterialTheme.typography.titleMedium)
                Text(
                    status,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.width(12.dp))
            FilledTonalButton(
                enabled = !checking,
                onClick = {
                    when (s) {
                        is UpdateState.ReadyToInstall -> c.install(s.info)
                        is UpdateState.Available, is UpdateState.Downloading,
                        is UpdateState.NeedsPermission, is UpdateState.DownloadFailed -> c.showDialog()
                        else -> c.check(manual = true)
                    }
                }
            ) {
                if (checking) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(8.dp))
                Text(label)
            }
        }
    }
}

@Composable
fun UpdateDialog(c: UpdateController) {
    if (!c.dialogVisible) return
    when (val s = c.state) {
        is UpdateState.Available -> AlertDialog(
            onDismissRequest = { c.dismiss() },
            title = { Text("Update available") },
            text = {
                Column {
                    Text("Folio ${s.info.version} is ready. You have ${c.currentVersion}.")
                    if (s.info.size > 0) {
                        Text(
                            "Download size: ${formatSize(s.info.size)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (s.info.notes.isNotBlank()) {
                        Spacer(Modifier.height(12.dp))
                        Text("What's new", style = MaterialTheme.typography.titleSmall)
                        Column(Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState())) {
                            Text(s.info.notes, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { c.startDownload(s.info) }) { Text("Update") } },
            dismissButton = { TextButton(onClick = { c.dismiss() }) { Text("Later") } }
        )

        is UpdateState.Downloading -> AlertDialog(
            onDismissRequest = { c.dismiss() },
            title = { Text("Downloading update") },
            text = {
                Column {
                    if (s.progress >= 0) {
                        LinearProgressIndicator(progress = { s.progress / 100f }, modifier = Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(if (s.progress >= 0) "${s.progress}%" else "Starting…")
                }
            },
            confirmButton = { TextButton(onClick = { c.dismiss() }) { Text("Hide") } },
            dismissButton = { TextButton(onClick = { c.cancelDownload() }) { Text("Cancel") } }
        )

        is UpdateState.NeedsPermission -> AlertDialog(
            onDismissRequest = { c.dismiss() },
            title = { Text("Allow installing updates") },
            text = {
                Text(
                    "Android needs your permission before Folio can install updates. " +
                        "Tap \"Open settings\", turn on \"Allow from this source\", then come back to Folio."
                )
            },
            confirmButton = { TextButton(onClick = { c.openInstallSettings() }) { Text("Open settings") } },
            dismissButton = { TextButton(onClick = { c.dismiss() }) { Text("Cancel") } }
        )

        is UpdateState.ReadyToInstall -> AlertDialog(
            onDismissRequest = { c.dismiss() },
            title = { Text("Ready to install") },
            text = { Text("Folio ${s.info.version} has been downloaded.") },
            confirmButton = { TextButton(onClick = { c.install(s.info) }) { Text("Install") } },
            dismissButton = { TextButton(onClick = { c.dismiss() }) { Text("Later") } }
        )

        is UpdateState.DownloadFailed -> AlertDialog(
            onDismissRequest = { c.dismiss() },
            title = { Text("Update failed") },
            text = { Text(s.message) },
            confirmButton = { TextButton(onClick = { c.startDownload(s.info) }) { Text("Retry") } },
            dismissButton = { TextButton(onClick = { c.dismiss() }) { Text("Close") } }
        )

        else -> {}
    }
}
