/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.signer

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.alibaba.fastjson2.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.Response
import io.starsign.app.api.ChaoxingCourseHelper
import io.starsign.app.api.ChaoxingFaceHelper
import io.starsign.app.api.ChaoxingHttpClient
import io.starsign.app.api.ChaoxingHttpRequester
import io.starsign.app.api.toOriginSignHost
import io.starsign.app.entity.ChaoxingCaptchaDataEntity
import io.starsign.app.entity.ChaoxingLocationSnapshot
import io.starsign.app.entity.ChaoxingSignActivityStatus
import io.starsign.app.logging.DiagnosticLevel
import io.starsign.app.logging.DiagnosticLogSanitizer
import io.starsign.app.logging.DiagnosticLogger
import io.starsign.app.signer.ChaoxingQRCodeSigner.QRCodeExpiredException
import io.starsign.app.utilities.ChaoxingDeviceCodeDuplicatedSignException
import io.starsign.app.utilities.ChaoxingFaceSignException
import io.starsign.app.utilities.ChaoxingParseDataException
import io.starsign.app.utilities.ChaoxingUserSessionOutdatedException
import io.starsign.app.utilities.checkResponseThrowException
import io.starsign.app.utilities.md5
import io.starsign.app.utilities.requirePredictable
import java.util.UUID
import kotlin.time.Duration.Companion.seconds


