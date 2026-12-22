/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

// StarSign 星空金紫主色板（浅色模式）
val StarPrimaryLight = Color(0xFF534292)
val StarOnPrimaryLight = Color(0xFFFFFFFF)
val StarPrimaryContainerLight = Color(0xFFE6DFFF)
val StarOnPrimaryContainerLight = Color(0xFF1F1649)

val StarSecondaryLight = Color(0xFF60587A)
val StarOnSecondaryLight = Color(0xFFFFFFFF)
val StarSecondaryContainerLight = Color(0xFFE8E0F8)
val StarOnSecondaryContainerLight = Color(0xFF1E1734)

val StarTertiaryLight = Color(0xFF8F6520)
val StarOnTertiaryLight = Color(0xFFFFFFFF)
val StarTertiaryContainerLight = Color(0xFFFFE5B4)
val StarOnTertiaryContainerLight = Color(0xFF332100)

val StarBackgroundLight = Color(0xFFFAF8FF)
val StarOnBackgroundLight = Color(0xFF1B1926)
val StarSurfaceLight = Color(0xFFFAF8FF)
val StarOnSurfaceLight = Color(0xFF1B1926)
val StarSurfaceVariantLight = Color(0xFFE8E3F3)
val StarOnSurfaceVariantLight = Color(0xFF494559)
val StarSurfaceContainerLowestLight = Color(0xFFFFFFFF)
val StarSurfaceContainerLowLight = Color(0xFFF4F1FC)
val StarSurfaceContainerLight = Color(0xFFEEEAF7)
val StarSurfaceContainerHighLight = Color(0xFFE8E3F2)
val StarSurfaceContainerHighestLight = Color(0xFFE2DCEC)
val StarOutlineLight = Color(0xFF7A748A)
val StarOutlineVariantLight = Color(0xFFCBC4D9)
val StarInverseSurfaceLight = Color(0xFF302E3D)
val StarInverseOnSurfaceLight = Color(0xFFF2EFFA)
val StarInversePrimaryLight = Color(0xFFCBBFFF)

val StarErrorLight = Color(0xFFBA1A1A)
val StarOnErrorLight = Color(0xFFFFFFFF)
val StarErrorContainerLight = Color(0xFFFFDAD6)
val StarOnErrorContainerLight = Color(0xFF410002)

// StarSign 星空金紫主色板（深色模式：呼应深紫夜空与鎏金星徽）
val StarPrimaryDark = Color(0xFFCBBFFF)
val StarOnPrimaryDark = Color(0xFF291B62)
val StarPrimaryContainerDark = Color(0xFF2E2556)
val StarOnPrimaryContainerDark = Color(0xFFEDE8FF)

val StarSecondaryDark = Color(0xFFCCC2E6)
val StarOnSecondaryDark = Color(0xFF322A4A)
val StarSecondaryContainerDark = Color(0xFF373052)
val StarOnSecondaryContainerDark = Color(0xFFEAE2FF)

val StarTertiaryDark = Color(0xFFF2CA7D)
val StarOnTertiaryDark = Color(0xFF422C00)
val StarTertiaryContainerDark = Color(0xFF5D4109)
val StarOnTertiaryContainerDark = Color(0xFFFFE5B4)

val StarBackgroundDark = Color(0xFF131122)
val StarOnBackgroundDark = Color(0xFFE9E5F5)
val StarSurfaceDark = Color(0xFF131122)
val StarOnSurfaceDark = Color(0xFFE9E5F5)
val StarSurfaceVariantDark = Color(0xFF2A2640)
val StarOnSurfaceVariantDark = Color(0xFFC9C2DC)
val StarSurfaceContainerLowestDark = Color(0xFF0E0C1A)
val StarSurfaceContainerLowDark = Color(0xFF1A172D)
val StarSurfaceContainerDark = Color(0xFF201D36)
val StarSurfaceContainerHighDark = Color(0xFF2A2644)
val StarSurfaceContainerHighestDark = Color(0xFF353052)
val StarOutlineDark = Color(0xFF938CA8)
val StarOutlineVariantDark = Color(0xFF47415F)
val StarInverseSurfaceDark = Color(0xFFE9E5F5)
val StarInverseOnSurfaceDark = Color(0xFF302E3D)
val StarInversePrimaryDark = Color(0xFF534292)

