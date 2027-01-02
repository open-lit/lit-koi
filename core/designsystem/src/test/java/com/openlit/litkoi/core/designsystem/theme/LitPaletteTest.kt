package com.openlit.litkoi.core.designsystem.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import ui.feice.mochi.ios.iosColorScheme

class LitPaletteTest {

    @Test
    fun `主题枚举解析忽略大小写并回退默认值`() {
        assertEquals(LitLook.Material, LitLook.of(null))
        assertEquals(LitLook.Material, LitLook.of("unknown"))
        assertEquals(LitLook.Material, LitLook.of("mochi"))
        assertEquals(LitLook.Material, LitLook.of("nothing"))
        assertEquals(LitLook.Ios, LitLook.of(" ios "))
        assertEquals(LitLook.Material, LitLook.of("MATERIAL"))

        assertEquals(LitPaletteStyle.Vibrant, LitPaletteStyle.of(null))
        assertEquals(LitPaletteStyle.Vibrant, LitPaletteStyle.of("unknown"))
        assertEquals(LitPaletteStyle.TonalSpot, LitPaletteStyle.of("tonalspot"))
        assertEquals(LitPaletteStyle.Neutral, LitPaletteStyle.of("NEUTRAL"))

        assertEquals(LitListStyle.FollowLook, LitListStyle.of(null))
        assertEquals(LitListStyle.FollowLook, LitListStyle.of("unknown"))
        assertEquals(LitListStyle.Separate, LitListStyle.of("separate"))
        assertEquals(LitListStyle.Grouped, LitListStyle.of("GROUPED"))

        assertEquals(LitControlStyle.FollowLook, LitControlStyle.of(null))
        assertEquals(LitControlStyle.FollowLook, LitControlStyle.of("unknown"))
        assertEquals(LitControlStyle.Material, LitControlStyle.of("material"))
        assertEquals(LitControlStyle.Mochi, LitControlStyle.of("MOCHI"))
    }

    @Test
    fun `toMochiColorScheme 按外观和配色算法返回对应色板`() {
        val iosLight = LitPalette(dark = false, dynamicColor = false, look = LitLook.Ios).toMochiColorScheme()
        assertEquals(iosColorScheme(isDark = false), iosLight)

        val vibrant = LitPalette(
            dark = false,
            dynamicColor = false,
            look = LitLook.Material,
            paletteStyle = LitPaletteStyle.Vibrant,
        ).toMochiColorScheme()
        val neutral = LitPalette(
            dark = false,
            dynamicColor = false,
            look = LitLook.Material,
            paletteStyle = LitPaletteStyle.Neutral,
        ).toMochiColorScheme()
        assertNotEquals(vibrant.primary, neutral.primary)
    }
}
