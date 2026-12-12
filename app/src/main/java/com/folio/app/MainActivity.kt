package com.folio.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

class MainActivity : ComponentActivity() {

    private var current by mutableStateOf<Uri?>(null)
    private val recents = mutableStateListOf<Recent>()
    private lateinit var store: RecentStore
    private lateinit var updater: UpdateController

    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: Exception) {
                // not every provider allows persistable permission
            }
            openUri(uri)
        }
    }

    private fun refresh(list: List<Recent>) {
        recents.clear()
        recents.addAll(list)
    }

    private fun openUri(uri: Uri) {
        val name = FileUtils.displayName(this, uri)
        refresh(store.add(uri.toString(), name))
        current = uri
    }

    private fun handleIntent(i: Intent?) {
        val data = i?.data
        if (i?.action == Intent.ACTION_VIEW && data != null) openUri(data)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = RecentStore(this)
        updater = UpdateController(this)
        refresh(store.load())
        if (savedInstanceState == null) handleIntent(intent)

        setContent {
            FolioTheme {
                LaunchedEffect(Unit) { updater.autoCheck() }
                val uri = current
                BackHandler(enabled = uri != null) { current = null }
                if (uri == null) {
                    HomeScreen(
                        recents = recents,
                        updater = updater,
                        onPick = { picker.launch(arrayOf("*/*")) },
                        onOpen = {
                            current = Uri.parse(it.uri)
                            refresh(store.add(it.uri, it.name))
                        },
                        onRemove = { refresh(store.remove(it.uri)) }
                    )
                    UpdateDialog(updater)
                } else {
                    key(uri) {
                        ViewerScreen(uri = uri, onBack = { current = null })
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        updater.onResume()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onDestroy() {
        super.onDestroy()
        updater.close()
    }
}
