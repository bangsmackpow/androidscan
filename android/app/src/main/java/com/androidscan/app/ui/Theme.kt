package com.androidscan.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val AndroidScanColors = lightColorScheme(
    primary = Color(0xFF2F6FED),
    onPrimary = Color.White,
    secondary = Color(0xFF4F5B6B),
    background = Color(0xFFF7F8FA),
    surface = Color.White,
    error = Color(0xFFBA1A1A),
)

@Composable
fun AndroidScanTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = AndroidScanColors,
        content = content,
    )
}
