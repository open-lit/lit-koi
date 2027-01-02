package com.openlit.litkoi.core.designsystem.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.unit.Dp
import ui.feice.mochi.ios.Ios
import ui.feice.mochi.m3.M3ControlStyle
import ui.feice.mochi.m3.Material
import ui.feice.mochi.theme.LocalMochiContentMaxWidth
import ui.feice.mochi.theme.MochiGlass
import ui.feice.mochi.theme.MochiGlassStyle
import ui.feice.mochi.theme.MochiListStyle
import ui.feice.mochi.theme.MochiLookColors
import ui.feice.mochi.theme.MochiLooks
import ui.feice.mochi.theme.MochiMaterials
import ui.feice.mochi.theme.MochiTheme
import ui.feice.mochi.theme.defaultTextStyles
import ui.feice.mochi.theme.mochiGlassMaterials
import ui.feice.mochi.theme.withSerifDisplay

//系统能力不足时库自己回落：Android 13 以下没有 AGSL，Android 12 只剩系统模糊 + 面色矩阵，再低画纯色。
@Composable
fun LitTheme(
    darkTheme: Boolean = androidx.compose.foundation.isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    glass: Boolean = true,
    seedColor: Color = LitSeedColor,
    look: LitLook = LitLook.Material,
    paletteStyle: LitPaletteStyle = LitPaletteStyle.Vibrant,
    listStyle: LitListStyle = LitListStyle.FollowLook,
    controlStyle: LitControlStyle = LitControlStyle.FollowLook,
    systemBarAppearance: Boolean = true,
    content: @Composable () -> Unit,
) {
    val textStyles = remember { defaultTextStyles().withSerifDisplay() }
    val wallpaperSeed = if (look == LitLook.Material && dynamicColor) readLitWallpaperSeed(LocalResources.current) else null
    val resolvedLook = remember(look, dynamicColor, seedColor, wallpaperSeed, paletteStyle, listStyle, controlStyle, glass, textStyles) {
        val baseLook = when (look) {
            LitLook.Material -> MochiLooks.Material
            LitLook.Ios -> MochiLooks.Ios
        }
        val resolvedColors = when (look) {
            LitLook.Material -> {
                val palette = LitPalette(
                    dark = false,
                    dynamicColor = dynamicColor,
                    seed = seedColor.toArgb().toLong() and 0xFFFFFFFFL,
                    paletteStyle = paletteStyle,
                )
                MochiLookColors.custom(
                    light = palette.toMochiColorScheme(wallpaperSeed),
                    dark = palette.copy(dark = true).toMochiColorScheme(wallpaperSeed),
                )
            }
            LitLook.Ios -> MochiLookColors.Ios
        }
        val resolvedLists = when (listStyle) {
            LitListStyle.FollowLook -> baseLook.lists
            LitListStyle.Grouped -> MochiListStyle.Grouped
            LitListStyle.Separate -> MochiListStyle.Separate
        }
        val resolvedControls = when (controlStyle) {
            LitControlStyle.FollowLook -> baseLook.controls
            LitControlStyle.Mochi -> null
            LitControlStyle.Material -> M3ControlStyle
        }
        baseLook.customize {
            colors = resolvedColors
            lists = resolvedLists
            controls = resolvedControls
            this.glass = if (glass) LitRegularGlass else null
            topBar = null
            this.textStyles = textStyles
        }
    }
    //adaptive=false 避免 PixelCopy 回读；scrollEdge=null 避免每帧整屏模糊；sheet=null 避免大面积离屏模糊掉帧。
    val materials = remember(glass) {
        if (glass) {
            mochiGlassMaterials(
                glass = LitRegularGlass,
                menu = LitThickGlass,
                scrollEdge = null,
            ).copy(sheet = null)
        } else {
            MochiMaterials(scrollEdge = null)
        }
    }

    //保持平板全宽正文，避免库默认收成 640dp 居中。
    CompositionLocalProvider(LocalMochiContentMaxWidth provides Dp.Infinity) {
        MochiTheme(
            look = resolvedLook,
            isDark = darkTheme,
            systemBarAppearance = systemBarAppearance,
            materials = materials,
            content = content,
        )
    }
}

private val LitRegularGlass = MochiGlass(
    style = MochiGlassStyle.Regular,
    adaptive = false,
)

private val LitThickGlass = MochiGlass(
    style = MochiGlassStyle.Thick,
    adaptive = false,
)