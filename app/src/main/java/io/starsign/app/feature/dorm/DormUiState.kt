package io.starsign.app.feature.dorm

import android.graphics.Bitmap
import androidx.core.graphics.createBitmap
import androidx.core.graphics.set
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import io.starsign.app.data.dorm.DormInviteDto
import io.starsign.app.data.dorm.DormInvitePreviewResponse
import io.starsign.app.data.dorm.DormMeStateResponse
import io.starsign.app.data.dorm.DormMemberDto
import io.starsign.app.data.dorm.DormMemberLocalSyncStatus
import io.starsign.app.data.dorm.DormSyncReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
    data class ConfirmKickProposal(val dormId: String, val member: DormMemberDto) : DormDialogState
    data class ConfirmLeaveDorm(val dormId: String, val dormName: String) : DormDialogState
    data class PostLeaveSecurityTip(val removedCount: Int) : DormDialogState
    data class EditMaxMembers(val dormId: String, val currentCount: Int, val currentMax: Int) : DormDialogState
}

internal data class DormUiState(
    val isServerConfigured: Boolean = false,
    val isLoading: Boolean = false,
    val isActionBusy: Boolean = false,
    val myMemberId: String = "",
    val remoteState: DormMeStateResponse? = null,
    val syncReport: DormSyncReport? = null,
    val isLocalProfileDirty: Boolean = false,
    val isAccountMismatch: Boolean = false,
    val memberSyncStatuses: Map<String, DormMemberLocalSyncStatus> = emptyMap(),
    val lastErrorMessage: String? = null,
    val dialog: DormDialogState? = null
)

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
        createBitmap(sizePx, sizePx, Bitmap.Config.RGB_565).apply {
            for (x in 0 until sizePx) {
                for (y in 0 until sizePx) {
                    set(x, y, if (matrix[x, y]) 0x000000 else 0xFFFFFF)
                }
            }
        }
    }

internal fun formatRemainingCountdown(expiresAtMs: Long, nowMs: Long): String {
    val remainSec = ((expiresAtMs - nowMs) / 1000L).coerceAtLeast(0L)
    val min = remainSec / 60L
    val sec = remainSec % 60L
    return "%02d:%02d".format(min, sec)
}

internal fun formatDormTimestamp(tsMs: Long): String {
    if (tsMs <= 0L) return ""
    return SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(tsMs))
}
