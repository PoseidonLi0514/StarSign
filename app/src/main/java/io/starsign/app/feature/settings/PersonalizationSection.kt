/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.feature.settings

import android.graphics.Bitmap
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.attafitamim.krop.core.crop.AspectRatio
import com.attafitamim.krop.core.crop.CropResult
import com.attafitamim.krop.core.crop.crop
import com.attafitamim.krop.core.crop.cropperStyle
import com.attafitamim.krop.core.crop.rememberImageCropper
import com.attafitamim.krop.ui.ImageCropperDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import io.starsign.app.R
import io.starsign.app.data.settings.AppPreferences
import io.starsign.app.data.settings.BackgroundImageStorage
import io.starsign.app.data.settings.MAX_BACKGROUND_BLUR_DP
import io.starsign.app.data.settings.MAX_BACKGROUND_SCRIM_ALPHA
import io.starsign.app.data.settings.MIN_BACKGROUND_SCRIM_ALPHA
import io.starsign.app.ui.theme.LocalHasCustomBackground
import io.starsign.app.ui.theme.StarPrimaryLight
import io.starsign.app.ui.theme.StarSignThemePresets
import io.starsign.app.ui.theme.contrastRatio
import io.starsign.app.ui.theme.findThemePresetByArgb
import io.starsign.app.ui.theme.formatHexColor
import io.starsign.app.utilities.ChaoxingPredictableException
import io.starsign.app.utilities.LocalSnackbarHostState
import io.starsign.app.utilities.decodePhotoBitmap
import io.starsign.app.utilities.displaySnackbar
import io.starsign.app.utilities.scaleDownToMaxDimension
import io.starsign.app.utilities.snackbarReport

private const val MAX_PICKER_DECODE_DIMENSION = 2560

/**
 * 个性化外观区块：集中管理应用主题色（系统动态取色、预置色板、自定义调色）
 * 与全局背景图片（相册选图、构图裁剪、可见度与模糊度实时预览调节）。
 */
