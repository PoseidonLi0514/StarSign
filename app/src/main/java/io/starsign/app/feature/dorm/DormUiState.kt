package io.starsign.app.feature.dorm

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.core.graphics.createBitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import io.starsign.app.data.dorm.DormApiException
import io.starsign.app.data.dorm.DormInviteDto
import io.starsign.app.data.dorm.DormInvitePreviewResponse
import io.starsign.app.data.dorm.DormMeStateResponse
import io.starsign.app.data.dorm.DormMemberDto
import io.starsign.app.data.dorm.DormMemberLocalSyncStatus
import io.starsign.app.data.dorm.DormPendingJoinRequestDto
import io.starsign.app.data.dorm.DormRefreshOutcome
import io.starsign.app.data.dorm.DormRules
import io.starsign.app.data.dorm.DormServerConfigStatus
import io.starsign.app.data.dorm.DormSyncReport
import io.starsign.app.datastore.ChaoxingFaceRecognitionImage
import io.starsign.app.utilities.ChaoxingPredictableException
import io.starsign.app.utilities.getThisOrCauseNetworkExceptionMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class DormServerTimeAnchor(
    val serverTimeMs: Long,
    val elapsedRealtimeMs: Long
)

internal sealed interface DormDialogState {
    data object CreateLobby : DormDialogState
    data object JoinLobbyByCode : DormDialogState
    data object ScanInviteQr : DormDialogState
    data object PasteInviteLink : DormDialogState
    data class PreviewInvite(
        val dormId: String,
        val inviteToken: String,
        val preview: DormInvitePreviewResponse
    ) : DormDialogState
    data class ShowInviteQr(val invite: DormInviteDto) : DormDialogState
    data class CreateInviteOptions(val dormId: String) : DormDialogState
    data class ConfirmRejectJoinRequest(
        val dormId: String,
        val request: DormPendingJoinRequestDto
    ) : DormDialogState
    data class ConfirmCancelLobby(
        val dormId: String,
        val dormName: String,
        val isOwner: Boolean
    ) : DormDialogState
    data class ConfirmKickProposal(val dormId: String, val member: DormMemberDto) : DormDialogState
    data class ConfirmLeaveDorm(val dormId: String, val dormName: String) : DormDialogState
    data class PostLeaveSecurityTip(val removedCount: Int) : DormDialogState
    data class EditMaxMembers(val dormId: String, val currentCount: Int, val currentMax: Int) : DormDialogState
}

/** 校验当前弹窗在最新服务端状态下是否仍有效，避免冲突刷新或状态切换后残留过期弹窗。 */
internal fun DormDialogState.isValidFor(remoteState: DormMeStateResponse?): Boolean = when (this) {
    DormDialogState.CreateLobby,
    DormDialogState.JoinLobbyByCode,
    DormDialogState.ScanInviteQr,
    DormDialogState.PasteInviteLink,
    is DormDialogState.PreviewInvite ->
        remoteState == null || remoteState.status == DormRules.STATUS_NONE

    is DormDialogState.ConfirmCancelLobby ->
        remoteState?.status == DormRules.STATUS_LOBBY && remoteState.dorm?.dormId == dormId

    is DormDialogState.CreateInviteOptions ->
        remoteState?.status == DormRules.STATUS_ACTIVE && remoteState.dorm?.dormId == dormId

    is DormDialogState.EditMaxMembers ->
        remoteState?.status == DormRules.STATUS_ACTIVE && remoteState.dorm?.dormId == dormId

    is DormDialogState.ConfirmLeaveDorm ->
        remoteState?.status == DormRules.STATUS_ACTIVE && remoteState.dorm?.dormId == dormId

    is DormDialogState.ShowInviteQr ->
        remoteState?.status == DormRules.STATUS_ACTIVE && remoteState.dorm != null

    is DormDialogState.ConfirmRejectJoinRequest ->
        remoteState?.status == DormRules.STATUS_ACTIVE &&
            remoteState.dorm?.dormId == dormId &&
            remoteState.dorm.pendingJoinRequests.any { it.requestId == request.requestId }

    is DormDialogState.ConfirmKickProposal ->
        remoteState?.status == DormRules.STATUS_ACTIVE &&
            remoteState.dorm?.dormId == dormId &&
            remoteState.dorm.members.size > 2 &&
            remoteState.dorm.members.any { it.memberId == member.memberId }

    is DormDialogState.PostLeaveSecurityTip -> true
}

