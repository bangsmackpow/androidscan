package com.androidscan.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.androidscan.app.data.ScanRepository
import kotlinx.coroutines.delay

private val inProgressStatuses = setOf(
    "uploading",
    "queued",
    "preprocessing",
    "structure_from_motion",
    "meshing",
    "texturing",
)

@Composable
fun ScanListScreen(
    repository: ScanRepository,
    onNewScan: (String) -> Unit,
    onOpenScan: (String) -> Unit,
) {
    val scans by remember { repository.observeScans() }.collectAsState(initial = emptyList())

    LaunchedEffect(Unit) {
        while (true) {
            runCatching { repository.refreshActive() }
            delay(4000)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
    ) {
        Text("AndroidScan", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(4.dp))
        Text(
            "Photogrammetry scans on your self-hosted backend",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = { onNewScan("standard") }) { Text("New scan") }
            OutlinedButton(onClick = { onNewScan("draft") }) { Text("Quick draft") }
        }
        Spacer(Modifier.height(16.dp))

        if (scans.isEmpty()) {
            Text(
                "No scans yet. Capture 30–50 overlapping photos while walking around an object.",
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                items(scans, key = { it.localId }) { scan ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenScan(scan.localId) },
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            Text(scan.title, style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "${scan.preset} · ${scan.status.replace('_', ' ')}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            if (scan.status in inProgressStatuses) {
                                Spacer(Modifier.height(8.dp))
                                LinearProgressIndicator(
                                    progress = { scan.progress / 100f },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            if (!scan.error.isNullOrBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    scan.error,
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
