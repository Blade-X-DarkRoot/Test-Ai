package com.omnicode.ai.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val OmniColorScheme = darkColorScheme(
    primary = Color(0xFF58A6FF),
    secondary = Color(0xFF3FB950),
    background = Color(0xFF0D1117),
    surface = Color(0xFF161B22),
    onPrimary = Color.Black,
    onBackground = Color(0xFFC9D1D9),
    onSurface = Color(0xFFC9D1D9)
)

@Composable
fun OmniCodeTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = OmniColorScheme, content = content)
}
