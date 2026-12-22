/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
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
 * StarSign 全局 Material 3 主题：默认使用定制的星空金紫配色，
 * Android 12+ 可在设置页切换开启系统 Dynamic Color 动态取色。
 */
@Composable
fun StarSignTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }

        darkTheme -> StarSignDarkColorScheme
        else -> StarSignLightColorScheme
    }
    val cardPalette = if (darkTheme) StarSignDarkCardPalette else StarSignLightCardPalette

    CompositionLocalProvider(LocalStarSignCardPalette provides cardPalette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            content = content
        )
    }
}
