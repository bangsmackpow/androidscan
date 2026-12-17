package com.androidscan.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.androidscan.app.data.ScanRepository

sealed interface Screen {
    data object ScanList : Screen
    data class Capture(val preset: String) : Screen
    data class Detail(val localId: String) : Screen
}

@Composable
fun AndroidScanRoot() {
    val context = LocalContext.current
    val repository = remember { ScanRepository.create(context) }
    var screen by remember { mutableStateOf<Screen>(Screen.ScanList) }

    BackHandler(enabled = screen != Screen.ScanList) {
        screen = Screen.ScanList
    }

    when (val current = screen) {
        Screen.ScanList -> ScanListScreen(
            repository = repository,
            onNewScan = { preset -> screen = Screen.Capture(preset) },
            onOpenScan = { localId -> screen = Screen.Detail(localId) },
        )

        is Screen.Capture -> CaptureScreen(
            preset = current.preset,
            onBack = { screen = Screen.ScanList },
            onQueued = { localId -> screen = Screen.Detail(localId) },
        )

        is Screen.Detail -> ScanDetailScreen(
            localId = current.localId,
            repository = repository,
            onBack = { screen = Screen.ScanList },
        )
    }
}
