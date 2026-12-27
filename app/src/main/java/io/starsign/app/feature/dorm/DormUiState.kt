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
import io.starsign.app.data.dorm.CreatedDormInvite
import io.starsign.app.data.dorm.DormAccountLocalSyncStatus
import io.starsign.app.data.dorm.DormCandidateOtherUser
import io.starsign.app.data.dorm.DormInvitePreviewResponse
import io.starsign.app.data.dorm.DormMeStateResponse
import io.starsign.app.data.dorm.DormMemberDto
import io.starsign.app.data.dorm.DormRules
import io.starsign.app.data.dorm.DormServerConfigStatus
import io.starsign.app.data.dorm.DormSignStatsDto
import io.starsign.app.data.dorm.DormSuperLink
import io.starsign.app.data.dorm.DormSyncReport
import io.starsign.app.datastore.DormLocalState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal data class DormSelfFaceOption(
    val objectId: String,
    val label: String
)

internal data class DormClipboardInviteBanner(
    val parsed: DormSuperLink.ParsedDormInvite,
    val sourceHint: String
)

internal data class DormServerClockAnchor(
    val serverTimeMs: Long,
    val elapsedRealtimeMs: Long
) {
    fun currentTimeMs(
        elapsedRealtimeNowMs: Long = SystemClock.elapsedRealtime(),
        fallbackWallClockMs: Long = System.currentTimeMillis()
    ): Long {
        if (serverTimeMs <= 0L) return fallbackWallClockMs
        val delta = (elapsedRealtimeNowMs - elapsedRealtimeMs).coerceAtLeast(0L)
        return serverTimeMs + delta
    }
}

internal enum class LocalRoommatePickerMode {
    PRE_IMPORT,
    NOMINATE
}

internal sealed interface DormPendingConfirmAction {
    data class KickMember(val dormId: String, val memberId: String) : DormPendingConfirmAction
    data class DeleteUnclaimedAccount(val dormId: String, val accountId: String) : DormPendingConfirmAction
    data class RejectJoinRequest(val dormId: String, val requestId: String) : DormPendingConfirmAction
    data class RejectNomination(val dormId: String, val accountId: String) : DormPendingConfirmAction
    data class LeaveDorm(val dormId: String) : DormPendingConfirmAction
    data class DissolveDorm(val dormId: String) : DormPendingConfirmAction
    data class CancelPendingRequest(val requestId: String) : DormPendingConfirmAction
}

internal sealed interface DormDialogState {
    data object CreateDorm : DormDialogState
    data class CreateInvite(val dormId: String, val defaultMaxUses: Int) : DormDialogState
    data class ShowInviteQr(val created: CreatedDormInvite) : DormDialogState
    data object PasteInviteLink : DormDialogState
    data object ScanInviteQr : DormDialogState
    data class PreviewInvite(
        val parsed: DormSuperLink.ParsedDormInvite,
        val preview: DormInvitePreviewResponse
    ) : DormDialogState

    data class SelectLocalRoommates(
        val dormId: String,
        val mode: LocalRoommatePickerMode,
        val remainingSlots: Int = DormRules.MAX_MAX_MEMBERS
    ) : DormDialogState

    data class EditDormSettings(
        val dormId: String,
        val currentName: String,
        val currentMaxMembers: Int,
        val minAllowedMembers: Int
    ) : DormDialogState

    data class TransferOwner(
        val dormId: String,
        val candidates: List<DormMemberDto>
    ) : DormDialogState

    data class ConfirmAction(
        val title: String,
        val message: String,
        val confirmText: String,
        val isDestructive: Boolean,
        val action: DormPendingConfirmAction
    ) : DormDialogState
}

internal sealed interface DormUiEvent {
    data class ShowSnackbar(val message: String, val isError: Boolean = false) : DormUiEvent
}

internal data class DormUiState(
    val isLoading: Boolean = true,
    val isActionBusy: Boolean = false,
    val serverConfigStatus: DormServerConfigStatus = DormServerConfigStatus.UNCONFIGURED,
    val errorMessage: String? = null,
    val myMemberId: String = "",
    val hasRoomKey: Boolean = false,
    val isAccountMismatch: Boolean = false,
    val localDormState: DormLocalState = DormLocalState.getDefaultInstance(),
    val localSignStats: DormSignStatsDto = DormSignStatsDto(),
    val remoteState: DormMeStateResponse? = null,
    val serverClockAnchor: DormServerClockAnchor? = null,
    val accountSyncStatuses: Map<String, DormAccountLocalSyncStatus> = emptyMap(),
    val lastSyncReport: DormSyncReport? = null,
    val availableSelfFaces: List<DormSelfFaceOption> = emptyList(),
    val candidateLocalUsers: List<DormCandidateOtherUser> = emptyList(),
    val clipboardInvite: DormClipboardInviteBanner? = null,
    val dialog: DormDialogState? = null,
    val dialogError: String? = null
) {
    val isServerConfigured: Boolean
        get() = serverConfigStatus == DormServerConfigStatus.READY
}

/** 仅在倒计时显示节点内部每秒刷新，避免整页重组。 */
@Composable
internal fun DormCountdownText(
    expiresAtMs: Long,
    clockAnchor: DormServerClockAnchor?,
    onExpired: (() -> Unit)? = null,
    content: @Composable (remainingLabel: String, isExpired: Boolean) -> Unit
) {
    val latestAnchor by rememberUpdatedState(clockAnchor)
    val latestOnExpired by rememberUpdatedState(onExpired)
    var nowMs by remember(expiresAtMs) {
        mutableLongStateOf(clockAnchor?.currentTimeMs() ?: System.currentTimeMillis())
    }

    LaunchedEffect(expiresAtMs) {
        if (expiresAtMs <= 0L) return@LaunchedEffect
        var hasNotified = false
        while (true) {
            val current = latestAnchor?.currentTimeMs() ?: System.currentTimeMillis()
            nowMs = current
            if (current >= expiresAtMs) {
                if (!hasNotified) {
                    hasNotified = true
                    latestOnExpired?.invoke()
                }
                break
            }
            delay(1000L)
        }
    }

    val isExpired = expiresAtMs > 0L && (expiresAtMs - nowMs) < 1000L
    content(DormRules.formatRemainingTime(expiresAtMs, nowMs), isExpired)
}

/** 批量像素生成二维码 Bitmap，在 Default 调度器上执行不阻塞主线程。 */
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

private val DORM_TIMESTAMP_PATTERN: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")

internal fun formatDormTimestamp(tsMs: Long): String {
    if (tsMs <= 0L) return ""
    return runCatching {
        DORM_TIMESTAMP_PATTERN.withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(tsMs))
    }.getOrDefault("")
}
