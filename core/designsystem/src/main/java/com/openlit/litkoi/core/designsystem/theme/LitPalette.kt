package com.openlit.litkoi.core.designsystem.theme

import android.content.res.Resources
import android.os.Build
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import ui.feice.mochi.ios.iosColorScheme
import ui.feice.mochi.theme.ColorSchemeMode
import ui.feice.mochi.theme.MochiColorScheme
import ui.feice.mochi.theme.darkColorScheme
import ui.feice.mochi.theme.lightColorScheme

val LitSeedColor = Color(0xFF4659C7)

data class LitPalette(
    val dark: Boolean,
    val dynamicColor: Boolean,
    val seed: Long = 0L,
    val look: LitLook = LitLook.Material,
    val paletteStyle: LitPaletteStyle = LitPaletteStyle.Vibrant,
) {
    val seedColor: Color get() = if (seed == 0L) LitSeedColor else Color(seed)
}

//小组件跑在 RemoteViews 上，没有 Compose 运行时，拿不到 MochiTheme.colorScheme，只能自己算一份。
fun LitPalette.toColorSchemeMode(): ColorSchemeMode = when {
    dynamicColor && dark -> ColorSchemeMode.MonetDark
    dynamicColor -> ColorSchemeMode.MonetLight
    dark -> ColorSchemeMode.Dark
    else -> ColorSchemeMode.Light
}

fun readLitWallpaperSeed(resources: Resources): Long? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
    return try {
        resources.getColor(android.R.color.system_accent1_500, null).toLong() and 0xFFFFFFFFL
    } catch (_: Resources.NotFoundException) {
        null
    }
}

fun LitPalette.toMochiColorScheme(wallpaperSeed: Long? = null): MochiColorScheme = when (look) {
    LitLook.Ios -> iosColorScheme(isDark = dark)
    LitLook.Material -> {
        val color = if (dynamicColor && wallpaperSeed != null) Color(wallpaperSeed) else seedColor
        if (dark) darkColorScheme(color, paletteStyle.mochi) else lightColorScheme(color, paletteStyle.mochi)
    }
}

internal fun Color.argb(): Int = toArgb()