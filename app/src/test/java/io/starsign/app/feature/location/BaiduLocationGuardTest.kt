/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.feature.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BaiduLocationGuardTest {
    @Test
    fun validatesBaiduLocTypesAndCoordinates() {
        assertTrue(isValidBaiduLocation(61, 34.2305, 108.9531))
        assertTrue(isValidBaiduLocation(65, 34.2305, 108.9531))
        assertTrue(isValidBaiduLocation(66, 34.2305, 108.9531))
        assertTrue(isValidBaiduLocation(161, 34.2305, 108.9531))

        // 百度常见错误码（如 62 扫描失败、63 网络异常、167 权限错误、505 鉴权失败）均应拦截
        assertFalse(isValidBaiduLocation(62, 34.2305, 108.9531))
        assertFalse(isValidBaiduLocation(63, 34.2305, 108.9531))
        assertFalse(isValidBaiduLocation(167, 34.2305, 108.9531))
        assertFalse(isValidBaiduLocation(505, 34.2305, 108.9531))

        // 无效哨兵坐标、原点 (0,0)、NaN 与越界坐标均应拦截
        assertFalse(isValidBaiduLocation(161, Double.MIN_VALUE, Double.MIN_VALUE))
        assertFalse(isValidBaiduLocation(161, 0.0, 0.0))
        assertFalse(isValidBaiduLocation(161, Double.NaN, 108.9531))
        assertFalse(isValidBaiduLocation(161, 91.0, 108.9531))
        assertFalse(isValidBaiduLocation(161, 34.2305, 181.0))
    }

    @Test
    fun staleReverseGeoCodeIsIgnoredAfterSelectingFavoriteWithKnownAddress() {
        val guard = ReverseGeoCodeRequestGuard()
        guard.beginRequest(34.1000, 108.1000)
        // 用户紧接着点击自带地址的收藏点，使前序反地理编码失效
        guard.invalidatePending()

        assertEquals(
            ReverseGeoCodeDecision.IGNORE,
            guard.onCallbackReceived(isSuccess = true, resultLatitude = 34.1000, resultLongitude = 108.1000)
        )
    }

    @Test
    fun outOfOrderReverseGeoCodeOnlyAppliesLatestSelection() {
        val guard = ReverseGeoCodeRequestGuard()
        // 连续点击点 A 与点 B
        guard.beginRequest(34.1000, 108.1000)
        guard.beginRequest(34.2000, 108.2000)

        // B 先返回 -> 应用；A 后返回 -> 忽略
        assertEquals(
            ReverseGeoCodeDecision.APPLY,
            guard.onCallbackReceived(isSuccess = true, resultLatitude = 34.2000, resultLongitude = 108.2000)
        )
        assertEquals(
            ReverseGeoCodeDecision.IGNORE,
            guard.onCallbackReceived(isSuccess = true, resultLatitude = 34.1000, resultLongitude = 108.1000)
        )
    }

    @Test
    fun earlierReverseGeoCodeArrivingFirstDoesNotBlockLatestSelection() {
        val guard = ReverseGeoCodeRequestGuard()
        guard.beginRequest(34.1000, 108.1000)
        guard.beginRequest(34.2000, 108.2000)

        // A 先返回（旧请求）-> 忽略；B 后返回 -> 应用
        assertEquals(
            ReverseGeoCodeDecision.IGNORE,
            guard.onCallbackReceived(isSuccess = true, resultLatitude = 34.1000, resultLongitude = 108.1000)
        )
        assertEquals(
            ReverseGeoCodeDecision.APPLY,
            guard.onCallbackReceived(isSuccess = true, resultLatitude = 34.2000, resultLongitude = 108.2000)
        )
    }

    @Test
    fun reverseGeoCodeFailureNotifiesOnlyForActiveRequest() {
        val guard = ReverseGeoCodeRequestGuard()
        guard.beginRequest(34.1000, 108.1000)
        guard.beginRequest(34.2000, 108.2000)

        // 旧请求失败（即使无坐标）不误触发新请求的失败回调
        assertEquals(
            ReverseGeoCodeDecision.IGNORE,
            guard.onCallbackReceived(isSuccess = false, resultLatitude = null, resultLongitude = null)
        )
        // 最新请求失败 -> 通知 UI 退出“加载中...”
        assertEquals(
            ReverseGeoCodeDecision.FAIL,
            guard.onCallbackReceived(isSuccess = false, resultLatitude = null, resultLongitude = null)
        )
    }
}