@Composable
internal fun PersonalizationSection(
    preferences: AppPreferences,
    imageLoader: ImageLoader,
    isDynamicColorSupported: Boolean,
    onUseDynamicColorChange: (Boolean) -> Unit,
    onSelectThemeSeedColor: (Int?) -> Unit,
    onSaveBackgroundBitmap: suspend (Bitmap) -> Unit,
    onBackgroundScrimAlphaChange: (Float) -> Unit,
    onBackgroundBlurDpChange: (Float) -> Unit,
    onClearBackgroundImage: suspend () -> Unit
) {
    val context = LocalContext.current
    val hapticFeedback = LocalHapticFeedback.current
    val snackbarHostState = LocalSnackbarHostState.current
    val coroutineScope = rememberCoroutineScope()
    val hasCustomBackground = LocalHasCustomBackground.current

    val isBlurSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    var isColorPickerVisible by remember { mutableStateOf(false) }
    var isProcessingBackground by remember { mutableStateOf(false) }

    val activePreset = remember(preferences.customThemeSeedColorArgb) {
        findThemePresetByArgb(preferences.customThemeSeedColorArgb)
    }
    val isCustomArbitraryColor = !preferences.isUseDynamicColor &&
        preferences.customThemeSeedColorArgb != null &&
        activePreset == null
    val activeThemeBadgeText = when {
        preferences.isUseDynamicColor && isDynamicColorSupported -> "动态取色"
        activePreset != null -> activePreset.name
        preferences.customThemeSeedColorArgb != null -> formatHexColor(preferences.customThemeSeedColorArgb)
        else -> "星空金紫"
    }

    val backgroundFile = remember(context, preferences.customBackgroundImagePath) {
        BackgroundImageStorage.resolveBackgroundFile(context, preferences.customBackgroundImagePath)
    }

    // 滑块拖动期间在卡片预览中实时反映可见度与模糊度，松手时再写入 DataStore 避免高频磁盘写入。
    val minVisibility = 1f - MAX_BACKGROUND_SCRIM_ALPHA
    val maxVisibility = 1f - MIN_BACKGROUND_SCRIM_ALPHA
    var sliderVisibility by remember {
        mutableFloatStateOf((1f - preferences.customBackgroundScrimAlpha).coerceIn(minVisibility, maxVisibility))
    }
    var sliderBlurDp by remember {
        mutableFloatStateOf(preferences.customBackgroundBlurDp.coerceIn(0f, MAX_BACKGROUND_BLUR_DP))
    }
    LaunchedEffect(preferences.customBackgroundScrimAlpha) {
        sliderVisibility = (1f - preferences.customBackgroundScrimAlpha).coerceIn(minVisibility, maxVisibility)
    }
    LaunchedEffect(preferences.customBackgroundBlurDp) {
        sliderBlurDp = preferences.customBackgroundBlurDp.coerceIn(0f, MAX_BACKGROUND_BLUR_DP)
    }

    val configuration = LocalConfiguration.current
    val imageCropper = rememberImageCropper()
    val backgroundCropperStyle = remember(configuration.screenWidthDp, configuration.screenHeightDp) {
        val screenAspect = AspectRatio(
            x = configuration.screenWidthDp.coerceAtLeast(1),
            y = configuration.screenHeightDp.coerceAtLeast(1)
        )
        cropperStyle(
            aspects = listOf(
                screenAspect,
                AspectRatio(9, 16),
                AspectRatio(9, 20),
                AspectRatio(3, 4),
                AspectRatio(1, 1),
                AspectRatio(16, 9)
            )
        )
    }

    val backgroundPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri == null || isProcessingBackground) return@rememberLauncherForActivityResult
        coroutineScope.launch {
            isProcessingBackground = true
            val decodedBitmap = try {
                runCatching {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.decodePhotoBitmap(uri)
                            ?.scaleDownToMaxDimension(MAX_PICKER_DECODE_DIMENSION)
                            ?: throw ChaoxingPredictableException("无法读取所选图片，请更换其他图片重试")
                    }
                }.onFailure { throwable ->
                    throwable.snackbarReport(
                        snackbarHostState,
                        coroutineScope,
                        "读取图片失败：",
                        hapticFeedback
                    )
                }.getOrNull()
            } finally {
                isProcessingBackground = false
            }

            if (decodedBitmap == null) return@launch

            val cropResult = runCatching {
                imageCropper.crop(decodedBitmap.asImageBitmap())
            }.onFailure { throwable ->
                if (throwable is CancellationException) throw throwable
                throwable.snackbarReport(
                    snackbarHostState,
                    coroutineScope,
                    "裁剪图片失败：",
                    hapticFeedback
                )
            }.getOrNull()

            when (cropResult) {
                is CropResult.Success -> {
                    isProcessingBackground = true
                    try {
                        runCatching {
                            onSaveBackgroundBitmap(cropResult.bitmap.asAndroidBitmap())
                        }.onSuccess {
                            snackbarHostState.displaySnackbar("已更新应用背景图片", coroutineScope)
                        }.onFailure { throwable ->
                            throwable.snackbarReport(
                                snackbarHostState,
                                coroutineScope,
                                "保存背景图片失败：",
                                hapticFeedback
                            )
                        }
                    } finally {
                        isProcessingBackground = false
                    }
                }

                CropResult.Cancelled, null -> Unit
                else -> snackbarHostState.displaySnackbar("裁剪背景图片失败", coroutineScope)
            }
        }
    }

    imageCropper.cropState?.let { cropState ->
        BackHandler {
            cropState.done(accept = false)
        }
        ImageCropperDialog(
            state = cropState,
            style = backgroundCropperStyle
        )
    }

    if (isColorPickerVisible) {
        val initialSeedColor = preferences.customThemeSeedColorArgb
            ?.let { Color(it) }
            ?: StarPrimaryLight
        CustomThemeColorDialog(
            initialColor = initialSeedColor,
            onDismiss = { isColorPickerVisible = false },
            onResetDefault = {
                isColorPickerVisible = false
                onSelectThemeSeedColor(null)
            },
            onConfirmColor = { chosenColor ->
                isColorPickerVisible = false
                onSelectThemeSeedColor(chosenColor.toArgb())
            }
        )
    }

    Card(
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth(),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
        ),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow.copy(
                alpha = if (hasCustomBackground) 0.88f else 1f
            )
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_palette),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "主题与背景",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Text(
                        text = activeThemeBadgeText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                    )
                }
            }

            if (isDynamicColorSupported) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clickable {
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                                onUseDynamicColorChange(!preferences.isUseDynamicColor)
                            }
                    ) {
                        Text(
                            text = "跟随系统动态取色",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "启用时跟随壁纸取色，点选下方色板将自动切换为自定义主题",
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Switch(
                        checked = preferences.isUseDynamicColor,
                        onCheckedChange = { checked ->
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                            onUseDynamicColorChange(checked)
                        }
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "主题色板",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val defaultPreset = StarSignThemePresets.first()
                val otherPresets = StarSignThemePresets.drop(1)
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(horizontal = 2.dp)
                ) {
                    item(key = defaultPreset.id) {
                        val isSelected = !preferences.isUseDynamicColor &&
                            preferences.customThemeSeedColorArgb == null
                        ThemeColorSwatchItem(
                            label = defaultPreset.name,
                            color = defaultPreset.previewColor,
                            isSelected = isSelected,
                            onClick = {
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                                onSelectThemeSeedColor(null)
                            }
                        )
                    }

                    item(key = "custom_picker") {
                        CustomColorSwatchItem(
                            activeColor = if (isCustomArbitraryColor) {
                                Color(preferences.customThemeSeedColorArgb)
                            } else {
                                null
                            },
                            isSelected = isCustomArbitraryColor,
                            onClick = {
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                                isColorPickerVisible = true
                            }
                        )
                    }

                    items(otherPresets, key = { it.id }) { preset ->
                        val isSelected = !preferences.isUseDynamicColor &&
                            preferences.customThemeSeedColorArgb == preset.seedArgb
                        ThemeColorSwatchItem(
                            label = preset.name,
                            color = preset.previewColor,
                            isSelected = isSelected,
                            onClick = {
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                                onSelectThemeSeedColor(preset.seedArgb)
                            }
                        )
                    }
                }
            }

            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
            )

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_image),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "自定义背景图片",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = if (backgroundFile != null) "已启用" else "默认纯色",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (backgroundFile != null) {
                    val liveScrimAlpha = (1f - sliderVisibility)
                        .coerceIn(MIN_BACKGROUND_SCRIM_ALPHA, MAX_BACKGROUND_SCRIM_ALPHA)
                    BackgroundPreviewBanner(
                        imageFile = backgroundFile,
                        imageLoader = imageLoader,
                        scrimAlpha = liveScrimAlpha,
                        blurDp = if (isBlurSupported) sliderBlurDp else 0f
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            enabled = !isProcessingBackground,
                            onClick = {
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                                backgroundPicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            if (isProcessingBackground) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(
                                    painter = painterResource(R.drawable.ic_image_plus),
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (isProcessingBackground) "处理中..." else "更换图片")
                        }

                        OutlinedButton(
                            enabled = !isProcessingBackground,
                            onClick = {
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                                coroutineScope.launch {
                                    isProcessingBackground = true
                                    try {
                                        runCatching {
                                            onClearBackgroundImage()
                                        }.onSuccess {
                                            snackbarHostState.displaySnackbar(
                                                "已恢复默认纯色背景",
                                                coroutineScope
                                            )
                                        }.onFailure { throwable ->
                                            throwable.snackbarReport(
                                                snackbarHostState,
                                                coroutineScope,
                                                "清除背景图片失败：",
                                                hapticFeedback
                                            )
                                        }
                                    } finally {
                                        isProcessingBackground = false
                                    }
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_delete),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("恢复默认")
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "背景可见度",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "${(sliderVisibility * 100f).roundToInt()}%",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Slider(
                            value = sliderVisibility,
                            onValueChange = { sliderVisibility = it },
                            valueRange = minVisibility..maxVisibility,
                            onValueChangeFinished = {
                                val targetScrim = (1f - sliderVisibility)
                                    .coerceIn(MIN_BACKGROUND_SCRIM_ALPHA, MAX_BACKGROUND_SCRIM_ALPHA)
                                onBackgroundScrimAlphaChange(targetScrim)
                            }
                        )
                        Text(
                            text = "数值越高壁纸越明显，数值越低文字可读性越强",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (isBlurSupported) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "背景模糊度",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = if (sliderBlurDp < 0.5f) {
                                        "关闭"
                                    } else {
                                        "${sliderBlurDp.roundToInt()} dp"
                                    },
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Slider(
                                value = sliderBlurDp,
                                onValueChange = { sliderBlurDp = it },
                                valueRange = 0f..MAX_BACKGROUND_BLUR_DP,
                                onValueChangeFinished = {
                                    onBackgroundBlurDpChange(sliderBlurDp.roundToInt().toFloat())
                                }
                            )
                        }
                    }
                } else {
                    FilledTonalButton(
                        enabled = !isProcessingBackground,
                        onClick = {
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                            backgroundPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (isProcessingBackground) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                painter = painterResource(R.drawable.ic_image_plus),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(if (isProcessingBackground) "正在处理图片..." else "从相册选择背景图片")
                    }
                    Text(
                        text = if (isBlurSupported) {
                            "选图后可自由裁剪构图，并支持调节背景可见度与柔和模糊效果"
                        } else {
                            "选图后可自由裁剪构图，并支持调节背景可见度以兼顾文字清晰度"
                        },
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun ThemeColorSwatchItem(
    label: String,
    color: Color,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val checkTint = if (contrastRatio(color, Color.White) >= 3.5f) Color.White else Color(0xFF1A1A1A)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 4.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .then(
                    if (isSelected) {
                        Modifier.border(2.5.dp, MaterialTheme.colorScheme.primary, CircleShape)
                    } else {
                        Modifier.border(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                            CircleShape
                        )
                    }
                )
                .padding(4.dp)
                .clip(CircleShape)
                .background(color)
        ) {
            if (isSelected) {
                Icon(
                    painter = painterResource(R.drawable.ic_check),
                    contentDescription = "已选中",
                    tint = checkTint,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = label,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
            color = if (isSelected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
        )
    }
}

@Composable
private fun CustomColorSwatchItem(
    activeColor: Color?,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val rainbowBrush = remember {
        Brush.sweepGradient(
            listOf(
                Color(0xFFE53935),
                Color(0xFFFB8C00),
                Color(0xFFFDD835),
                Color(0xFF43A047),
                Color(0xFF1E88E5),
                Color(0xFF8E24AA),
                Color(0xFFE53935)
            )
        )
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 4.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .then(
                    if (isSelected) {
                        Modifier.border(2.5.dp, MaterialTheme.colorScheme.primary, CircleShape)
                    } else {
                        Modifier.border(1.5.dp, rainbowBrush, CircleShape)
                    }
                )
                .padding(4.dp)
                .clip(CircleShape)
                .background(activeColor ?: MaterialTheme.colorScheme.surfaceContainerHigh)
        ) {
            val iconTint = if (activeColor != null) {
                if (contrastRatio(activeColor, Color.White) >= 3.5f) Color.White else Color(0xFF1A1A1A)
            } else {
                MaterialTheme.colorScheme.primary
            }
            Icon(
                painter = painterResource(if (isSelected) R.drawable.ic_check else R.drawable.ic_palette),
                contentDescription = "自定义主题色",
                tint = iconTint,
                modifier = Modifier.size(18.dp)
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "自定义",
            fontSize = 11.sp,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
            color = if (isSelected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
        )
    }
}

@Composable
private fun BackgroundPreviewBanner(
    imageFile: java.io.File,
    imageLoader: ImageLoader,
    scrimAlpha: Float,
    blurDp: Float
) {
    val context = LocalContext.current
    val previewRequest = remember(context, imageFile) {
        ImageRequest.Builder(context)
            .data(imageFile)
            .build()
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(128.dp)
            .clip(RoundedCornerShape(14.dp))
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
                shape = RoundedCornerShape(14.dp)
            )
    ) {
        val imageModifier = if (blurDp > 0.5f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Modifier
                .fillMaxSize()
                .blur(radius = blurDp.dp, edgeTreatment = BlurredEdgeTreatment.Rectangle)
        } else {
            Modifier.fillMaxSize()
        }
        AsyncImage(
            model = previewRequest,
            imageLoader = imageLoader,
            contentDescription = "当前背景预览",
            contentScale = ContentScale.Crop,
            modifier = imageModifier
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background.copy(alpha = scrimAlpha))
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "背景效果预览",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.primary
                ) {
                    Text(
                        text = "StarSign",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                    )
                }
            }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.85f)
            ) {
                Text(
                    text = "正文文字与卡片在当前壁纸上的对比效果",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }
    }
}
