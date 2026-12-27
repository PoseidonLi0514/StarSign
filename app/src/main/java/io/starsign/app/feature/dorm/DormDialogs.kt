package io.starsign.app.feature.dorm

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.starsign.app.data.dorm.CreatedDormInvite
import io.starsign.app.data.dorm.DormCandidateOtherUser
import io.starsign.app.data.dorm.DormInvitePreviewResponse
import io.starsign.app.data.dorm.DormMemberDto
import io.starsign.app.data.dorm.DormRules
import io.starsign.app.data.dorm.DormSuperLink
import kotlinx.coroutines.CancellationException

/** 弹窗内联错误提示：避免弹窗打开时错误 Snackbar 渲染在 AlertDialog 窗口背后不可见。 */
@Composable
private fun DialogInlineErrorBanner(errorMessage: String?) {
    if (errorMessage.isNullOrBlank()) return
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = errorMessage,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
        )
    }
}

/** 弹窗 1：创建寝室（支持顺手多选预导入本地已有室友）。 */
@Composable
internal fun CreateDormDialog(
    candidates: List<DormCandidateOtherUser>,
    isBusy: Boolean,
    errorMessage: String? = null,
    onDismiss: () -> Unit,
    onConfirm: (dormName: String, maxMembers: Int, selectedPhones: List<String>) -> Unit
) {
    var dormName by remember { mutableStateOf("") }
    var maxMembers by remember { mutableIntStateOf(DormRules.DEFAULT_MAX_MEMBERS) }
    var selectedPhones by remember { mutableStateOf(emptySet<String>()) }
    val validPhones = remember(candidates) { candidates.mapTo(HashSet()) { it.phoneNumber } }
    LaunchedEffect(validPhones) {
        val pruned = selectedPhones.filterTo(HashSet()) { it in validPhones }
        if (pruned.size != selectedPhones.size) selectedPhones = pruned
    }

    val maxSelectable = (maxMembers - 1).coerceAtLeast(0)
    val isNameValid = dormName.trim().isNotEmpty() && dormName.trim().length <= 32

    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        title = { Text("创建寝室") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                DialogInlineErrorBanner(errorMessage)
                OutlinedTextField(
                    value = dormName,
                    onValueChange = { dormName = it.take(32) },
                    label = { Text("寝室名称（如 302 寝室）") },
                    singleLine = true,
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("人数上限：$maxMembers 人", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            onClick = {
                                if (maxMembers > DormRules.MIN_MAX_MEMBERS) {
                                    maxMembers--
                                    if (selectedPhones.size > maxMembers - 1) {
                                        selectedPhones = selectedPhones.take(maxMembers - 1).toSet()
                                    }
                                }
                            },
                            enabled = !isBusy && maxMembers > DormRules.MIN_MAX_MEMBERS
                        ) { Text("-") }
                        OutlinedButton(
                            onClick = { if (maxMembers < DormRules.MAX_MAX_MEMBERS) maxMembers++ },
                            enabled = !isBusy && maxMembers < DormRules.MAX_MAX_MEMBERS
                        ) { Text("+") }
                    }
                }

                if (candidates.isNotEmpty()) {
                    Text(
                        text = "顺手预导入本地已有室友（可选，已选 ${selectedPhones.size}/$maxSelectable）",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "预导入后全寝立刻可用；对方日后入寝凭手机号自动认领，且你本地原手动账号不会受影响。",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    candidates.forEach { candidate ->
                        key(candidate.phoneNumber) {
                            val isChecked = candidate.phoneNumber in selectedPhones
                            val canCheck = isChecked || selectedPhones.size < maxSelectable
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !isBusy && canCheck) {
                                        selectedPhones = if (isChecked) {
                                            selectedPhones - candidate.phoneNumber
                                        } else {
                                            selectedPhones + candidate.phoneNumber
                                        }
                                    }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = isChecked,
                                    onCheckedChange = null,
                                    enabled = !isBusy && canCheck
                                )
                                Spacer(Modifier.width(6.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(candidate.displayName, fontSize = 14.sp)
                                    val obsoleteTip = if (candidate.isObsoleteSession) " · 凭据可能已过期" else ""
                                    Text(
                                        text = "${candidate.maskedPhone} · ${if (candidate.faceCount > 0) "${candidate.faceCount}张人脸" else "无人脸"}$obsoleteTip",
                                        fontSize = 11.sp,
                                        color = if (candidate.isObsoleteSession) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(dormName.trim(), maxMembers, selectedPhones.toList()) },
                enabled = !isBusy && isNameValid
            ) { Text(if (isBusy) "创建中…" else "立即创建") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isBusy) { Text("取消") }
        }
    )
}

/** 弹窗 2：配置并生成 SuperLink 邀请码（有效期、次数、是否需审批）。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CreateInviteOptionsDialog(
    defaultMaxUses: Int,
    isBusy: Boolean,
    errorMessage: String? = null,
    onDismiss: () -> Unit,
    onConfirm: (ttlMinutes: Int, maxUses: Int, requiresApproval: Boolean) -> Unit
) {
    val ttlPresets = remember { listOf(15 to "15分钟", 60 to "1小时", 1440 to "24小时", 10080 to "7天") }
    var selectedTtl by remember { mutableIntStateOf(60) }
    var maxUses by remember(defaultMaxUses) { mutableIntStateOf(defaultMaxUses.coerceIn(1, 20)) }
    var isRequiresApproval by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        title = { Text("生成 SuperLink 邀请") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 400.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                DialogInlineErrorBanner(errorMessage)
                Text("选择邀请有效期", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ttlPresets.forEach { (minutes, label) ->
                        FilterChip(
                            selected = selectedTtl == minutes,
                            enabled = !isBusy,
                            onClick = { selectedTtl = minutes },
                            label = { Text(label, fontSize = 12.sp) }
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("可用次数上限：$maxUses 次", fontSize = 14.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            onClick = { if (maxUses > 1) maxUses-- },
                            enabled = !isBusy && maxUses > 1
                        ) { Text("-") }
                        OutlinedButton(
                            onClick = { if (maxUses < 20) maxUses++ },
                            enabled = !isBusy && maxUses < 20
                        ) { Text("+") }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("入寝需群主审批", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text(
                            text = if (isRequiresApproval) "室友点开链接提交加密账号后，需你点击同意才生效" else "默认免审批：室友点开链接或扫码一步直进",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = isRequiresApproval,
                        onCheckedChange = { isRequiresApproval = it },
                        enabled = !isBusy
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(selectedTtl, maxUses, isRequiresApproval) },
                enabled = !isBusy
            ) { Text(if (isBusy) "生成中…" else "生成邀请") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isBusy) { Text("取消") }
        }
    )
}

/** 弹窗 3：展示生成的 SuperLink 二维码与一键复制分享。 */
@Composable
internal fun ShowDormInviteQrDialog(
    created: CreatedDormInvite,
    dormName: String,
    clockAnchor: DormServerClockAnchor?,
    isBusy: Boolean,
    errorMessage: String? = null,
    onDismiss: () -> Unit,
    onRevoke: (inviteId: String) -> Unit
) {
    val context = LocalContext.current
    var qrBitmap by remember(created.inviteUrl) { mutableStateOf<Bitmap?>(null) }
    var isQrFailed by remember(created.inviteUrl) { mutableStateOf(false) }

    LaunchedEffect(created.inviteUrl) {
        isQrFailed = false
        qrBitmap = runCatching { generateDormQrBitmap(created.inviteUrl) }
            .onFailure { err ->
                if (err is CancellationException) throw err
                isQrFailed = true
            }
            .getOrNull()
    }
    val imageBitmap = remember(qrBitmap) { qrBitmap?.asImageBitmap() }

    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        title = { Text("分享寝室邀请") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                DialogInlineErrorBanner(errorMessage)
                val modeLabel = if (created.invite.requiresApproval) "需群主审批" else "免审批一步直进"
                Text(
                    text = "「${dormName.ifBlank { "我的寝室" }}」· $modeLabel · 限 ${created.invite.maxUses} 次",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.size(220.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        when {
                            isQrFailed -> Text("二维码生成失败，请复制链接分享", fontSize = 12.sp)
                            imageBitmap == null -> CircularProgressIndicator(modifier = Modifier.size(28.dp))
                            else -> Image(
                                bitmap = imageBitmap,
                                contentDescription = "寝室邀请二维码",
                                modifier = Modifier.size(204.dp)
                            )
                        }
                    }
                }

                DormCountdownText(
                    expiresAtMs = created.invite.expiresAtMs,
                    clockAnchor = clockAnchor
                ) { remain, isExpired ->
                    Text(
                        text = if (isExpired) "该邀请链接已过期，请关闭后重新生成" else "剩余有效：$remain（含本地端到端密钥 #k=）",
                        fontSize = 12.sp,
                        color = if (isExpired) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Button(
                        onClick = {
                            copySensitiveToClipboard(context, "StarSign 寝室邀请", created.shareMessage)
                            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                                Toast.makeText(context, "已复制分享文案，可直接发到寝室群", Toast.LENGTH_SHORT).show()
                            }
                        },
                        enabled = !isExpired && !isBusy,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("复制微信分享文案") }

                    OutlinedButton(
                        onClick = {
                            copySensitiveToClipboard(context, "StarSign 邀请链接", created.inviteUrl)
                            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                                Toast.makeText(context, "已复制纯邀请链接", Toast.LENGTH_SHORT).show()
                            }
                        },
                        enabled = !isExpired && !isBusy,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("仅复制 SuperLink 链接") }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, enabled = !isBusy) { Text("完成") }
        },
        dismissButton = {
            TextButton(
                onClick = { onRevoke(created.invite.inviteId) },
                enabled = !isBusy
            ) { Text("作废此链接", color = MaterialTheme.colorScheme.error) }
        }
    )
}

