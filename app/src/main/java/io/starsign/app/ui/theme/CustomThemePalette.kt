/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 预置主题色选项；[seedArgb] 为 null 表示使用 StarSign 手工精调的默认星空金紫主题。
 */
@Immutable
data class ThemeColorPreset(
    val id: String,
    val name: String,
    val seedArgb: Int?,
    val previewColor: Color
)

val StarSignThemePresets: List<ThemeColorPreset> = listOf(
    ThemeColorPreset(
        id = "star_default",
        name = "星空金紫",
        seedArgb = null,
        previewColor = StarPrimaryLight
    ),
    ThemeColorPreset(
        id = "ocean_blue",
        name = "晴空海蓝",
        seedArgb = 0xFF1E6FD9.toInt(),
        previewColor = Color(0xFF1E6FD9)
    ),
    ThemeColorPreset(
        id = "forest_green",
        name = "苍翠森绿",
        seedArgb = 0xFF2E7D5B.toInt(),
        previewColor = Color(0xFF2E7D5B)
    ),
    ThemeColorPreset(
        id = "sakura_pink",
        name = "樱落绯粉",
        seedArgb = 0xFFC94A76.toInt(),
        previewColor = Color(0xFFC94A76)
    ),
    ThemeColorPreset(
        id = "amber_orange",
        name = "琥珀暖橘",
        seedArgb = 0xFFC86A1E.toInt(),
        previewColor = Color(0xFFC86A1E)
    ),
    ThemeColorPreset(
        id = "lake_teal",
        name = "青碧湖水",
        seedArgb = 0xFF167C80.toInt(),
        previewColor = Color(0xFF167C80)
    ),
    ThemeColorPreset(
        id = "crimson_flame",
        name = "绯红炽焰",
        seedArgb = 0xFFB83B48.toInt(),
        previewColor = Color(0xFFB83B48)
    ),
    ThemeColorPreset(
        id = "indigo_night",
        name = "靛青夜幕",
        seedArgb = 0xFF2E4F8F.toInt(),
        previewColor = Color(0xFF2E4F8F)
    ),
    ThemeColorPreset(
        id = "lilac_violet",
        name = "丁香紫韵",
        seedArgb = 0xFF7B4BC4.toInt(),
        previewColor = Color(0xFF7B4BC4)
    )
)

fun findThemePresetByArgb(seedArgb: Int?): ThemeColorPreset? {
    val normalized = seedArgb?.let { it or 0xFF000000.toInt() }
    return StarSignThemePresets.firstOrNull { it.seedArgb == normalized }
}

fun formatHexColor(argb: Int): String =
    String.format("#%06X", argb and 0x00FFFFFF)

fun parseHexColorOrNull(raw: String): Int? {
    val cleaned = raw.trim().removePrefix("#")
    if (cleaned.length != 6) return null
    val rgb = cleaned.toIntOrNull(16) ?: return null
    return (0xFF shl 24) or (rgb and 0x00FFFFFF)
}

/**
 * 基于 OKLCH 感知均匀色彩空间，从任意用户种子色派生完整的 Material 3 浅色/深色配色方案。
 * 相比普通 HSL，OKLCH 能保证黄色、青色、粉色等不同色相在同一明度阶下拥有稳定一致的文字对比度。
 */
