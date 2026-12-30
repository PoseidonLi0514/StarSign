/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext

private val StarSignDarkColorScheme = darkColorScheme(
    primary = StarPrimaryDark,
    onPrimary = StarOnPrimaryDark,
    primaryContainer = StarPrimaryContainerDark,
    onPrimaryContainer = StarOnPrimaryContainerDark,
    secondary = StarSecondaryDark,
    onSecondary = StarOnSecondaryDark,
    secondaryContainer = StarSecondaryContainerDark,
    onSecondaryContainer = StarOnSecondaryContainerDark,
    tertiary = StarTertiaryDark,
    onTertiary = StarOnTertiaryDark,
    tertiaryContainer = StarTertiaryContainerDark,
    onTertiaryContainer = StarOnTertiaryContainerDark,
    background = StarBackgroundDark,
    onBackground = StarOnBackgroundDark,
    surface = StarSurfaceDark,
    onSurface = StarOnSurfaceDark,
    surfaceVariant = StarSurfaceVariantDark,
    onSurfaceVariant = StarOnSurfaceVariantDark,
    surfaceContainerLowest = StarSurfaceContainerLowestDark,
    surfaceContainerLow = StarSurfaceContainerLowDark,
    surfaceContainer = StarSurfaceContainerDark,
    surfaceContainerHigh = StarSurfaceContainerHighDark,
    surfaceContainerHighest = StarSurfaceContainerHighestDark,
    outline = StarOutlineDark,
    outlineVariant = StarOutlineVariantDark,
    inverseSurface = StarInverseSurfaceDark,
    inverseOnSurface = StarInverseOnSurfaceDark,
    inversePrimary = StarInversePrimaryDark,
    surfaceTint = StarPrimaryDark,
    error = StarErrorDark,
    onError = StarOnErrorDark,
    errorContainer = StarErrorContainerDark,
    onErrorContainer = StarOnErrorContainerDark,
)

private val StarSignLightColorScheme = lightColorScheme(
    primary = StarPrimaryLight,
    onPrimary = StarOnPrimaryLight,
    primaryContainer = StarPrimaryContainerLight,
    onPrimaryContainer = StarOnPrimaryContainerLight,
    secondary = StarSecondaryLight,
    onSecondary = StarOnSecondaryLight,
    secondaryContainer = StarSecondaryContainerLight,
    onSecondaryContainer = StarOnSecondaryContainerLight,
    tertiary = StarTertiaryLight,
    onTertiary = StarOnTertiaryLight,
    tertiaryContainer = StarTertiaryContainerLight,
    onTertiaryContainer = StarOnTertiaryContainerLight,
    background = StarBackgroundLight,
    onBackground = StarOnBackgroundLight,
    surface = StarSurfaceLight,
    onSurface = StarOnSurfaceLight,
    surfaceVariant = StarSurfaceVariantLight,
    onSurfaceVariant = StarOnSurfaceVariantLight,
    surfaceContainerLowest = StarSurfaceContainerLowestLight,
    surfaceContainerLow = StarSurfaceContainerLowLight,
    surfaceContainer = StarSurfaceContainerLight,
    surfaceContainerHigh = StarSurfaceContainerHighLight,
    surfaceContainerHighest = StarSurfaceContainerHighestLight,
    outline = StarOutlineLight,
    outlineVariant = StarOutlineVariantLight,
    inverseSurface = StarInverseSurfaceLight,
    inverseOnSurface = StarInverseOnSurfaceLight,
    inversePrimary = StarInversePrimaryLight,
    surfaceTint = StarPrimaryLight,
    error = StarErrorLight,
    onError = StarOnErrorLight,
    errorContainer = StarErrorContainerLight,
    onErrorContainer = StarOnErrorContainerLight,
)

val LocalStarSignCardPalette = staticCompositionLocalOf { StarSignLightCardPalette }

/**
 * 标记当前是否正在渲染全屏自定义背景图；为 true 时，各页面容器自动避免绘制不透明底色并提升卡片可读性。
 */
val LocalHasCustomBackground = compositionLocalOf { false }

/**
 * StarSign 全局 Material 3 主题：
 * - Android 12+ 开启系统动态取色时优先跟随系统壁纸取色；
 * - 否则若设置了 [customSeedColorArgb]，基于 OKLCH 派生完整明暗配色板与特色卡片配色；
 * - 其余情况使用手工精调的 StarSign 星空金紫默认主题。
 */
@Composable
fun StarSignTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    customSeedColorArgb: Int? = null,
    content: @Composable () -> Unit
) {
    val isDynamicActive = dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val colorScheme = when {
        isDynamicActive -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }

        customSeedColorArgb != null -> {
            remember(customSeedColorArgb, darkTheme) {
                buildCustomColorScheme(customSeedColorArgb, darkTheme)
            }
        }

        darkTheme -> StarSignDarkColorScheme
        else -> StarSignLightColorScheme
    }
    val cardPalette = when {
        isDynamicActive -> {
            val primaryArgb = colorScheme.primary.toArgb()
            remember(primaryArgb, darkTheme) {
                buildCustomCardPalette(primaryArgb, darkTheme)
            }
        }

        customSeedColorArgb != null -> {
            remember(customSeedColorArgb, darkTheme) {
                buildCustomCardPalette(customSeedColorArgb, darkTheme)
            }
        }

        darkTheme -> StarSignDarkCardPalette
        else -> StarSignLightCardPalette
    }

    CompositionLocalProvider(LocalStarSignCardPalette provides cardPalette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            content = content
        )
    }
}