/** 弹窗 4：粘贴 SuperLink / 分享文案加入寝室。 */
@Composable
internal fun PasteDormInviteDialog(
    isBusy: Boolean,
    errorMessage: String? = null,
    onDismiss: () -> Unit,
    onParsedInvite: (DormSuperLink.ParsedDormInvite) -> Unit
) {
    var inputText by remember { mutableStateOf("") }
    var parseError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        title = { Text("粘贴寝室邀请链接") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DialogInlineErrorBanner(errorMessage)
                Text(
                    text = "支持直接粘贴完整微信分享文案、https:// SuperLink 或 starsign://dorm-join 链接。",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = inputText,
                    onValueChange = {
                        inputText = it
                        parseError = null
                    },
                    label = { Text("邀请链接或分享文本") },
                    minLines = 3,
                    maxLines = 5,
                    isError = parseError != null,
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth()
                )
                parseError?.let { errText ->
                    Text(errText, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val parsed = DormSuperLink.parseInviteInput(inputText)
                    if (parsed == null) {
                        parseError = "未识别到合法邀请链接（需包含 d、c 参数与 #k= 密钥片段）"
                    } else {
                        onParsedInvite(parsed)
                    }
                },
                enabled = !isBusy && inputText.isNotBlank()
            ) { Text(if (isBusy) "校验中…" else "校验并预览") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isBusy) { Text("取消") }
        }
    )
}

