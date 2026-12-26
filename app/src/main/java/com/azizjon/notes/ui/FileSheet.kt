package com.azizjon.notes.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.os.Build
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.azizjon.notes.R
import com.azizjon.notes.life.FileExport
import com.azizjon.notes.life.RepoFile
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * What to do with a file of the repo that is no note, such as a PDF or a picture: open it in another
 * app, save it to the phone's Downloads, or share it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileSheet(path: String, export: FileExport, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val name = path.substringAfterLast('/')
    val type = FileExport.mimeType(name)
    var size by remember(path) { mutableStateOf<Long?>(null) }
    var busy by remember(path) { mutableStateOf(false) }
    // What the save button says once the file is saved.
    var saved by rememberSaveable(path) { mutableStateOf<String?>(null) }
    var problem by remember(path) { mutableStateOf<String?>(null) }

    LaunchedEffect(path) { size = export.size(path) }

    fun act(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        problem = null
        scope.launch {
            try {
                action()
            } catch (_: ActivityNotFoundException) {
                problem = "No app on this phone opens this kind of file. You can still save it or share it."
            } catch (e: IOException) {
                problem = "That did not work: ${e.message ?: "the file could not be copied"}"
            } finally {
                busy = false
            }
        }
    }

    fun open() = act {
        val copy = export.copyForApps(path)
        context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(copy, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    fun share() = act {
        val copy = export.copyForApps(path)
        val send = Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, copy).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // The clip lets Android's share screen show the file too.
        send.clipData = ClipData.newRawUri(name, copy)
        context.startActivity(Intent.createChooser(send, null))
    }

    // Android 8 and 9 let an app into Downloads only with a permission, so there the user picks the place.
    val placePicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(type)) { target ->
        if (target != null) {
            act {
                export.writeTo(path, target)
                saved = "Saved"
            }
        }
    }

    fun save() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            act {
                val savedAs = export.saveToDownloads(path)
                saved = if (savedAs == name) "Saved to Downloads" else "Saved to Downloads as $savedAs"
            }
        } else {
            placePicker.launch(name)
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
            Column(Modifier.padding(horizontal = 24.dp)) {
                Text(name, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    listOfNotNull(
                        RepoFile.kindOf(name),
                        size?.let { Formatter.formatShortFileSize(context, it) },
                        path.substringBeforeLast('/', "").ifEmpty { null },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(12.dp))
            FileAction(painterResource(R.drawable.ic_open), "Open", enabled = !busy, onClick = ::open)
            val done = saved
            if (done == null) {
                FileAction(painterResource(R.drawable.ic_download), "Save to Downloads", enabled = !busy, onClick = ::save)
            } else {
                FileAction(rememberVectorPainter(Icons.Filled.Check), done, enabled = false, onClick = {})
            }
            FileAction(rememberVectorPainter(Icons.Filled.Share), "Share", enabled = !busy, onClick = ::share)
            problem?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun FileAction(icon: Painter, label: String, enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 20.dp))
    }
}
