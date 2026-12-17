package com.androidscan.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.androidscan.app.data.ScanEntity
import com.androidscan.app.data.ScanRepository
import kotlinx.coroutines.delay

@Composable
fun ScanDetailScreen(
    localId: String,
    repository: ScanRepository,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var scan by remember { mutableStateOf<ScanEntity?>(null) }

    LaunchedEffect(localId) {
        while (true) {
            val current = repository.getScan(localId)
            scan = current
            if (current != null &&
                current.serverId != null &&
                current.status !in setOf("done", "failed", "pending_upload", "uploading")
            ) {
                runCatching { scan = repository.refresh(current) }
            }
            delay(3000)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = onBack) { Text("Back") }
            Spacer(Modifier.width(12.dp))
            Text("Scan details", style = MaterialTheme.typography.titleLarge)
        }
        Spacer(Modifier.height(16.dp))

        val current = scan
        if (current == null) {
            Text("Loading…")
        } else {
            Text(current.title, style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(6.dp))
            Text(
                "${current.preset} · ${current.status.replace('_', ' ')} · ${current.progress}%",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(12.dp))
            LinearProgressIndicator(
                progress = { current.progress / 100f },
                modifier = Modifier.fillMaxWidth(),
            )
            if (!current.error.isNullOrBlank()) {
                Spacer(Modifier.height(12.dp))
                Text(current.error, color = MaterialTheme.colorScheme.error)
            }
            if (current.status == "done" && !current.artifactUrl.isNullOrBlank()) {
                Spacer(Modifier.height(20.dp))
                Button(
                    onClick = {
                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(current.artifactUrl))
                        runCatching { context.startActivity(intent) }
                    },
                ) {
                    Text("Open / download GLB")
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "Presigned link expires in about an hour.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Spacer(Modifier.height(16.dp))
            Text("Local id: ${current.localId}", style = MaterialTheme.typography.bodySmall)
            current.serverId?.let {
                Text("Server id: $it", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
