/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomThemePaletteTest {

    @Test
    fun hexColorFormatAndParseRoundTrip() {
        assertEquals("#1E6FD9", formatHexColor(0xFF1E6FD9.toInt()))
        assertEquals(0xFF1E6FD9.toInt(), parseHexColorOrNull("#1E6FD9"))
        assertEquals(0xFF1E6FD9.toInt(), parseHexColorOrNull(" 1e6fd9 "))
        assertNull(parseHexColorOrNull("#12345"))
        assertNull(parseHexColorOrNull("GGGGGG"))
    }

    @Test
    fun generatedColorSchemesMaintainAccessibleContrastAcrossExtremeSeeds() {
        val extremeSeeds = listOf(
            0xFF534292.toInt(),
            0xFF1E6FD9.toInt(),
            0xFF2E7D5B.toInt(),
            0xFFC94A76.toInt(),
            0xFFFFFF00.toInt(), // 极亮纯黄
            0xFF00FFFF.toInt(), // 极亮纯青
            0xFFFF00FF.toInt(), // 荧光洋红
            0xFFFFFFFF.toInt(), // 纯白
            0xFF000000.toInt(), // 纯黑
            0xFF808080.toInt()  // 纯灰
        ) + StarSignThemePresets.mapNotNull { it.seedArgb }

        for (seed in extremeSeeds) {
            for (isDark in listOf(false, true)) {
                val scheme = buildCustomColorScheme(seed, isDark)
                assertTrue(
                    "primary/onPrimary 对比度不足: seed=${formatHexColor(seed)}, isDark=$isDark",
                    contrastRatio(scheme.primary, scheme.onPrimary) >= 4.5f
                )
                assertTrue(
                    "primaryContainer/onPrimaryContainer 对比度不足: seed=${formatHexColor(seed)}, isDark=$isDark",
                    contrastRatio(scheme.primaryContainer, scheme.onPrimaryContainer) >= 4.5f
                )
                assertTrue(
                    "secondary/onSecondary 对比度不足: seed=${formatHexColor(seed)}, isDark=$isDark",
                    contrastRatio(scheme.secondary, scheme.onSecondary) >= 4.5f
                )
                assertTrue(
                    "tertiary/onTertiary 对比度不足: seed=${formatHexColor(seed)}, isDark=$isDark",
                    contrastRatio(scheme.tertiary, scheme.onTertiary) >= 4.5f
                )
                assertTrue(
                    "background/onBackground 对比度不足: seed=${formatHexColor(seed)}, isDark=$isDark",
                    contrastRatio(scheme.background, scheme.onBackground) >= 7.0f
                )

                val cards = buildCustomCardPalette(seed, isDark)
                assertTrue(contrastRatio(cards.accountContainer, cards.accountContent) >= 4.5f)
                assertTrue(contrastRatio(cards.favoriteLocationContainer, cards.favoriteLocationContent) >= 4.5f)
                assertTrue(contrastRatio(cards.analyserContainer, cards.analyserContent) >= 4.5f)
                assertTrue(contrastRatio(cards.customizeClientContainer, cards.customizeClientContent) >= 4.5f)
                assertTrue(contrastRatio(cards.updateContainer, cards.updateContent) >= 4.5f)
                assertTrue(contrastRatio(cards.githubContainer, cards.githubContent) >= 4.5f)
            }
        }
    }

    @Test
    fun findThemePresetMatchesNullAndPresetArgb() {
        assertEquals("star_default", findThemePresetByArgb(null)?.id)
        assertEquals("ocean_blue", findThemePresetByArgb(0x001E6FD9)?.id)
        assertNull(findThemePresetByArgb(0xFF123456.toInt()))
    }
}