fun buildCustomColorScheme(seedArgb: Int, isDark: Boolean): ColorScheme {
    val seed = argbToOklch(seedArgb or 0xFF000000.toInt())
    val isAchromatic = seed.c < 0.02f
    val hue = seed.h
    val primaryChroma = if (isAchromatic) seed.c else seed.c.coerceIn(0.10f, 0.19f)
    val secondaryChroma = if (isAchromatic) seed.c * 0.6f else (primaryChroma * 0.36f).coerceIn(0.03f, 0.07f)
    val tertiaryHue = wrapHue(hue + 58f)
    val tertiaryChroma = if (isAchromatic) seed.c * 0.5f else (primaryChroma * 0.68f).coerceIn(0.06f, 0.14f)
    val neutralTint = if (isAchromatic) 0.004f else 0.014f
    val neutralVariantTint = if (isAchromatic) 0.008f else 0.024f

    return if (isDark) {
        val primary = oklchToColor(0.80f, primaryChroma * 0.78f, hue)
        val onPrimary = ensureReadableOnColor(
            container = primary,
            preferred = oklchToColor(0.24f, primaryChroma * 0.85f, hue),
            lightFallback = Color(0xFFFFFFFF),
            darkFallback = Color(0xFF14121C)
        )
        val primaryContainer = oklchToColor(0.35f, primaryChroma * 0.82f, hue)
        val onPrimaryContainer = ensureReadableOnColor(
            container = primaryContainer,
            preferred = oklchToColor(0.93f, primaryChroma * 0.34f, hue),
            lightFallback = Color(0xFFF7F5FF),
            darkFallback = Color(0xFF14121C)
        )

        val secondary = oklchToColor(0.80f, secondaryChroma * 0.9f, hue)
        val onSecondary = ensureReadableOnColor(
            container = secondary,
            preferred = oklchToColor(0.25f, secondaryChroma * 1.1f, hue),
            lightFallback = Color(0xFFFFFFFF),
            darkFallback = Color(0xFF14121C)
        )
        val secondaryContainer = oklchToColor(0.36f, secondaryChroma * 0.95f, hue)
        val onSecondaryContainer = ensureReadableOnColor(
            container = secondaryContainer,
            preferred = oklchToColor(0.92f, secondaryChroma * 0.55f, hue),
            lightFallback = Color(0xFFF5F5F8),
            darkFallback = Color(0xFF14121C)
        )

        val tertiary = oklchToColor(0.81f, tertiaryChroma * 0.82f, tertiaryHue)
        val onTertiary = ensureReadableOnColor(
            container = tertiary,
            preferred = oklchToColor(0.25f, tertiaryChroma * 0.85f, tertiaryHue),
            lightFallback = Color(0xFFFFFFFF),
            darkFallback = Color(0xFF14121C)
        )
        val tertiaryContainer = oklchToColor(0.36f, tertiaryChroma * 0.82f, tertiaryHue)
        val onTertiaryContainer = ensureReadableOnColor(
            container = tertiaryContainer,
            preferred = oklchToColor(0.93f, tertiaryChroma * 0.35f, tertiaryHue),
            lightFallback = Color(0xFFFFF8EE),
            darkFallback = Color(0xFF14121C)
        )

        val background = oklchToColor(0.175f, neutralTint * 1.5f, hue)
        val onBackground = oklchToColor(0.925f, neutralTint * 1.0f, hue)
        val surfaceVariant = oklchToColor(0.295f, neutralVariantTint * 1.1f, hue)
        val onSurfaceVariant = oklchToColor(0.815f, neutralVariantTint * 1.1f, hue)

        darkColorScheme(
            primary = primary,
            onPrimary = onPrimary,
            primaryContainer = primaryContainer,
            onPrimaryContainer = onPrimaryContainer,
            secondary = secondary,
            onSecondary = onSecondary,
            secondaryContainer = secondaryContainer,
            onSecondaryContainer = onSecondaryContainer,
            tertiary = tertiary,
            onTertiary = onTertiary,
            tertiaryContainer = tertiaryContainer,
            onTertiaryContainer = onTertiaryContainer,
            background = background,
            onBackground = onBackground,
            surface = background,
            onSurface = onBackground,
            surfaceVariant = surfaceVariant,
            onSurfaceVariant = onSurfaceVariant,
            surfaceContainerLowest = oklchToColor(0.135f, neutralTint * 1.4f, hue),
            surfaceContainerLow = oklchToColor(0.21f, neutralTint * 1.5f, hue),
            surfaceContainer = oklchToColor(0.24f, neutralTint * 1.6f, hue),
            surfaceContainerHigh = oklchToColor(0.275f, neutralTint * 1.7f, hue),
            surfaceContainerHighest = oklchToColor(0.315f, neutralTint * 1.8f, hue),
            outline = oklchToColor(0.64f, neutralVariantTint * 1.0f, hue),
            outlineVariant = oklchToColor(0.39f, neutralVariantTint * 1.1f, hue),
            inverseSurface = oklchToColor(0.925f, neutralTint, hue),
            inverseOnSurface = oklchToColor(0.26f, neutralTint * 1.4f, hue),
            inversePrimary = oklchToColor(0.47f, primaryChroma, hue),
            surfaceTint = primary,
            error = StarErrorDark,
            onError = StarOnErrorDark,
            errorContainer = StarErrorContainerDark,
            onErrorContainer = StarOnErrorContainerDark
        )
    } else {
        val primary = oklchToColor(0.47f, primaryChroma, hue)
        val onPrimary = ensureReadableOnColor(
            container = primary,
            preferred = Color.White,
            lightFallback = Color.White,
            darkFallback = Color(0xFF14121C)
        )
        val primaryContainer = oklchToColor(0.905f, primaryChroma * 0.42f, hue)
        val onPrimaryContainer = ensureReadableOnColor(
            container = primaryContainer,
            preferred = oklchToColor(0.24f, primaryChroma * 0.85f, hue),
            lightFallback = Color.White,
            darkFallback = Color(0xFF14121C)
        )

        val secondary = oklchToColor(0.48f, secondaryChroma, hue)
        val onSecondary = ensureReadableOnColor(
            container = secondary,
            preferred = Color.White,
            lightFallback = Color.White,
            darkFallback = Color(0xFF14121C)
        )
        val secondaryContainer = oklchToColor(0.91f, secondaryChroma * 0.52f, hue)
        val onSecondaryContainer = ensureReadableOnColor(
            container = secondaryContainer,
            preferred = oklchToColor(0.25f, secondaryChroma * 0.95f, hue),
            lightFallback = Color.White,
            darkFallback = Color(0xFF14121C)
        )

        val tertiary = oklchToColor(0.49f, tertiaryChroma, tertiaryHue)
        val onTertiary = ensureReadableOnColor(
            container = tertiary,
            preferred = Color.White,
            lightFallback = Color.White,
            darkFallback = Color(0xFF14121C)
        )
        val tertiaryContainer = oklchToColor(0.915f, tertiaryChroma * 0.46f, tertiaryHue)
        val onTertiaryContainer = ensureReadableOnColor(
            container = tertiaryContainer,
            preferred = oklchToColor(0.25f, tertiaryChroma * 0.88f, tertiaryHue),
            lightFallback = Color.White,
            darkFallback = Color(0xFF14121C)
        )

        val background = oklchToColor(0.985f, neutralTint * 0.85f, hue)
        val onBackground = oklchToColor(0.22f, neutralTint * 1.4f, hue)
        val surfaceVariant = oklchToColor(0.915f, neutralVariantTint * 0.95f, hue)
        val onSurfaceVariant = oklchToColor(0.405f, neutralVariantTint * 1.4f, hue)

        lightColorScheme(
            primary = primary,
            onPrimary = onPrimary,
            primaryContainer = primaryContainer,
            onPrimaryContainer = onPrimaryContainer,
            secondary = secondary,
            onSecondary = onSecondary,
            secondaryContainer = secondaryContainer,
            onSecondaryContainer = onSecondaryContainer,
            tertiary = tertiary,
            onTertiary = onTertiary,
            tertiaryContainer = tertiaryContainer,
            onTertiaryContainer = onTertiaryContainer,
            background = background,
            onBackground = onBackground,
            surface = background,
            onSurface = onBackground,
            surfaceVariant = surfaceVariant,
            onSurfaceVariant = onSurfaceVariant,
            surfaceContainerLowest = Color(0xFFFFFFFF),
            surfaceContainerLow = oklchToColor(0.962f, neutralTint * 0.95f, hue),
            surfaceContainer = oklchToColor(0.942f, neutralTint * 1.05f, hue),
            surfaceContainerHigh = oklchToColor(0.922f, neutralTint * 1.15f, hue),
            surfaceContainerHighest = oklchToColor(0.902f, neutralTint * 1.25f, hue),
            outline = oklchToColor(0.56f, neutralVariantTint * 1.2f, hue),
            outlineVariant = oklchToColor(0.83f, neutralVariantTint * 1.05f, hue),
            inverseSurface = oklchToColor(0.30f, neutralTint * 1.4f, hue),
            inverseOnSurface = oklchToColor(0.955f, neutralTint * 0.8f, hue),
            inversePrimary = oklchToColor(0.80f, primaryChroma * 0.72f, hue),
            surfaceTint = primary,
            error = StarErrorLight,
            onError = StarOnErrorLight,
            errorContainer = StarErrorContainerLight,
            onErrorContainer = StarOnErrorContainerLight
        )
    }
}