abstract class ChaoxingSigner(
    val client: ChaoxingHttpRequester,
    val activeId: Long,
    val classId: Int,
    val courseId: Long,
    val extContent: String,
    baseSignInfo: JSONObject? = null,
    val isOldSignVersion: Boolean = false,
    val chatId: Long? = null
) {
    companion object {
        val URL_PERSIGN =
            "https://mobilelearn.chaoxing.com/newsign/preSign".toHttpUrl()
        val URL_SIGN_INFO =
            "https://mobilelearn.chaoxing.com/v2/apis/active/getPPTActiveInfo".toHttpUrl()
        val URL_ANALYSIS =
            "https://mobilelearn.chaoxing.com/pptSign/analysis?vs=1&DB_STRATEGY=RANDOM".toHttpUrl()
        val URL_AFTER_ANALYSIS2 =
            "https://mobilelearn.chaoxing.com/pptSign/analysis2?DB_STRATEGY=RANDOM".toHttpUrl()
        val URL_PRESIGN_OLD =
            "https://mobilelearn.chaoxing.com/sign/preStuSign".toHttpUrl()
        val URL_SIGN_OLD =
            "https://mobilelearn.chaoxing.com/sign/stuSignajax".toHttpUrl()
        val URL_CAPTCHA_CONF =
            "https://captcha.chaoxing.com/captcha/get/conf?callback=cx_captcha_function".toHttpUrl()
        val URL_CAPTCHA_RESULT =
            "https://captcha.chaoxing.com/captcha/check/verification/result?callback=cx_captcha_function".toHttpUrl()
        val URL_CAPTCHA_IMAGE =
            "https://captcha.chaoxing.com/captcha/get/verification/image".toHttpUrl()
        val URL_SIGN_DETAIL =
            "https://mobilelearn.chaoxing.com/newsign/signDetail".toHttpUrl()
        val URL_SIGN =
            "https://mobilelearn.chaoxing.com/pptSign/stuSignajax?&clientip=&appType=15&ifTiJiao=1&vpProbability=-1&vpStrategy=".toHttpUrl()
        val URL_SIGN_NO_PARAMETER =
            "https://mobilelearn.chaoxing.com/pptSign/stuSignajax".toHttpUrl()
        private val SIGNED_STATUSES = setOf(1, 2, 3, 9)
        private const val HTTP_CODE_FORBIDDEN = 403
        private val PRIMARY_ATTEND_STATUS_PATTERN =
            """"primaryAttend"\s*:\s*\{[^{}]*?"status"\s*:\s*(\d+)""".toRegex()
        private val SIGN_STATUS_PATTERN = """signstatus\s*=\s*(\d+)""".toRegex()

        /**
         * 识别超星提交签到时返回的“账号身份/归属不允许参与本次签到”文案，
         * 这类错误仅针对当前账号且不可通过重试或绕过本地校验解决。
         */
        internal fun isNotEligibleSignResponse(result: String): Boolean {
            val trimmed = result.trim()
            return trimmed.contains("老师不能参与签到") ||
                trimmed.contains("教师不能参与签到") ||
                trimmed.contains("助教不能参与签到") ||
                trimmed.contains("不在该班级") ||
                trimmed.contains("不在班级") ||
                trimmed.contains("不是该班")
        }

        fun buildOldPreSignUrl(
            activeId: Long,
            chatId: Long?,
            puid: Int,
            classId: Int = 0,
            courseId: Long = 0L
        ): HttpUrl =
            URL_PRESIGN_OLD.newBuilder()
                .addQueryParameter("activeId", activeId.toString())
                .addQueryParameter("code", "")
                .addQueryParameter("uid", puid.toString())
                .addQueryParameter("courseId", courseId.toString())
                .addQueryParameter("classId", classId.toString())
                .addQueryParameter("general", "0")
                .addQueryParameter("chatId", (chatId ?: 0L).toString())
                .addQueryParameter("appType", "0")
                .addQueryParameter("tid", "null")
                .addQueryParameter("atype", "null")
                .addQueryParameter("sys", "0")
                .build()
    }

    private var storageSignInfo: JSONObject? = baseSignInfo
    protected val diagnosticTraceId: String = DiagnosticLogger.newTraceId("sign")
    protected val diagnosticSignSubCategory: String
        get() = when (this) {
            is ChaoxingLocationSigner -> "sign.location"
            is ChaoxingQRCodeSigner -> "sign.qrcode"
            is ChaoxingPhotoSigner -> "sign.photo"
            is ChaoxingGestureSigner -> "sign.gesture"
            is ChaoxingPasswordSigner -> "sign.password"
            else -> "sign.click"
        }

    protected fun diagnosticAccountLabel(): String {
        val role = if (client === ChaoxingHttpClient.instance) "self" else "other"
        return DiagnosticLogSanitizer.formatAccountSummary(
            role = role,
            rawName = client.name,
            phoneNumber = client.phoneNumber,
            puid = client.puid
        )
    }

    protected fun Request.Builder.postSignForm(): Request.Builder {
        val url = build().url
        val formBuilder = FormBody.Builder()
        url.queryParameterNames.forEach { name ->
            url.queryParameterValues(name).forEach { value ->
                formBuilder.add(name, value ?: "")
            }
        }
        return url(url.newBuilder().query(null).build())
            .header("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            .header("X-Requested-With", "XMLHttpRequest")
            .post(formBuilder.build())
    }

    protected fun getPreSignUrl(): HttpUrl = buildPreSignUrl()

    protected fun getOriginPreSignUrl(): HttpUrl = buildPreSignUrl().toOriginSignHost()

    fun getCaptchaReferer(): String = getOriginPreSignUrl().toString()

    private fun buildPreSignUrl(): HttpUrl = URL_PERSIGN.newBuilder()
        .addQueryParameter("courseId", courseId.toString())
        .addQueryParameter("classId", classId.toString())
        .addQueryParameter("activePrimaryId", activeId.toString())
        .addQueryParameter("general", "1")
        .addQueryParameter("sys", "1")
        .addQueryParameter("ls", "1")
        .addQueryParameter("appType", "15")
        .addQueryParameter("uid", client.puid.toString())
        .addQueryParameter("isTeacherViewOpen", "0")
        .build()

    protected fun buildOldSignUrlBuilder(): HttpUrl.Builder = URL_SIGN_OLD.newBuilder()
        .addQueryParameter("activeId", activeId.toString())
        .addQueryParameter("uid", client.puid.toString())
        .addQueryParameter("clientip", "")
        .apply {
            if (courseId > 0L) addQueryParameter("courseId", courseId.toString())
            if (classId > 0) addQueryParameter("classId", classId.toString())
        }

    var signEnc2: String? = null
        protected set

    class SignExpiredException(throwable: Throwable? = null) :
        ChaoxingParseDataException("签到已截止", throwable)

    class SignAlreadyEndedException(throwable: Throwable? = null) :
        ChaoxingParseDataException("迟到或签到已结束", throwable)

    class SignActivityNoPermissionException(throwable: Throwable? = null) :
        ChaoxingParseDataException("此用户不在班级", throwable)

    /** 服务端明确拒绝该账号参与本次签到（如老师/助教或非本班身份），在连续队列中应直接跳过。 */
    class SignNotEligibleException(
        message: String,
        throwable: Throwable? = null,
        data: String? = null
    ) : ChaoxingParseDataException(message, throwable, data)

    class AlreadySignedException(throwable: Throwable? = null) :
        ChaoxingParseDataException("已经签到过了", throwable)

    class PredictedAlreadySignedException(throwable: Throwable? = null) :
        ChaoxingParseDataException("重复签到", throwable)

    class CaptchaTimeoutException(throwable: Throwable? = null) :
        ChaoxingParseDataException("获取验证码信息超时", throwable)

    class CaptchaException(throwable: Throwable? = null) :
        ChaoxingParseDataException("验证码获取失败", throwable)

    class CaptchaCheckException(message: String, throwable: Throwable? = null) :
        ChaoxingParseDataException("$message, 验证码校验失败", throwable)

    class WrongPositionException(
        distance: Float? = null,
        throwable: Throwable? = null,
        val isAlreadyDisabledRandomizedLocation: Boolean = false
    ) :
        ChaoxingParseDataException(
            "位置不在设置范围内${if (distance != null) "，距离签到点${distance}米" else ""}",
            throwable
        )

    protected open val notSignedPageMarkers: List<String> = emptyList()

    private fun extractIntStatus(response: String, pattern: Regex): Int? =
        pattern.find(response)?.groupValues?.getOrNull(1)?.toIntOrNull()

    open suspend fun checkAlreadySign(response: String): Boolean {
        val primaryStatus = extractIntStatus(response, PRIMARY_ATTEND_STATUS_PATTERN)
            ?: extractIntStatus(response, SIGN_STATUS_PATTERN)
        if (primaryStatus != null) {
            Log.d("ChaoxingSigner", "Primary sign status: $primaryStatus")
            return primaryStatus in SIGNED_STATUSES
        }
        if (notSignedPageMarkers.any { response.contains(it) }) {
            Log.d("ChaoxingSigner", "Matched not signed page marker")
        } else {
            Log.d("ChaoxingSigner", "No sign status found, treat as not signed")
        }
        return false
    }

    open suspend fun checkExpiredSign(response: String): Boolean {
        return response.contains("下次早点哦")
    }

    open suspend fun checkSignStatusThrowException(context: Context) {
        when (preSign(context)) {
            ChaoxingSignActivityStatus.EXPIRED -> throw SignExpiredException()
            ChaoxingSignActivityStatus.ALREADY_SIGNED -> throw PredictedAlreadySignedException()
            else -> {
                if (!isOldSignVersion && ChaoxingCourseHelper.checkClassValid(
                        client,
                        classId,
                        courseId
                    ) == false
                )
                    throw SignActivityNoPermissionException()
            }
        }
    }

    open suspend fun getSignInfo(): JSONObject = withContext(Dispatchers.IO) {
        storageSignInfo?.let { return@withContext it }
        if (isOldSignVersion) {
            return@withContext JSONObject().apply { storageSignInfo = this }
        }
        val startMs = System.currentTimeMillis()
        client.newCall(
            Request.Builder().get().url(
                URL_SIGN_INFO.newBuilder()
                    .addQueryParameter("activeId", activeId.toString())
                    .build()
            ).build()
        ).execute().use {
            it.checkResponseThrowException()
            val bodyStr = it.body.string()
            val dataObj = JSONObject.parseObject(bodyStr).getJSONObject("data")
                .apply {
                    storageSignInfo = this
                }
            DiagnosticLogger.logFetch(
                subCategory = "fetch.sign_info",
                message = "获取签到详情成功 (activeId=$activeId)",
                traceId = diagnosticTraceId,
                account = diagnosticAccountLabel(),
                fields = mapOf(
                    "signer" to diagnosticSignSubCategory,
                    "activeId" to activeId,
                    "courseId" to courseId,
                    "classId" to classId,
                    "ifNeedVCode" to dataObj.getInteger("ifNeedVCode"),
                    "openCheckFaceFlag" to dataObj.getInteger("openCheckFaceFlag"),
                    "ifopenAddress" to dataObj.getInteger("ifopenAddress"),
                    "ifphoto" to dataObj.getInteger("ifphoto"),
                    "otherId" to (dataObj.getString("otherId") ?: ""),
                    "costMs" to (System.currentTimeMillis() - startMs)
                )
            )
            return@withContext dataObj
        }
    }

    open suspend fun isCaptchaRequired(): Boolean {
        return getSignInfo().getInteger("ifNeedVCode") == 1
    }

    open suspend fun isFaceRequired(): Boolean {
        return getSignInfo().getInteger("openCheckFaceFlag") == 1
    }

    open suspend fun isPositionRequired(): Boolean {
        return getSignInfo().getInteger("ifopenAddress") == 1
    }

    open suspend fun preSign(context: Context): ChaoxingSignActivityStatus =
        withContext(Dispatchers.IO) {
            val response = requestPreSign()
            if (response.code == HTTP_CODE_FORBIDDEN) {
                response.close()
                if (!client.reLogin(context)) throw ChaoxingUserSessionOutdatedException()
                val retried = requestPreSign()
                if (retried.code == HTTP_CODE_FORBIDDEN) {
                    retried.close()
                    throw ChaoxingUserSessionOutdatedException()
                }
                handlePreSignResponse(retried)
            } else handlePreSignResponse(response)
        }

    private fun requestPreSign(): Response =
        if (isOldSignVersion)
            client.newCall(
                Request.Builder().get().url(
                    buildOldPreSignUrl(activeId, chatId, client.puid, classId, courseId)
                )
                    .build()
            ).execute()
        else
            client.newCall(
                Request.Builder().post(
                    FormBody.Builder().addEncoded("ext", extContent).build()
                ).url(
                    getPreSignUrl()
                ).build()
            ).execute()

    private suspend fun handlePreSignResponse(
        response: Response
    ): ChaoxingSignActivityStatus = response.use {
        it.checkResponseThrowException()
        val body = it.body.string()
        if (it.code == 302 || body.contains("校验失败，未查询到活动数据")) {
            DiagnosticLogger.logSign(
                subCategory = diagnosticSignSubCategory,
                message = "preSign 判定无活动权限 (activeId=$activeId, code=${it.code})",
                level = DiagnosticLevel.WARN,
                traceId = diagnosticTraceId,
                account = diagnosticAccountLabel(),
                fields = mapOf(
                    "stage" to "preSign",
                    "activeId" to activeId,
                    "courseId" to courseId,
                    "classId" to classId,
                    "isOldSignVersion" to isOldSignVersion
                )
            )
            throw SignActivityNoPermissionException()
        }
        if (!isOldSignVersion) postAnalysis()
        val status = if (checkExpiredSign(body)) {
            ChaoxingSignActivityStatus.EXPIRED
        } else if (checkAlreadySign(body)) {
            ChaoxingSignActivityStatus.ALREADY_SIGNED
        } else {
            ChaoxingSignActivityStatus.READY_TO_SIGN
        }
        DiagnosticLogger.logSign(
            subCategory = diagnosticSignSubCategory,
            message = "preSign 完成 -> ${status.name} (activeId=$activeId)",
            traceId = diagnosticTraceId,
            account = diagnosticAccountLabel(),
            fields = mapOf(
                "stage" to "preSign",
                "status" to status.name,
                "activeId" to activeId,
                "courseId" to courseId,
                "classId" to classId,
                "isOldSignVersion" to isOldSignVersion
            )
        )
        return@use status
    }

    open suspend fun postAnalysis() = withContext(Dispatchers.IO) {
        client.newCall(
            Request.Builder().get().url(
                URL_ANALYSIS.newBuilder()
                    .addQueryParameter("aid", activeId.toString()).build()
            ).build()
        ).execute().use {
            it.checkResponseThrowException()
            val body = it.body.string()
            val code = """code='\+'([a-f0-9]+)'""".toRegex()
                .find(body)?.groupValues?.get(1)
            requirePredictable(code != null) { "无法解析签到分析数据" }
            postAfterAnalysis(code)
        }
    }

    open suspend fun postAfterAnalysis(code: String) = withContext(Dispatchers.IO) {
        client.newCall(
            Request.Builder().get().url(
                URL_AFTER_ANALYSIS2.newBuilder()
                    .addQueryParameter("code", code)
                    .build()
            ).build()
        ).execute().close()
    }


    private fun HttpUrl.Builder.addLocationDataParameter(
        position: ChaoxingLocationSnapshot,
        parameterName: String,
        isMockData: Boolean
    ): HttpUrl.Builder {
        val locationJson = JSONObject().fluentPut("result", 1)
        if (isMockData) {
            locationJson
                .fluentPut("latitude", position.latitude)
                .fluentPut("longitude", position.longitude)
                .fluentPut(
                    "mockData",
                    JSONObject()
                        .fluentPut("strategy", 0)
                        .fluentPut("probability", -1)
                )
                .fluentPut("address", position.address)
        } else {
            locationJson
                .fluentPut("address", position.address)
                .fluentPut("longitude", position.longitude)
                .fluentPut("latitude", position.latitude)
        }
        addQueryParameter(parameterName, locationJson.toString())
        return this
    }

    protected open fun HttpUrl.Builder.addLocationParameter(
        position: ChaoxingLocationSnapshot?,
        isMockData: Boolean
    ): HttpUrl.Builder {
        return addLocationDataParameter(position ?: return this, "location", isMockData)
    }

    protected open fun HttpUrl.Builder.addLocationResultParameter(
        position: ChaoxingLocationSnapshot?
    ): HttpUrl.Builder {
        return addLocationDataParameter(position ?: return this, "locationResult", true)
    }

    protected open fun HttpUrl.Builder.addCourseIdParameter(): HttpUrl.Builder {
        addQueryParameter("courseId", courseId.toString())
        return this
    }

    protected open fun HttpUrl.Builder.addEnc2Parameter(enc2: String?): HttpUrl.Builder {
        if (enc2 == null) return this
        addQueryParameter("enc2", enc2)
        return this
    }

    protected open fun HttpUrl.Builder.addValidateQueryParameter(
        captchaValidate: String?
    ): HttpUrl.Builder {
        if (captchaValidate == null) return this
        addQueryParameter("validate", captchaValidate)
        return this
    }

    protected open suspend fun HttpUrl.Builder.addFaceRecognitionParameter(
        faceImageObjectId: String?,
        context: Context,
        isCourseIdParameterAdded: Boolean = false
    ): HttpUrl.Builder {
        if (faceImageObjectId == null) return this
        addQueryParameter("currentFaceId", faceImageObjectId)
        addQueryParameter("ifCFP", "0")
        if (!isCourseIdParameterAdded) addCourseIdParameter()
        val (faceEnc, faceCode) = ChaoxingFaceHelper.checkFaceResultAndGetEnc(
            (client as? ChaoxingHttpClient) ?: client.toChaoxingHttpClient(context),
            faceImageObjectId,
            activeId,
            getOriginPreSignUrl().toString()
        )
        addQueryParameter("faceEnc", faceEnc)
        addQueryParameter("faceCode", faceCode.orEmpty())
        addQueryParameter("faceFailConfirmed", "0")
        return this
    }

    protected open fun Response.checkSignResult(position: ChaoxingLocationSnapshot? = null): Boolean {
        val result = body.string()
        val isNeedCaptcha = result == "validate" || result.startsWith("validate_")
        val isSuccess = result == "success"
        DiagnosticLogger.logSign(
            subCategory = diagnosticSignSubCategory,
            message = "提交签到响应: ${result.take(120)} (activeId=$activeId)",
            level = if (isSuccess || isNeedCaptcha) DiagnosticLevel.INFO else DiagnosticLevel.WARN,
            traceId = diagnosticTraceId,
            account = diagnosticAccountLabel(),
            fields = buildMap {
                put("stage", "submit")
                put("activeId", activeId)
                put("courseId", courseId)
                put("classId", classId)
                put("isOldSignVersion", isOldSignVersion)
                put("rawResult", result.take(512))
                put("httpCode", code)
                if (position != null) {
                    put("hasPosition", true)
                    put("isRandomizationTightened", position.isRandomizationTightened)
                }
            }
        )
        if (result.startsWith("[face]"))
            throw ChaoxingFaceSignException(result.removePrefix("[face]"))
        if (result == "success2")
            throw SignAlreadyEndedException()
        if (result == "fail-need-qrcode")
            throw ChaoxingParseDataException(
                "签到失败：服务端要求提交二维码参数（enc），请重新扫描老师展示的二维码",
                data = result
            )
        if (result == "签到失败，请重新扫描。")
            throw QRCodeExpiredException()
        if (result.startsWith("checkFace_")) {
            signEnc2 = result.removePrefix("checkFace_").ifBlank { null }
            throw ChaoxingParseDataException(result, data = result)
        }
        if (result.startsWith("errorLocation")) {
            throw WrongPositionException(
                result.split("_").getOrNull(1)?.toFloatOrNull(),
                isAlreadyDisabledRandomizedLocation = position?.isRandomizationTightened == true
            )
        }
        if (result == "您已签到过了") {
            throw AlreadySignedException()
        }
        if (result.contains("同一设备不允许重复签到")) {
            throw ChaoxingDeviceCodeDuplicatedSignException()
        }
        if (result == "validate" || result.startsWith("validate_")) {
            signEnc2 = result.removePrefix("validate_").takeIf { it != result }?.ifBlank { null }
            return true
        }
        if (result.startsWith("faceFail_")) {
            val failCode = result.removePrefix("faceFail_").toIntOrNull()
                ?: throw ChaoxingFaceSignException(getFaceFailReason(null))
            return retrySignWithFaceFailConfirmed(request, failCode, position)
        }
        if (isNotEligibleSignResponse(result)) {
            throw SignNotEligibleException(result.trim(), data = result)
        }
        if (result != "success") {
            throw ChaoxingParseDataException(result, data = result)
        } else {
            return false
        }
    }

    private fun retrySignWithFaceFailConfirmed(
        originalRequest: Request,
        failCode: Int,
        position: ChaoxingLocationSnapshot?
    ): Boolean {
        val original = originalRequest.body as? FormBody
            ?: throw ChaoxingFaceSignException(getFaceFailReason(failCode))
        var isRetried = false
        val bodyBuilder = FormBody.Builder()
        for (index in 0 until original.size) {
            val name = original.name(index)
            if (name == "faceFailCode") isRetried = true
            if (name != "faceFailCode" && name != "faceFailConfirmed") {
                bodyBuilder.add(name, original.value(index))
            }
        }
        if (isRetried) throw ChaoxingFaceSignException(getFaceFailReason(failCode))
        bodyBuilder.add("faceFailCode", failCode.toString())
        bodyBuilder.add("faceFailConfirmed", "1")
        return client.newCall(
            originalRequest.newBuilder().post(bodyBuilder.build()).build()
        ).execute().use {
            it.checkResponseThrowException()
            it.checkSignResult(position)
        }
    }

    private fun getFaceFailReason(code: Int?): String = when (code) {
        2 -> "活体检测失败"
        else -> "未通过人脸校验"
    }

    open fun getCaptchaId(): String = "Qt9FIw9o4pwRjOyqM6yizZBh682qN2TU"

    open suspend fun checkCaptchaResult(
        xPosition: Float,
        dataEntity: ChaoxingCaptchaDataEntity
    ): String? = withContext(Dispatchers.IO) {
        client.newCall(
            Request.Builder().get().url(
                URL_CAPTCHA_RESULT.newBuilder()
                    .addQueryParameter("captchaId", dataEntity.captchaId)
                    .addQueryParameter("type", dataEntity.type)
                    .addQueryParameter("token", dataEntity.token)
                    .addQueryParameter("textClickArr", "[{\"x\":${xPosition.toInt()}}]")
                    .addQueryParameter("coordinate", "[]")
                    .addQueryParameter("runEnv", "10")
                    .addQueryParameter("version", dataEntity.version)
                    .addQueryParameter("t", "a")
                    .addQueryParameter("iv", dataEntity.iv)
                    .addQueryParameter("_", System.currentTimeMillis().toString())
                    .build()
            ).header(
                "Referer", getOriginPreSignUrl().toString()
            ).build()
        ).execute().use {
            it.checkResponseThrowException()
            val jsonResult = JSONObject.parseObject(
                it.body.string().replace("cx_captcha_function(", "").replace(")", "")
            )
            if (jsonResult.getInteger("error") == 1) {
                throw CaptchaCheckException(jsonResult.getString("msg"))
            }
            if (jsonResult.getBoolean("result")) {
                return@use JSONObject.parseObject(
                    jsonResult.getString("extraData").replace("\\\"", "\"")
                ).getString("validate")
            } else {
                return@use null
            }
        }
    }

    open suspend fun getCaptchaConf(): Long = withContext(Dispatchers.IO) {
        client.newCall(
            Request.Builder().get().url(
                URL_CAPTCHA_CONF.newBuilder()
                    .addQueryParameter("captchaId", getCaptchaId())
                    .addQueryParameter("_", System.currentTimeMillis().toString()).build()
            ).header(
                "Referer", getOriginPreSignUrl().toString()
            ).build()
        ).execute().use {
            it.checkResponseThrowException()
            return@use JSONObject.parseObject(
                it.body.string().replace("cx_captcha_function(", "").replace(")", "")
            ).getLong("t")
        }
    }

    @Suppress("Deprecation")
    @Deprecated("Use getCaptchaImageV2 instead", ReplaceWith("getCaptchaImageV2()"))
    open suspend fun getCaptchaImage(
        context: Context,
        onSuccess: (ChaoxingCaptchaDataEntity) -> Unit
    ) {
        getCaptchaData(context) {
            client.newCall(
                Request.Builder().get().url(it).header(
                    "Referer", getOriginPreSignUrl().toString()
                ).build()
            ).execute().use { response ->
                val jsonResult = JSONObject.parseObject(
                    response.body.string().replace("cx_captcha_function(", "").replace(")", "")
                )
                val params = it.toHttpUrl()
                onSuccess(
                    ChaoxingCaptchaDataEntity(
                        params.queryParameter("captchaId") ?: getCaptchaId(),
                        "slide",
                        "1.1.20",
                        jsonResult.getString("token"),
                        params.queryParameter("captchaKey") ?: throw CaptchaException(),
                        params.queryParameter("iv") ?: throw CaptchaException(),
                        jsonResult.getJSONObject("imageVerificationVo").getString("shadeImage")
                            ?: throw CaptchaException(),
                        jsonResult.getJSONObject("imageVerificationVo").getString("cutoutImage")
                            ?: throw CaptchaException()
                    )
                )
            }
        }
    }

    @Deprecated("Use getCaptchaImageV2 instead", ReplaceWith("getCaptchaImageV2()"))
    @SuppressLint("SetJavaScriptEnabled")
    open suspend fun getCaptchaData(
        context: Context,
        onSuccess: (String) -> Unit
    ) {
        getCaptchaConf()
        var webview: WebView? = WebView(context).apply {
            settings.javaScriptEnabled = true
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            removeAllCookies(null)
            client.okHttpClient.cookieJar.loadForRequest("https://chaoxing.com/get_cookies".toHttpUrl())
                .forEach {
                    setCookie(
                        "chaoxing.com",
                        "${it.name}=${it.value}; Path=/; Domain=chaoxing.com;"
                    )
                }
            flush()
        }

        coroutineScope {
            val job =
                launch {
                    webview?.webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): WebResourceResponse? {
                            if (request?.url?.toString()
                                    ?.contains("captcha.chaoxing.com/captcha/get/verification/image") == true
                            ) {
                                Log.d("ChaoxingSigner", "Captcha URL: ${request.url}")
                                onSuccess(request.url?.toString()!!)
                                cancel()
                                return null
                            }
                            return super.shouldInterceptRequest(view, request)
                        }
                    }
                    webview?.loadUrl(getOriginPreSignUrl().toString())
                }
            job.invokeOnCompletion {
                if (job.isCancelled)
                    webview?.destroy()
                webview = null
            }
            delay(10.seconds)
            if (job.isActive) {
                job.cancel()
                webview?.destroy()
                webview = null
                throw CaptchaTimeoutException()
            }
        }
    }

    open suspend fun getCaptchaImageV2(): ChaoxingCaptchaDataEntity = withContext(Dispatchers.IO) {
        val t = getCaptchaConf()
        val type = "slide"
        val captchaKey = md5("$t${UUID.randomUUID()}")
        val iv =
            md5("${getCaptchaId()}$type${System.currentTimeMillis()}${UUID.randomUUID()}")
        val token = md5("$t${getCaptchaId()}$type$captchaKey") + ":${t + 300000L}"
        client.newCall(
            Request.Builder().get().url(
                URL_CAPTCHA_IMAGE.newBuilder()
                    .addQueryParameter("callback", "cx_captcha_function")
                    .addQueryParameter("captchaId", getCaptchaId())
                    .addQueryParameter("type", "slide")
                    .addQueryParameter("version", "1.1.20")
                    .addQueryParameter("captchaKey", captchaKey)
                    .addQueryParameter("token", token)
                    .addQueryParameter(
                        "referer", getOriginPreSignUrl().toString()
                    )
                    .addQueryParameter("iv", iv)
                    .addQueryParameter("_", System.currentTimeMillis().toString())
                    .build()
            ).header(
                "Referer", getOriginPreSignUrl().toString()
            ).build()
        ).execute().use {
            it.checkResponseThrowException()
            val jsonResult = JSONObject.parseObject(
                it.body.string().replace("cx_captcha_function(", "").replace(")", "")
            )

            return@use ChaoxingCaptchaDataEntity(
                getCaptchaId(),
                "slide",
                "1.1.20",
                jsonResult.getString("token"),
                captchaKey,
                iv,
                jsonResult.getJSONObject("imageVerificationVo").getString("shadeImage")
                    ?: throw CaptchaException(),
                jsonResult.getJSONObject("imageVerificationVo").getString("cutoutImage")
                    ?: throw CaptchaException()
            )
        }
    }
}
