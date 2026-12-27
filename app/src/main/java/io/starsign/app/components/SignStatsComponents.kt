package io.starsign.app.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.starsign.app.R

/** 单项签到方式统计元数据（用于统一设置页与寝室排行榜的中文标签和图标）。 */
data class SignStatTypeItem(
    val label: String,
    val description: String,
    @param:DrawableRes val iconRes: Int,
    val count: Int
)

/** 通用签到统计快照，汇总 6 种签到方式次数与叠加统计的代签次数。 */
data class SignStatSnapshot(
    val otherUserSign: Int = 0,
    val photoSign: Int = 0,
    val locationSign: Int = 0,
    val qrcodeSign: Int = 0,
    val clickSign: Int = 0,
    val gestureSign: Int = 0,
    val passwordSign: Int = 0
) {
    /** 6 种签到方式的成功总人次（包含给自己签到与帮他人代签）。 */
    val totalSignCount: Int
        get() = photoSign + locationSign + qrcodeSign + clickSign + gestureSign + passwordSign

    fun toTypeItems(): List<SignStatTypeItem> = listOf(
        SignStatTypeItem("位置", "位置 / 定位签到", R.drawable.ic_map_pin, locationSign),
        SignStatTypeItem("二维码", "扫码 / 二维码签到", R.drawable.ic_scan_qr_code, qrcodeSign),
        SignStatTypeItem("拍照", "拍照 / 图片签到", R.drawable.ic_camera, photoSign),
        SignStatTypeItem("点击", "普通点击签到", R.drawable.ic_square_mouse_pointer, clickSign),
        SignStatTypeItem("手势", "手势图案签到", R.drawable.ic_pattern_locking, gestureSign),
        SignStatTypeItem("签到码", "数字 / 签到码签到", R.drawable.ic_binary, passwordSign)
    )
}

/**
 * 统一的签到统计与代签排行榜说明弹窗，清晰解释：
 * 1. “代签次数”的含义及其叠加统计规则；
 * 2. 所有 7 个统计图标对应的中文名称；
 * 3. （寝室场景）代签排行榜排序与同步规则。
 */
@Composable
fun SignStatsExplanationDialog(
    isDormLeaderboardContext: Boolean,
    onDismiss: () -> Unit
) {
    SnackbarAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (isDormLeaderboardContext) "代签排行榜与统计说明" else "签到次数统计说明",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "核心概念",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        Text(
                            text = "• 代签次数：无论哪种签到方式，只要帮「代签用户」列表里的其他账号签到成功，每成功 1 人次即 +1（给自己签到不计入代签）。",
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                        Text(
                            text = "• 总签到次数：下方 6 种签到方式的次数之和，同时包含给自己签到与帮他人代签。",
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                        Text(
                            text = "• 叠加统计示例：一次位置签到中，给自己和 3 位室友都签成功，会记为「位置 +4」「总签到 +4」「代签 +3」（代签已包含在位置次数内，不是额外再加 3）。",
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                    }
                }

                Text(
                    text = "图标与项目对照",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatLegendRow(
                        iconRes = R.drawable.ic_users_round,
                        title = "代签",
                        description = "帮其他账号代签成功总人次（跨所有方式）"
                    )
                    SignStatSnapshot().toTypeItems().forEach { item ->
                        StatLegendRow(
                            iconRes = item.iconRes,
                            title = item.label,
                            description = item.description
                        )
                    }
                }

                if (isDormLeaderboardContext) {
                    HorizontalDivider()
                    Text(
                        text = "排行榜规则",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "• 排名以「代签次数」从高到低为准；代签次数相同时并列排名，并按总签到次数靠前展示。",
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                        Text(
                            text = "• 仅统计已加入寝室并同步过统计的成员；未加入寝室的托管账号暂无数据。",
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                        Text(
                            text = "• 统计数据仅在本寝室内同步共享，只包含签到次数的纯数字，不含课程与时间明细。",
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                    }
                }

                Spacer(Modifier.height(2.dp))
                Text(
                    text = "注：仅在签到成功时累加（失败或取消不计数），登出学习通账号不会清空本地累计次数。",
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text("知道了")
            }
        }
    )
}

@Composable
private fun StatLegendRow(
    @DrawableRes iconRes: Int,
    title: String,
    description: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = title,
            modifier = Modifier.size(16.dp),
            tint = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = title,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.width(46.dp)
        )
        Text(
            text = description,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
    }
}
