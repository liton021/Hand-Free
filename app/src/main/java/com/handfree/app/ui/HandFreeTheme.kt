package com.handfree.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Cloud = Color(0xFFF4F7FB)
val Ink = Color(0xFF172746)
val Ocean = Color(0xFF3265DB)
val Iris = Color(0xFF7360C8)
val Signal = Color(0xFF137C6B)
val Slate = Color(0xFF54647D)

@Composable
fun HandFreeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Ocean,
            onPrimary = Color.White,
            primaryContainer = Color(0xFFE5ECFF),
            onPrimaryContainer = Ink,
            secondary = Iris,
            background = Cloud,
            onBackground = Ink,
            surface = Color.White,
            onSurface = Ink,
            surfaceVariant = Color(0xFFEAF0F8),
            onSurfaceVariant = Slate,
            outline = Color(0xFF7A879C),
            outlineVariant = Color(0xFFD9E2EF),
            error = Color(0xFFAB3541),
            errorContainer = Color(0xFFFFEDEF),
        ),
        typography = Typography(),
        content = content,
    )
}
