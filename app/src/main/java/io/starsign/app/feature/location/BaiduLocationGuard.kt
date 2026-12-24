/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.feature.location

import kotlin.math.abs

/**
 * 百度定位 SDK 表示定位成功的 locType 集合：
 * 61 = GPS 定位，65 = 定位缓存，66 = 离线定位，161 = 网络定位。
 */
internal val VALID_BAIDU_LOC_TYPES: Set<Int> = setOf(61, 65, 66, 161)

private const val INVALID_ORIGIN_EPSILON = 1e-6
private const val REVERSE_GEOCODE_MATCH_TOLERANCE_DEG = 1e-3
private const val REVERSE_GEOCODE_SINGLE_FALLBACK_TOLERANCE_DEG = 5e-3
private const val DISTANCE_TIE_EPSILON = 1e-12
private const val MAX_TRACKED_REVERSE_GEOCODE_REQUESTS = 32

internal const val LOCATION_ADDRESS_LOADING = "加载中..."
internal const val LOCATION_ADDRESS_UNSPECIFIED = "未指定"

internal enum class LocationSubmitRejection {
    /** 尚未选点或坐标本身非法。 */
    NO_SELECTED_POSITION,

    /** 反地理编码尚在进行中或地址仍处于加载占位态。 */
    RESOLVING_ADDRESS,

    /** 地址为空或仍为未指定占位态。 */
    INVALID_ADDRESS
}

/**
 * 校验当前选点是否允许提交（签到或保存收藏），防止在反地理编码未完成时误提交 `"加载中..."`、`"未指定"` 或旧点地址。
 */
internal fun validateLocationSubmission(
    hasSelectedPosition: Boolean,
    latitude: Double,
    longitude: Double,
    address: String,
    isReverseGeoCoding: Boolean
): LocationSubmitRejection? = when {
    !hasSelectedPosition || !isValidMapCoordinate(latitude, longitude) ->
        LocationSubmitRejection.NO_SELECTED_POSITION

    isReverseGeoCoding || address == LOCATION_ADDRESS_LOADING ->
        LocationSubmitRejection.RESOLVING_ADDRESS

    address.isBlank() || address == LOCATION_ADDRESS_UNSPECIFIED ->
        LocationSubmitRejection.INVALID_ADDRESS

    else -> null
}

/**
 * 校验经纬度是否合法：排除 NaN/Infinity、越界坐标、百度定位失败哨兵值 [Double.MIN_VALUE] 与未初始化的 (0, 0)。
 */
internal fun isValidMapCoordinate(latitude: Double, longitude: Double): Boolean {
    if (!latitude.isFinite() || !longitude.isFinite()) return false
    if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return false
    if (latitude == Double.MIN_VALUE || longitude == Double.MIN_VALUE) return false
    if (abs(latitude) < INVALID_ORIGIN_EPSILON && abs(longitude) < INVALID_ORIGIN_EPSILON) {
        return false
    }
    return true
}

/**
 * 校验百度定位回调结果是否可用。
 */
internal fun isValidBaiduLocation(
    locType: Int,
    latitude: Double,
    longitude: Double
): Boolean = locType in VALID_BAIDU_LOC_TYPES && isValidMapCoordinate(latitude, longitude)

internal enum class ReverseGeoCodeDecision {
    /** 回调命中当前最新请求且解析成功，应更新 UI 地址。 */
    APPLY,

    /** 回调命中当前最新请求但解析失败，应通知 UI 恢复加载态。 */
    FAIL,

    /** 回调属于已过期或被取消的旧请求，应丢弃。 */
    IGNORE
}

/**
 * 反地理编码请求序号守卫：
 * 防止快速连续选点或切换至自带地址收藏点后，迟到的旧反地理编码回调覆盖最新坐标对应的地址文案。
 */
internal class ReverseGeoCodeRequestGuard {
    private data class PendingRequest(
        val sequence: Long,
        val latitude: Double,
        val longitude: Double
    )

