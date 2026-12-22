/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.utilities

import android.content.Context
import android.content.pm.PackageInfo
import com.umeng.analytics.MobclickAgent
import com.umeng.commonsdk.UMConfigure
import org.aquamarine5.brainspark.chaoxingsignfaker.BuildConfig
import org.aquamarine5.brainspark.stackbricks.StackbricksVersionData
import java.security.MessageDigest

object UMengHelper {
    private const val API_KEY = "67d42c1c48ac1b4f87e7edae"
    private const val API_CHANNEL = BuildConfig.umengChannel

    private const val EVENT_TAG_ACCOUNT_LOGIN = "account_login"
    private const val EVENT_TAG_SIGN_LOCATION = "sign_location"
    private const val EVENT_TAG_SIGN_PASSWORD = "sign_password"
    private const val EVENT_TAG_SIGN_QR_CODE = "sign_qr_code"
    private const val EVENT_TAG_SIGN_GESTURE = "sign_gesture"
    private const val EVENT_TAG_SIGN_PHOTO = "sign_photo"
    private const val EVENT_TAG_SIGN_CLICK = "sign_click"
    private const val EVENT_TAG_ADD_OTHER_USER = "account_add_other_user"
    private const val EVENT_TAG_GOTO_SPONSOR_WECHAT = "sponsor_wechat_goto"
    private const val EVENT_TAG_ILLEGAL_CHANNEL = "illegal_channel"

    @Deprecated("")
    private const val EVENT_TAG_CAPTCHA_SUCCESS = "captcha_success"

    private const val EVENT_TAG_STACKBRICKS_CHECK_UPDATE = "stackbricks_check_update"
    private const val EVENT_TAG_STACKBRICKS_INSTALL_NEWEST = "stackbricks_install_newest"
    private const val EVENT_TAG_STACKBRICKS_INSTALL_TEST_CHANNEL =
        "stackbricks_install_test_channel"
    private const val EVENT_TAG_STACKBRICKS_CHECK_ON_LAUNCH_CHANGED =
        "stackbricks_check_on_launch_status_changed"
    private const val EVENT_TAG_STACKBRICKS_TEST_CHANNEL_CHANGED =
        "stackbricks_test_channel_status_changed"

    fun md5(str: String): String {
        return MessageDigest.getInstance("MD5").digest(str.toByteArray()).toHexString()
    }

    fun preInit(context: Context) {
        UMConfigure.preInit(context, API_KEY, API_CHANNEL)
    }

    fun init(context: Context) {
        UMConfigure.init(context, API_KEY, API_CHANNEL, UMConfigure.DEVICE_TYPE_PHONE, "")
    }

    private fun onEvent(context: Context, eventId: String, data: Map<String, Any>) {
        MobclickAgent.onEventObject(context, eventId, data)
    }

    fun onLoginEvent(context: Context) {
        MobclickAgent.onEvent(context, EVENT_TAG_ACCOUNT_LOGIN)
    }

    fun onIllegalChannelEvent(context: Context, applicationInfo: PackageInfo) {
        onEvent(
            context,
            EVENT_TAG_ILLEGAL_CHANNEL,
            mapOf(
                "name" to (applicationInfo.applicationInfo?.name ?: "Unknown"),
                "label" to context.packageManager.getApplicationLabel(applicationInfo.applicationInfo!!),
                "version" to (applicationInfo.versionName ?: "")
            )
        )
    }

    suspend fun onSignGestureEvent(
        context: Context,
        isOtherUser: Boolean = false
    ) {
        onEvent(
            context, EVENT_TAG_SIGN_GESTURE, mapOf(
                "is_other_user" to isOtherUser
            )
        )
        ChaoxingAnalyser.onGestureSignEvent(context)
        if (isOtherUser) ChaoxingAnalyser.onOtherUserSignEvent(context)
    }

    suspend fun onSignCodeEvent(
        context: Context,
        isOtherUser: Boolean = false
    ) {
        onEvent(
            context, EVENT_TAG_SIGN_PASSWORD, mapOf(
                "is_other_user" to isOtherUser
            )
        )
        ChaoxingAnalyser.onPasswordSignEvent(context)
        if (isOtherUser) ChaoxingAnalyser.onOtherUserSignEvent(context)
    }

    suspend fun onSignLocationEvent(
        context: Context,
        isOtherUser: Boolean = false
    ) {
        onEvent(
            context, EVENT_TAG_SIGN_LOCATION, mapOf(
                "is_other_user" to isOtherUser
            )
        )
        ChaoxingAnalyser.onLocationSignEvent(context)
        if (isOtherUser) ChaoxingAnalyser.onOtherUserSignEvent(context)
    }

    suspend fun onSignQRCodeEvent(
        context: Context,
        isOtherUser: Boolean = false
    ) {
        onEvent(context, EVENT_TAG_SIGN_QR_CODE, mapOf("is_other_user" to isOtherUser))
        ChaoxingAnalyser.onQRCodeSignEvent(context)
        if (isOtherUser) ChaoxingAnalyser.onOtherUserSignEvent(context)
    }

    suspend fun onSignClickEvent(
        context: Context,
        isOtherUser: Boolean = false
    ) {
        onEvent(context, EVENT_TAG_SIGN_CLICK, mapOf("is_other_user" to isOtherUser))
        ChaoxingAnalyser.onClickSignEvent(context)
        if (isOtherUser) ChaoxingAnalyser.onOtherUserSignEvent(context)
    }

    suspend fun onSignPhotoEvent(
        context: Context,
        isOtherUser: Boolean = false
    ) {
        onEvent(context, EVENT_TAG_SIGN_PHOTO, mapOf("is_other_user" to isOtherUser))
        ChaoxingAnalyser.onPhotoSignEvent(context)
        if (isOtherUser) ChaoxingAnalyser.onOtherUserSignEvent(context)
    }

    fun onAccountOtherUserAddEvent(context: Context) {
        MobclickAgent.onEvent(context, EVENT_TAG_ADD_OTHER_USER)
    }

    fun onGotoSponsorWechatEvent(context: Context) {
        MobclickAgent.onEvent(context, EVENT_TAG_GOTO_SPONSOR_WECHAT)
    }

    fun onStackbricksCheckUpdateEvent(context: Context) {
        MobclickAgent.onEvent(context, EVENT_TAG_STACKBRICKS_CHECK_UPDATE)
    }

    fun onStackbricksInstallNewestEvent(
        context: Context,
        versionData: StackbricksVersionData
    ) {
        onEvent(
            context,
            EVENT_TAG_STACKBRICKS_INSTALL_NEWEST,
            mapOf("version" to versionData.versionName)
        )
    }

    fun onStackbricksInstallTestChannelEvent(
        context: Context,
        versionData: StackbricksVersionData
    ) {
        onEvent(
            context,
            EVENT_TAG_STACKBRICKS_INSTALL_TEST_CHANNEL,
            mapOf("version" to versionData.versionName)
        )
    }

    fun onStackbricksCheckOnLaunchChangedEvent(
        context: Context,
        status: Boolean
    ) {
        onEvent(
            context,
            EVENT_TAG_STACKBRICKS_CHECK_ON_LAUNCH_CHANGED,
            mapOf("status" to status)
        )
    }

    fun onStackbricksTestChannelChangedEvent(
        context: Context,
        status: Boolean
    ) {
        onEvent(
            context,
            EVENT_TAG_STACKBRICKS_TEST_CHANNEL_CHANGED,
            mapOf("status" to status)
        )
    }
}