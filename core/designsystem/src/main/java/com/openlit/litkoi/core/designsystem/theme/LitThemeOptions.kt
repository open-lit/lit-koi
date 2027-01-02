package com.openlit.litkoi.core.designsystem.theme

import ui.feice.mochi.theme.PaletteStyle

enum class LitLook(val label: String, val supportsCustomColor: Boolean) {
    Material("Material 3", true),
    Ios("iOS", false),
    ;

    companion object {
        fun of(name: String?): LitLook {
            val trimmed = name?.trim().orEmpty()
            return entries.firstOrNull { it.name.equals(trimmed, ignoreCase = true) } ?: Material
        }
    }
}

enum class LitPaletteStyle(val label: String, val mochi: PaletteStyle) {
    Vibrant("鲜艳", PaletteStyle.Vibrant),
    TonalSpot("柔和", PaletteStyle.TonalSpot),
    Expressive("表现力", PaletteStyle.Expressive),
    Fidelity("忠实", PaletteStyle.Fidelity),
    Neutral("中性", PaletteStyle.Neutral),
    ;

    companion object {
        fun of(name: String?): LitPaletteStyle {
            val trimmed = name?.trim().orEmpty()
            return entries.firstOrNull { it.name.equals(trimmed, ignoreCase = true) } ?: Vibrant
        }
    }
}

enum class LitListStyle(val label: String) {
    FollowLook("跟随外观"),
    Grouped("分组卡片"),
    Separate("每行分开"),
    ;

    companion object {
        fun of(name: String?): LitListStyle {
            val trimmed = name?.trim().orEmpty()
            return entries.firstOrNull { it.name.equals(trimmed, ignoreCase = true) } ?: FollowLook
        }
    }
}

enum class LitControlStyle(val label: String) {
    FollowLook("跟随外观"),
    Mochi("Mochi"),
    Material("Material 3"),
    ;

    companion object {
        fun of(name: String?): LitControlStyle {
            val trimmed = name?.trim().orEmpty()
            return entries.firstOrNull { it.name.equals(trimmed, ignoreCase = true) } ?: FollowLook
        }
    }
}