/**
 * 为设置页等特色卡片派生与当前主题色相协调的配色板，避免切换主题色后卡片仍停留在固定的紫色系。
 */
fun buildCustomCardPalette(seedArgb: Int, isDark: Boolean): StarSignCardPalette {
    val seed = argbToOklch(seedArgb or 0xFF000000.toInt())
    val isAchromatic = seed.c < 0.02f
    val hue = seed.h
    val cardChroma = if (isAchromatic) 0.012f else seed.c.coerceIn(0.09f, 0.14f)
    val containerL = if (isDark) 0.31f else 0.42f
    val contentL = if (isDark) 0.945f else 0.975f

    fun container(hueOffset: Float, lDelta: Float = 0f, cScale: Float = 1f): Color =
        oklchToColor(
            l = (containerL + lDelta).coerceIn(0.24f, 0.50f),
            c = cardChroma * cScale,
            h = wrapHue(hue + hueOffset)
        )

    fun content(hueOffset: Float, bg: Color): Color =
        ensureReadableOnColor(
            container = bg,
            preferred = oklchToColor(contentL, (cardChroma * 0.20f).coerceAtMost(0.025f), wrapHue(hue + hueOffset)),
            lightFallback = Color.White,
            darkFallback = Color(0xFF14121C)
        )

    val accountBg = container(0f, lDelta = -0.02f)
    val accountBorder = oklchToColor(
        l = if (isDark) 0.76f else 0.78f,
        c = if (isAchromatic) 0.02f else 0.10f,
        h = wrapHue(hue + 58f)
    ).copy(alpha = 0.65f)
    val favBg = container(26f, lDelta = 0.02f, cScale = 0.92f)
    val analyserBg = container(-14f, lDelta = 0.01f, cScale = 0.98f)
    val clientBg = container(64f, lDelta = 0.02f, cScale = 0.92f)
    val updateBg = container(40f, lDelta = 0.01f, cScale = 0.88f)
    val githubBg = container(140f, lDelta = 0.0f, cScale = 0.85f)

    return StarSignCardPalette(
        accountContainer = accountBg,
        accountContent = content(0f, accountBg),
        accountBorder = accountBorder,
        favoriteLocationContainer = favBg,
        favoriteLocationContent = content(26f, favBg),
        analyserContainer = analyserBg,
        analyserContent = content(-14f, analyserBg),
        customizeClientContainer = clientBg,
        customizeClientContent = content(64f, clientBg),
        updateContainer = updateBg,
        updateContent = content(40f, updateBg),
        githubContainer = githubBg,
        githubContent = content(140f, githubBg)
    )
}

