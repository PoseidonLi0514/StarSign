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
import io.starsign.app.ui.theme.Orange

@Composable
internal fun DormLandingSection(
    serverConfigStatus: DormServerConfigStatus,
    isBusy: Boolean,
    errorMessage: String?,
    onCreateLobby: () -> Unit,
    onJoinByCode: () -> Unit,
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
                    "当前调试包未配置寝室同步服务端地址（local.properties 中需配置 dorm.endpoint），请参考 server/dorm-sync/README.md 完成部署与配置。"
                } else {
                    "当前安装包暂未启用寝室同步服务端，请联系发布者或管理员确认服务端配置。"
                }

                DormServerConfigStatus.MISCONFIGURED -> if (BuildConfig.DEBUG) {
                    "寝室同步服务端地址或证书配置无效（仅支持 HTTPS 端点及合法 X.509 证书），请检查 local.properties 中的 dorm.* 配置。"
                } else {
                    "寝室同步服务端配置异常（地址或证书无效），请联系发布者检查更新。"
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
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer
                ),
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

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer
            )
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
                        text = "寝室账号池互助",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "加入同一寝室后自动去重同步所有室友代签账号，告别大寝室反复互相扫码。",
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                )
            }
        }

        // 入口 1：面对面限时建寝室
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("面对面快速建寝室", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(
                    "在寝室里选 1 / 3 / 5 分钟倒计时生成随机 6 位建寝码，在场室友输入同一个码进入大厅，发起人核对名单无误后一键发车。",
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
                        onClick = onCreateLobby,
                        enabled = isServerReady && !isBusy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("创建寝室")
                    }
                    OutlinedButton(
                        onClick = onJoinByCode,
                        enabled = isServerReady && !isBusy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("输建寝码加入")
                    }
                }
            }
        }

        // 入口 2：扫码 / 链接补录申请
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("加入已有寝室（补录审批）", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(
                    "未赶上面对面建寝的室友，可扫描寝室临时邀请二维码或粘贴邀请链接；预览成员确认无误后提交申请，经超过 50% 室友同意自动入池。",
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
                        Text("粘贴邀请链接")
                    }
                }
            }
        }

        // 安全须知卡片
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
            )
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("安全保障说明", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "• 端到端加密（E2EE）：你的学习通账号与密码仅在手机端用寝室密钥加密，服务端仅存密文与脱敏姓名/尾号。",
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "• 严格准入：仅同步本人主账号（不上传你本地其他好友）；补录需超半数室友同意，任意 1 人标记“不认识”即刻拦截。",
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "• 防扩散与止损：寝室同步来的账号禁止二次转发；退出寝室时自动全清所有寝室成员，并自动轮换剩余成员密钥。",
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
