package io.starsign.app.feature.dorm

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.starsign.app.BuildConfig
import io.starsign.app.R
import io.starsign.app.components.CommonCardTip
import io.starsign.app.data.dorm.DormServerConfigStatus
import io.starsign.app.data.dorm.DormSuperLink
import io.starsign.app.ui.theme.Orange

@Composable
internal fun DormLandingSection(
    serverConfigStatus: DormServerConfigStatus,
    isBusy: Boolean,
    errorMessage: String?,
    clipboardInvite: DormClipboardInviteBanner?,
    onAcceptClipboardInvite: (DormSuperLink.ParsedDormInvite) -> Unit,
    onDismissClipboardInvite: () -> Unit,
    onCreateDorm: () -> Unit,
    onScanInvite: () -> Unit,
    onPasteInvite: () -> Unit,
    onRetryRefresh: () -> Unit
) {
    val isServerReady = serverConfigStatus == DormServerConfigStatus.READY

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (!isServerReady) {
            val configTip = when (serverConfigStatus) {
                DormServerConfigStatus.UNCONFIGURED -> if (BuildConfig.DEBUG) {
                    "当前调试包未配置寝室同步服务端地址（local.properties 中需配置 dorm.endpoint），请参考 server/dorm-sync/README.md。"
                } else {
                    "当前安装包暂未启用寝室同步服务端，请联系发布者确认服务端配置。"
                }

                DormServerConfigStatus.MISCONFIGURED -> if (BuildConfig.DEBUG) {
                    "寝室同步服务端地址或证书配置无效（仅支持 HTTPS 及合法 X.509 证书），请检查 local.properties。"
                } else {
                    "寝室同步服务端配置异常，请联系发布者检查更新。"
                }

                DormServerConfigStatus.READY -> ""
            }
            CommonCardTip(
                icon = R.drawable.ic_triangle_alert,
                containerColor = Orange,
                contentColor = Color.Black,
                text = configTip
            )
        }

        if (isServerReady && !errorMessage.isNullOrBlank()) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = errorMessage,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        fontSize = 13.sp,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = onRetryRefresh, enabled = !isBusy) {
                        Text("重试")
                    }
                }
            }
        }

        if (isServerReady && clipboardInvite != null) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            painterResource(R.drawable.ic_sparkles),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = clipboardInvite.sourceHint,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { onAcceptClipboardInvite(clipboardInvite.parsed) },
                            enabled = !isBusy
                        ) {
                            Text("一键查看并加入")
                        }
                        TextButton(onClick = onDismissClipboardInvite, enabled = !isBusy) {
                            Text("忽略")
                        }
                    }
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        painterResource(R.drawable.ic_dorm_house),
                        contentDescription = null,
                        modifier = Modifier.size(26.dp),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "寝室端到端共享账号池",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "建群即用，支持群主预导入本地已有室友、SuperLink 微信一键拉人，密码与人脸照片在本地端到端加密后静默自动同步。",
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.88f)
                )
            }
        }

        // 主操作 1：创建寝室（支持顺手预导入本地室友）
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("创建新寝室", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(
                    "立即生效，无需等全员同时上线；可顺手勾选你本地已扫码加过的室友一键预导入，室友日后入寝凭手机号盲哈希自动认领。",
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = onCreateDorm,
                    enabled = isServerReady && !isBusy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(painterResource(R.drawable.ic_user_round_plus), null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("创建寝室")
                }
            }
        }

        // 主操作 2：扫码 / 粘贴 SuperLink 加入寝室
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("加入已有寝室", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(
                    "扫描群主二维码，或直接点开/粘贴微信群里的 SuperLink 邀请链接即可加入并自动同步全寝代签账号。",
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = onScanInvite,
                        enabled = isServerReady && !isBusy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(painterResource(R.drawable.ic_scan_qr_code), null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("扫码加入")
                    }
                    OutlinedButton(
                        onClick = onPasteInvite,
                        enabled = isServerReady && !isBusy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(painterResource(R.drawable.ic_link), null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("粘贴链接")
                    }
                }
            }
        }

        Text(
            text = "零知识隐私保护：寝室加密密钥仅存于邀请链接 #k= 片段与本机，服务器不接触明文手机号、密码或人脸照片。退寝后自动清理寝室新导入账号，保留你原手动扫码添加的室友。",
            fontSize = 12.sp,
            lineHeight = 17.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
    }
}