val StarErrorDark = Color(0xFFFFB4AB)
val StarOnErrorDark = Color(0xFF690005)
val StarErrorContainerDark = Color(0xFF93000A)
val StarOnErrorContainerDark = Color(0xFFFFDAD6)

// 业务提示与功能强调色
val Orange = Color(0xFFE8B429)

val Gold = Color(0xFFD4AF37)
val GoldDark = Color(0xFFFFD700)

val Silver = Color(0xFF8C8C8C)
val SilverDark = Color(0xFFE0E0E0)

val Bronze = Color(0xFFB3672B)
val BronzeDark = Color(0xFFE0A165)

/**
 * 设置页等特色功能卡片的星空色板，确保浅色/深色模式下色彩风格统一且对比度达标。
 */
@Immutable
data class StarSignCardPalette(
    val accountContainer: Color,
    val accountContent: Color,
    val accountBorder: Color,
    val favoriteLocationContainer: Color,
    val favoriteLocationContent: Color,
    val analyserContainer: Color,
    val analyserContent: Color,
    val customizeClientContainer: Color,
    val customizeClientContent: Color,
    val updateContainer: Color,
    val updateContent: Color,
    val githubContainer: Color,
    val githubContent: Color,
)

val StarSignLightCardPalette = StarSignCardPalette(
    accountContainer = Color(0xFF3E3176),
    accountContent = Color(0xFFF7F4FF),
    accountBorder = Color(0xAAE5C17B),
    favoriteLocationContainer = Color(0xFF4760A6),
    favoriteLocationContent = Color(0xFFF5F8FF),
    analyserContainer = Color(0xFF5D4699),
    analyserContent = Color(0xFFF8F4FF),
    customizeClientContainer = Color(0xFF8F6520),
    customizeClientContent = Color(0xFFFFFBF2),
    updateContainer = Color(0xFF45679E),
    updateContent = Color(0xFFF3F8FF),
    githubContainer = Color(0xFF2F7B6C),
    githubContent = Color(0xFFF0FFF9),
)

val StarSignDarkCardPalette = StarSignCardPalette(
    accountContainer = Color(0xFF2B2354),
    accountContent = Color(0xFFF2EEFF),
    accountBorder = Color(0x99E5C17B),
    favoriteLocationContainer = Color(0xFF283A6B),
    favoriteLocationContent = Color(0xFFE7EEFF),
    analyserContainer = Color(0xFF34275E),
    analyserContent = Color(0xFFEDE6FF),
    customizeClientContainer = Color(0xFF594115),
    customizeClientContent = Color(0xFFFFE9BD),
    updateContainer = Color(0xFF253B5E),
    updateContent = Color(0xFFE5F0FF),
    githubContainer = Color(0xFF1D4D44),
    githubContent = Color(0xFFD9F7EE),
)

@Composable
fun getGoldColor() = if (isSystemInDarkTheme()) GoldDark else Gold

@Composable
fun getSilverColor() = if (isSystemInDarkTheme()) SilverDark else Silver

@Composable
fun getBronzeColor() = if (isSystemInDarkTheme()) BronzeDark else Bronze

@Composable
fun getLowAttentionGrayColor() =
    if (isSystemInDarkTheme()) Color(0xFF585270) else Color(0xFFB7B1C7)

@Composable
fun getHighAttentionGrayColor() =
    if (isSystemInDarkTheme()) Color(0xFFC9C2DC) else Color(0xFF494559)