    private var nextSequence = 0L
    private var activeSequence: Long? = null
    private val inFlightRequests = ArrayDeque<PendingRequest>()

    @Synchronized
    fun beginRequest(latitude: Double, longitude: Double): Long {
        val sequence = ++nextSequence
        activeSequence = sequence
        inFlightRequests.addLast(PendingRequest(sequence, latitude, longitude))
        while (inFlightRequests.size > MAX_TRACKED_REVERSE_GEOCODE_REQUESTS) {
            inFlightRequests.removeFirst()
        }
        return sequence
    }

    @Synchronized
    fun invalidatePending() {
        ++nextSequence
        activeSequence = null
    }

    @Synchronized
    fun onCallbackReceived(
        isSuccess: Boolean,
        resultLatitude: Double?,
        resultLongitude: Double?
    ): ReverseGeoCodeDecision {
        val matched = removeMatchingRequest(resultLatitude, resultLongitude)
            ?: return ReverseGeoCodeDecision.IGNORE
        if (matched.sequence != activeSequence) {
            return ReverseGeoCodeDecision.IGNORE
        }
        activeSequence = null
        return if (isSuccess) ReverseGeoCodeDecision.APPLY else ReverseGeoCodeDecision.FAIL
    }

    private fun removeMatchingRequest(
        resultLatitude: Double?,
        resultLongitude: Double?
    ): PendingRequest? {
        if (inFlightRequests.isEmpty()) return null
        if (resultLatitude != null && resultLongitude != null &&
            resultLatitude.isFinite() && resultLongitude.isFinite()
        ) {
            // 1. 容差内取坐标距离最近的在途请求（距离相同时优先最新请求），避免近距离微调乱序返回错配旧请求
            var bestIndex = -1
            var bestDistanceSq = Double.POSITIVE_INFINITY
            for (index in inFlightRequests.indices) {
                val pending = inFlightRequests[index]
                val dLat = abs(pending.latitude - resultLatitude)
                val dLng = abs(pending.longitude - resultLongitude)
                if (dLat <= REVERSE_GEOCODE_MATCH_TOLERANCE_DEG &&
                    dLng <= REVERSE_GEOCODE_MATCH_TOLERANCE_DEG
                ) {
                    val distanceSq = dLat * dLat + dLng * dLng
                    val isCloser = distanceSq < bestDistanceSq - DISTANCE_TIE_EPSILON
                    val isTieButNewer = abs(distanceSq - bestDistanceSq) <= DISTANCE_TIE_EPSILON &&
                        (bestIndex < 0 || pending.sequence > inFlightRequests[bestIndex].sequence)
                    if (isCloser || isTieButNewer) {
                        bestIndex = index
                        bestDistanceSq = distanceSq
                    }
                }
            }
            if (bestIndex >= 0) {
                return inFlightRequests.removeAt(bestIndex)
            }
            // 2. 仅剩单条激活请求且在有界兜底容差内时，兼容 SDK 对坐标吸附到邻近道路/POI 的偏移
            if (inFlightRequests.size == 1 && inFlightRequests.first().sequence == activeSequence) {
                val active = inFlightRequests.first()
                val isWithinFallback =
                    abs(active.latitude - resultLatitude) <= REVERSE_GEOCODE_SINGLE_FALLBACK_TOLERANCE_DEG &&
                        abs(active.longitude - resultLongitude) <= REVERSE_GEOCODE_SINGLE_FALLBACK_TOLERANCE_DEG
                return if (isWithinFallback) inFlightRequests.removeFirst() else null
            }
            // 3. 否则仅移除最旧的非激活请求；若已无非激活请求则保留激活请求并丢弃远距离异常/迟到回调
            val staleIndex = inFlightRequests.indexOfFirst { it.sequence != activeSequence }
            return if (staleIndex >= 0) {
                inFlightRequests.removeAt(staleIndex)
            } else {
                null
            }
        }
        return inFlightRequests.removeFirst()
    }
}
