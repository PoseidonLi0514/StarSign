/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import org.aquamarine5.brainspark.chaoxingsignfaker.R
import org.aquamarine5.brainspark.chaoxingsignfaker.data.settings.AppTooltipKey
import org.aquamarine5.brainspark.chaoxingsignfaker.data.settings.TooltipRepository
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.chaoxingDataStore

@Composable
fun FaceRecognitionNewFeatureTips(isDisplayNewFeature: MutableState<Boolean>) {
    val context = LocalContext.current
    val tooltipRepository = remember(context) { TooltipRepository(context.chaoxingDataStore) }
    Column {
        CommonCardTip(
            icon = R.drawable.ic_scan_face,
            containerColor = Color(0xFF12AA9C),
            text = "感谢 @miloce 提供人脸识别技术支持。\n拍摄或上传人脸识别照片时，请选择竖屏正脸睁眼照片。",
            modifier = Modifier.zIndex(1f)
        )
        NewFeatureTipsCard(
            isDisplayNewFeature,
            tipsContent = {
                Text(
                    "现在 StarSign 可以保存用户的人脸照片，可以不需要手动上传了。",
                    fontSize = 14.sp,
                    lineHeight = 16.sp
                )
            },
            modifier = Modifier.padding(0.dp, 1.dp)
        ) {
            tooltipRepository.markLearnt(AppTooltipKey.SAVE_FACE_RECOGNITION_IMAGES_TO_LOCAL)
        }
    }
}