internal data class OklchColor(
    val l: Float,
    val c: Float,
    val h: Float
)

internal fun argbToOklch(argb: Int): OklchColor {
    val r = srgbChannelToLinear(((argb shr 16) and 0xFF) / 255.0)
    val g = srgbChannelToLinear(((argb shr 8) and 0xFF) / 255.0)
    val b = srgbChannelToLinear((argb and 0xFF) / 255.0)

    val l = 0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b
    val m = 0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b
    val s = 0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b

    val lCbrt = cbrt(l)
    val mCbrt = cbrt(m)
    val sCbrt = cbrt(s)

    val okL = 0.2104542553 * lCbrt + 0.7936177850 * mCbrt - 0.0040720468 * sCbrt
    val okA = 1.9779984951 * lCbrt - 2.4285922050 * mCbrt + 0.4505937099 * sCbrt
    val okB = 0.0259040371 * lCbrt + 0.7827717662 * mCbrt - 0.8086757660 * sCbrt

    val chroma = sqrt(okA * okA + okB * okB)
    val hueDeg = wrapHue((atan2(okB, okA) * 180.0 / PI).toFloat())
    return OklchColor(
        l = okL.toFloat().coerceIn(0f, 1f),
        c = chroma.toFloat().coerceAtLeast(0f),
        h = hueDeg
    )
}