internal data class DormUiState(
    val serverConfigStatus: DormServerConfigStatus = DormServerConfigStatus.UNCONFIGURED,
    val isServerConfigured: Boolean = false,
    val isLoading: Boolean = false,
    val isActionBusy: Boolean = false,
    val myMemberId: String = "",
    val remoteState: DormMeStateResponse? = null,
    val hasRoomKey: Boolean = false,
    val needsKeyRotation: Boolean = false,
    val syncReport: DormSyncReport? = null,
    val isLocalProfileDirty: Boolean = false,
    val isAccountMismatch: Boolean = false,
    val memberSyncStatuses: Map<String, DormMemberLocalSyncStatus> = emptyMap(),
    val lastErrorMessage: String? = null,
    val dialog: DormDialogState? = null,
    val serverTimeAnchor: DormServerTimeAnchor? = null,
    val facePhotos: List<ChaoxingFaceRecognitionImage> = emptyList(),
    val selectedFaceIds: Set<String> = emptySet(),
    val isAttachFacePhotos: Boolean = true
)

internal sealed interface DormUiEvent {
    data class ShowSnackbar(val message: String, val isError: Boolean = false) : DormUiEvent
}

private val DORM_TIMESTAMP_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.CHINA)

/** 使用单调时钟锚点推算当前校准后的服务端时间，避免本机时钟偏移导致倒计时误判过期。 */
internal fun computeCalibratedServerTimeMs(
    anchor: DormServerTimeAnchor?,
    elapsedRealtimeNowMs: Long,
    fallbackWallClockMs: Long
): Long {
    if (anchor == null || anchor.serverTimeMs <= 0L) return fallbackWallClockMs
    val deltaMs = (elapsedRealtimeNowMs - anchor.elapsedRealtimeMs).coerceAtLeast(0L)
    return anchor.serverTimeMs + deltaMs
}

/** 仅负责渲染倒计时的独立微组件：到期后自动退出协程循环，避免顶层页面每秒全量重组。 */
@Composable
internal fun DormCountdownScope(
    expiresAtMs: Long,
    serverTimeAnchor: DormServerTimeAnchor?,
    onExpired: (() -> Unit)? = null,
    content: @Composable (remainingText: String, isExpired: Boolean) -> Unit
) {
    val latestAnchor by rememberUpdatedState(serverTimeAnchor)
    val latestOnExpired by rememberUpdatedState(onExpired)

    var calibratedNowMs by remember(expiresAtMs) {
        mutableLongStateOf(
            computeCalibratedServerTimeMs(
                anchor = latestAnchor,
                elapsedRealtimeNowMs = SystemClock.elapsedRealtime(),
                fallbackWallClockMs = System.currentTimeMillis()
            )
        )
    }

    // 仅以 expiresAtMs 为 key，避免每次轮询更新 serverTimeAnchor 时重启协程并重复触发 onExpired
    LaunchedEffect(expiresAtMs) {
        if (expiresAtMs <= 0L) return@LaunchedEffect
        var hasNotifiedExpired = false
        while (true) {
            val now = computeCalibratedServerTimeMs(
                anchor = latestAnchor,
                elapsedRealtimeNowMs = SystemClock.elapsedRealtime(),
                fallbackWallClockMs = System.currentTimeMillis()
            )
            calibratedNowMs = now
            if (now >= expiresAtMs) {
                if (!hasNotifiedExpired) {
                    hasNotifiedExpired = true
                    latestOnExpired?.invoke()
                }
                break
            }
            delay(1000L)
        }
    }

    val isExpired = expiresAtMs > 0L && calibratedNowMs >= expiresAtMs
    val countdown = formatRemainingCountdown(expiresAtMs, calibratedNowMs)
    content(countdown, isExpired)
}

