package com.github.naofum.daisydownloader.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// 高コントラストで読みやすい配色（動的カラーは使わない）
private val LightColors = lightColorScheme(
    primary = Color(0xFF0B4F9C),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD6E3FF),
    onPrimaryContainer = Color(0xFF001B3F),
    secondary = Color(0xFF3F5F90),
    onSecondary = Color.White,
    background = Color(0xFFFDFDFD),
    onBackground = Color(0xFF111111),
    surface = Color(0xFFFDFDFD),
    onSurface = Color(0xFF111111),
    surfaceVariant = Color(0xFFE7ECF3),
    onSurfaceVariant = Color(0xFF1F2933),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF7F9FC),
    surfaceContainer = Color(0xFFF1F4F9),
    surfaceContainerHigh = Color(0xFFEBEFF5),
    surfaceContainerHighest = Color(0xFFE5E9F0),
    outline = Color(0xFF5F6B7A),
    error = Color(0xFFB3261E),
    onError = Color.White,
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFA8C7FA),
    onPrimary = Color(0xFF00315F),
    primaryContainer = Color(0xFF0B4F9C),
    onPrimaryContainer = Color(0xFFD6E3FF),
    secondary = Color(0xFFB4C7E7),
    onSecondary = Color(0xFF1B2F4F),
    background = Color(0xFF121417),
    onBackground = Color(0xFFF2F3F5),
    surface = Color(0xFF121417),
    onSurface = Color(0xFFF2F3F5),
    surfaceVariant = Color(0xFF2A2F36),
    onSurfaceVariant = Color(0xFFDDE3EA),
    surfaceContainerLowest = Color(0xFF0C0E11),
    surfaceContainerLow = Color(0xFF191C20),
    surfaceContainer = Color(0xFF1D2024),
    surfaceContainerHigh = Color(0xFF272A2F),
    surfaceContainerHighest = Color(0xFF32353A),
    outline = Color(0xFF9AA6B5),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
)

// 既定よりやや大きめ。sp のためシステムの文字サイズ設定に追従する。
private val AppTypography = Typography().let { base ->
    base.copy(
        titleLarge = base.titleLarge.copy(fontSize = 28.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold),
        headlineSmall = base.headlineSmall.copy(fontSize = 24.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold),
        titleMedium = base.titleMedium.copy(fontSize = 22.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold),
        bodyLarge = base.bodyLarge.copy(fontSize = 19.sp, lineHeight = 30.sp),
        bodyMedium = base.bodyMedium.copy(fontSize = 17.sp, lineHeight = 27.sp),
        labelLarge = base.labelLarge.copy(fontSize = 19.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold),
    )
}

@Composable
fun DaisyDownloaderTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    MaterialTheme(
        colorScheme = if (dark) DarkColors else LightColors,
        typography = AppTypography,
        content = content,
    )
}