/** 弹窗 5：入寝预览确认（一步直进或提交审批）。 */
@Composable
internal fun PreviewDormInviteDialog(
    preview: DormInvitePreviewResponse,
    clockAnchor: DormServerClockAnchor?,
    isBusy: Boolean,
    errorMessage: String? = null,
    onDismiss: () -> Unit,
    onConfirmJoin: () -> Unit
) {
    val joinButtonText = if (preview.requiresApproval) "提交入寝申请" else "立即加入并同步"
    var isInviteExpired by remember(preview.expiresAtMs) { mutableStateOf(false) }
    val canJoin = !preview.isLocked && !preview.isFull && preview.remainingUses > 0 && !isInviteExpired

    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        title = { Text("加入寝室「${preview.dormName}」") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                DialogInlineErrorBanner(errorMessage)
                Text("群主：${preview.ownerName}", fontSize = 14.sp)
                Text(
                    text = "成员：${preview.memberCount} 人 · 共享账号：${preview.activeAccountCount}/${preview.maxMembers}",
                    fontSize = 14.sp
                )
                Text(
                    text = if (preview.requiresApproval) "入寝方式：需群主点击同意（加密账号随申请一并提交）" else "入寝方式：免审批一步直进",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.primary
                )
                if (preview.expiresAtMs > 0L) {
                    DormCountdownText(
                        expiresAtMs = preview.expiresAtMs,
                        clockAnchor = clockAnchor,
                        onExpired = { isInviteExpired = true }
                    ) { remain, isExpired ->
                        isInviteExpired = isExpired
                        Text(
                            text = if (isExpired) "该邀请链接已过期" else "邀请剩余有效：$remain · 剩余次数：${preview.remainingUses}",
                            fontSize = 12.sp,
                            color = if (isExpired) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                when {
                    preview.isLocked -> Text("该寝室已锁定，暂无法加入。", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                    preview.isFull -> Text("该寝室成员人数已满。", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                    preview.remainingUses <= 0 -> Text("该邀请链接使用次数已耗尽。", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                    preview.canClaimOnly -> Text(
                        text = "提示：账号名额已满，仅群主已预导入的室友可凭同手机号自动认领加入。",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    text = "加入后你的学习通凭据与所选人脸将使用链接中的本地密钥端到端加密同步，服务器无法解密。",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirmJoin,
                enabled = !isBusy && canJoin
            ) { Text(if (isBusy) "提交中…" else joinButtonText) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isBusy) { Text("取消") }
        }
    )
}

/** 弹窗 6：复用的本地手动室友多选框（群主预导入 & 成员推荐导入共用）。 */
@Composable
internal fun SelectLocalRoommatesDialog(
    mode: LocalRoommatePickerMode,
    candidates: List<DormCandidateOtherUser>,
    remainingSlots: Int,
    isBusy: Boolean,
    errorMessage: String? = null,
    onDismiss: () -> Unit,
    onConfirm: (selectedPhones: List<String>) -> Unit
) {
    val maxSelectable = remainingSlots.coerceIn(0, DormRules.MAX_MAX_MEMBERS)
    var selectedPhones by remember { mutableStateOf(emptySet<String>()) }
    val validPhones = remember(candidates) { candidates.mapTo(HashSet()) { it.phoneNumber } }
    LaunchedEffect(validPhones, maxSelectable) {
        val pruned = selectedPhones.filter { it in validPhones }.take(maxSelectable).toSet()
        if (pruned != selectedPhones) selectedPhones = pruned
    }

    val title = if (mode == LocalRoommatePickerMode.PRE_IMPORT) "预导入本地室友" else "推荐本地室友给群主"
    val subtitle = if (mode == LocalRoommatePickerMode.PRE_IMPORT) {
        "勾选你本地手动扫码添加过的室友，端到端加密后立即共享给全寝；对方本人日后入寝可自动认领。"
    } else {
        "勾选你本地手动添加过的室友提交给群主，群主一键同意后全寝可用。"
    }
    val confirmLabel = if (mode == LocalRoommatePickerMode.PRE_IMPORT) "立即预导入" else "提交推荐"

    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DialogInlineErrorBanner(errorMessage)
                Text(subtitle, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (maxSelectable == 0) {
                    Text(
                        text = "当前寝室活跃账号名额已满，请先让群主调高人数上限或移除未认领账号后再导入。",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error
                    )
                } else {
                    Text(
                        text = "当前剩余可用账号名额：$maxSelectable（已选 ${selectedPhones.size}/$maxSelectable）",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                if (candidates.isEmpty()) {
                    Text(
                        text = "暂无可导入的本地手动室友（已排除本人、已在寝室池中的室友及无密码账号）。",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                } else {
                    candidates.forEach { candidate ->
                        key(candidate.phoneNumber) {
                            val isChecked = candidate.phoneNumber in selectedPhones
                            val canCheck = isChecked || selectedPhones.size < maxSelectable
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !isBusy && canCheck) {
                                        selectedPhones = if (isChecked) {
                                            selectedPhones - candidate.phoneNumber
                                        } else {
                                            selectedPhones + candidate.phoneNumber
                                        }
                                    }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(checked = isChecked, onCheckedChange = null, enabled = !isBusy && canCheck)
                                Spacer(Modifier.width(6.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(candidate.displayName, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                    val obsoleteTip = if (candidate.isObsoleteSession) " · 凭据可能已过期" else ""
                                    Text(
                                        text = "${candidate.maskedPhone} · ${if (candidate.faceCount > 0) "${candidate.faceCount}张人脸" else "无人脸"}$obsoleteTip",
                                        fontSize = 11.sp,
                                        color = if (candidate.isObsoleteSession) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(selectedPhones.toList()) },
                enabled = !isBusy && maxSelectable > 0 && selectedPhones.isNotEmpty()
            ) { Text(if (isBusy) "提交中…" else "$confirmLabel（${selectedPhones.size}）") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isBusy) { Text("取消") }
        }
    )
}

/** 弹窗 7：编辑寝室名与人数上限。 */
@Composable
internal fun EditDormSettingsDialog(
    currentName: String,
    currentMaxMembers: Int,
    minAllowedMembers: Int,
    isBusy: Boolean,
    errorMessage: String? = null,
    onDismiss: () -> Unit,
    onConfirm: (newName: String, newMaxMembers: Int) -> Unit
) {
    var dormName by remember(currentName) { mutableStateOf(currentName) }
    val minBound = minAllowedMembers.coerceIn(DormRules.MIN_MAX_MEMBERS, DormRules.MAX_MAX_MEMBERS)
    var maxMembers by remember(currentMaxMembers, minBound) {
        mutableIntStateOf(currentMaxMembers.coerceIn(minBound, DormRules.MAX_MAX_MEMBERS))
    }
    val hasChanged = dormName.trim() != currentName.trim() || maxMembers != currentMaxMembers

    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        title = { Text("修改寝室设置") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                DialogInlineErrorBanner(errorMessage)
                OutlinedTextField(
                    value = dormName,
                    onValueChange = { dormName = it.take(32) },
                    label = { Text("寝室名称") },
                    singleLine = true,
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("人数上限：$maxMembers 人", fontSize = 14.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            onClick = { if (maxMembers > minBound) maxMembers-- },
                            enabled = !isBusy && maxMembers > minBound
                        ) { Text("-") }
                        OutlinedButton(
                            onClick = { if (maxMembers < DormRules.MAX_MAX_MEMBERS) maxMembers++ },
                            enabled = !isBusy && maxMembers < DormRules.MAX_MAX_MEMBERS
                        ) { Text("+") }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(dormName.trim(), maxMembers) },
                enabled = !isBusy && dormName.trim().isNotEmpty() && hasChanged
            ) { Text(if (isBusy) "保存中…" else "保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isBusy) { Text("取消") }
        }
    )
}

/** 弹窗 8：群主转让。 */
@Composable
internal fun TransferOwnerDialog(
    candidates: List<DormMemberDto>,
    isBusy: Boolean,
    errorMessage: String? = null,
    onDismiss: () -> Unit,
    onConfirm: (targetMemberId: String) -> Unit
) {
    var selectedId by remember(candidates) { mutableStateOf(candidates.firstOrNull()?.memberId.orEmpty()) }

    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        title = { Text("转让群主身份") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                DialogInlineErrorBanner(errorMessage)
                Text(
                    text = "转让后你将变为普通成员，新群主将拥有邀请、审批、移出成员与解散寝室权限。",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                candidates.forEach { member ->
                    key(member.memberId) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !isBusy) { selectedId = member.memberId }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = selectedId == member.memberId,
                                onClick = null,
                                enabled = !isBusy
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("${member.displayName}（${member.maskedPhone}）", fontSize = 14.sp)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(selectedId) },
                enabled = !isBusy && selectedId.isNotBlank()
            ) { Text(if (isBusy) "转让中…" else "确认转让") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isBusy) { Text("取消") }
        }
    )
}

/** 弹窗 9：通用二次确认框（复用于移出成员、删除托管账号、退寝、解散、拒绝审批）。 */
@Composable
internal fun DormGenericConfirmDialog(
    dialog: DormDialogState.ConfirmAction,
    isBusy: Boolean,
    errorMessage: String? = null,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        title = { Text(dialog.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DialogInlineErrorBanner(errorMessage)
                Text(dialog.message, fontSize = 14.sp, lineHeight = 20.sp)
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = !isBusy,
                colors = if (dialog.isDestructive) {
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                } else {
                    ButtonDefaults.buttonColors()
                }
            ) { Text(if (isBusy) "处理中…" else dialog.confirmText) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isBusy) { Text("取消") }
        }
    )
}

private fun copySensitiveToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    val clip = ClipData.newPlainText(label, text)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
    }
    cm.setPrimaryClip(clip)
}