/** 使用单次 IntArray + setPixels 批量写入二维码像素，避免 40 万次 JNI 单像素调用。 */
internal suspend fun generateDormQrBitmap(content: String, sizePx: Int = 640): Bitmap =
    withContext(Dispatchers.Default) {
        val matrix = QRCodeWriter().encode(
            content,
            BarcodeFormat.QR_CODE,
            sizePx,
            sizePx,
            mapOf(
                EncodeHintType.CHARACTER_SET to "utf-8",
                EncodeHintType.MARGIN to 1,
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M
            )
        )
        val width = matrix.width
        val height = matrix.height
        val pixels = IntArray(width * height)
        var offset = 0
        for (y in 0 until height) {
            for (x in 0 until width) {
                pixels[offset++] = if (matrix[x, y]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
            }
        }
        createBitmap(width, height, Bitmap.Config.RGB_565).apply {
            setPixels(pixels, 0, width, 0, 0, width, height)
        }
    }

internal fun formatRemainingCountdown(expiresAtMs: Long, nowMs: Long): String {
    val remainMs = (expiresAtMs - nowMs).coerceAtLeast(0L)
    val remainSec = if (remainMs == 0L) 0L else (remainMs + 999L) / 1000L
    val min = remainSec / 60L
    val sec = remainSec % 60L
    return "%02d:%02d".format(Locale.US, min, sec)
}

internal fun formatDormTimestamp(tsMs: Long): String {
    if (tsMs <= 0L) return ""
    return runCatching {
        DORM_TIMESTAMP_FORMATTER.format(
            Instant.ofEpochMilli(tsMs).atZone(ZoneId.systemDefault())
        )
    }.getOrDefault("")
}

/** 过滤底层网络与异常堆栈细节，防止在 UI 错误卡片中暴露服务端 IP、端口或内部类名。 */
internal fun Throwable.toDormDisplayMessage(fallback: String): String {
    if (this is DormApiException) {
        val msg = message
        if (!msg.isNullOrBlank()) return msg
    }
    if (this is ChaoxingPredictableException) {
        val msg = message
        if (!msg.isNullOrBlank()) return msg
    }
    val networkMsg = getThisOrCauseNetworkExceptionMessage()
    if (!networkMsg.isNullOrBlank()) {
        return "$fallback：$networkMsg"
    }
    return fallback
}

/** 统一收敛刷新提示优先级：系统告警（退寝/拒审） > 成员增删摘要 > 常规操作 Toast。 */
internal fun resolveDormNoticeBanner(
    outcome: DormRefreshOutcome,
    fallbackToast: String?
): String? {
    if (!outcome.noticeMessage.isNullOrBlank()) {
        return outcome.noticeMessage
    }
    val syncSummary = outcome.syncReport
        ?.takeIf { it.newlyImportedCount > 0 || it.removedCount > 0 }
        ?.let { report ->
            buildString {
                if (report.newlyImportedCount > 0) append("新增同步 ${report.newlyImportedCount} 位室友")
                if (report.removedCount > 0) {
                    if (isNotEmpty()) append("，")
                    append("清理 ${report.removedCount} 位已离寝室友")
                }
            }
        }
    return syncSummary ?: fallbackToast
}

/**
 * 统一协调人脸共享总开关与单图勾选状态，避免出现“总开关关闭却勾选了单图”或“总开关打开但 0 张选中”的状态矛盾。
 */
internal fun resolveNextFaceSelection(
    isCurrentAttach: Boolean,
    currentSelectedIds: Set<String>,
    allFaceIds: List<String>,
    isMasterAttachTarget: Boolean? = null,
    toggledFaceId: String? = null
): Pair<Boolean, List<String>> {
    val validAll = allFaceIds.distinct()
    val validSet = validAll.toSet()

    if (isMasterAttachTarget != null) {
        return if (isMasterAttachTarget) {
            val retained = currentSelectedIds.filter { it in validSet }
            val nextSelected = if (retained.isNotEmpty()) retained else validAll
            (nextSelected.isNotEmpty()) to nextSelected
        } else {
            false to emptyList()
        }
    }

    if (toggledFaceId != null && toggledFaceId in validSet) {
        val next = currentSelectedIds.filterTo(LinkedHashSet()) { it in validSet }
        if (!next.remove(toggledFaceId)) {
            next.add(toggledFaceId)
        }
        val nextList = validAll.filter { it in next }
        return nextList.isNotEmpty() to nextList
    }

    val cleaned = validAll.filter { it in currentSelectedIds }
    return (isCurrentAttach && cleaned.isNotEmpty()) to cleaned
}