internal fun oklchToColor(l: Float, c: Float, h: Float): Color {
    val clampedL = l.coerceIn(0f, 1f).toDouble()
    val targetC = c.coerceAtLeast(0f).toDouble()
    val rad = Math.toRadians(wrapHue(h).toDouble())
    val cosH = cos(rad)
    val sinH = sin(rad)

    val direct = oklabToLinearRgb(clampedL, targetC * cosH, targetC * sinH)
    val linearRgb = if (isLinearRgbInGamut(direct)) {
        direct
    } else {
        // 保持目标明度与色相不变，二分收敛到 sRGB 色域内最大饱和度
        var low = 0.0
        var high = targetC
        var best = oklabToLinearRgb(clampedL, 0.0, 0.0)
        repeat(16) {
            val mid = (low + high) * 0.5
            val candidate = oklabToLinearRgb(clampedL, mid * cosH, mid * sinH)
            if (isLinearRgbInGamut(candidate)) {
                best = candidate
                low = mid
            } else {
                high = mid
            }
        }
        best
    }

    val r = (linearToSrgbChannel(linearRgb[0].coerceIn(0.0, 1.0)) * 255.0).roundToInt().coerceIn(0, 255)
    val g = (linearToSrgbChannel(linearRgb[1].coerceIn(0.0, 1.0)) * 255.0).roundToInt().coerceIn(0, 255)
    val b = (linearToSrgbChannel(linearRgb[2].coerceIn(0.0, 1.0)) * 255.0).roundToInt().coerceIn(0, 255)
    return Color(red = r, green = g, blue = b, alpha = 255)
}

internal fun contrastRatio(first: Color, second: Color): Float {
    val l1 = relativeLuminance(first)
    val l2 = relativeLuminance(second)
    val lighter = max(l1, l2)
    val darker = min(l1, l2)
    return ((lighter + 0.05) / (darker + 0.05)).toFloat()
}

private fun ensureReadableOnColor(
    container: Color,
    preferred: Color,
    lightFallback: Color,
    darkFallback: Color
): Color {
    if (contrastRatio(container, preferred) >= 4.5f) return preferred
    val lightRatio = contrastRatio(container, lightFallback)
    val darkRatio = contrastRatio(container, darkFallback)
    return if (lightRatio >= darkRatio) lightFallback else darkFallback
}

private fun relativeLuminance(color: Color): Double {
    val r = srgbChannelToLinear(color.red.toDouble())
    val g = srgbChannelToLinear(color.green.toDouble())
    val b = srgbChannelToLinear(color.blue.toDouble())
    return 0.2126 * r + 0.7152 * g + 0.0722 * b
}

private fun oklabToLinearRgb(l: Double, a: Double, b: Double): DoubleArray {
    val lCbrt = l + 0.3963377774 * a + 0.2158037573 * b
    val mCbrt = l - 0.1055613458 * a - 0.0638541728 * b
    val sCbrt = l - 0.0894841775 * a - 1.2914855480 * b

    val lLin = lCbrt * lCbrt * lCbrt
    val mLin = mCbrt * mCbrt * mCbrt
    val sLin = sCbrt * sCbrt * sCbrt

    return doubleArrayOf(
        +4.0767416621 * lLin - 3.3077115913 * mLin + 0.2309699292 * sLin,
        -1.2684380046 * lLin + 2.6097574011 * mLin - 0.3413193965 * sLin,
        -0.0041960863 * lLin - 0.7034186147 * mLin + 1.7076147010 * sLin
    )
}

private fun isLinearRgbInGamut(rgb: DoubleArray): Boolean =
    rgb[0] in -1e-5..1.00001 && rgb[1] in -1e-5..1.00001 && rgb[2] in -1e-5..1.00001

private fun srgbChannelToLinear(channel: Double): Double =
    if (channel <= 0.04045) channel / 12.92 else ((channel + 0.055) / 1.055).pow(2.4)

private fun linearToSrgbChannel(channel: Double): Double =
    if (channel <= 0.0031308) 12.92 * channel else 1.055 * channel.pow(1.0 / 2.4) - 0.055

private fun wrapHue(hue: Float): Float {
    val wrapped = hue % 360f
    return if (wrapped < 0f) wrapped + 360f else wrapped
}
