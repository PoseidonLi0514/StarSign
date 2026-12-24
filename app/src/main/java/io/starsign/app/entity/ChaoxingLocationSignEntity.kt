/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.entity

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import java.math.BigDecimal
import java.util.Locale
import kotlin.random.Random

@Immutable
data class ChaoxingLocationSnapshot(
    val latitude: Double,
    val longitude: Double,
    val latitudeText: String,
    val longitudeText: String,
    val address: String,
    val isRandomizationTightened: Boolean = false
)

class ChaoxingLocationTighteningTracker {
    private var trackedLocation: ChaoxingLocationSignEntity? = null
    private val tightenedAccountKeys = mutableSetOf<String>()
    private var isAnySuccessForLocation = false

    @Synchronized
    fun isTightened(accountKey: String, location: ChaoxingLocationSignEntity): Boolean {
        syncLocation(location)
        return accountKey in tightenedAccountKeys
    }

    @Synchronized
    fun markTightened(accountKey: String, location: ChaoxingLocationSignEntity) {
        syncLocation(location)
        tightenedAccountKeys.add(accountKey)
    }

    @Synchronized
    fun markSucceeded(location: ChaoxingLocationSignEntity) {
        syncLocation(location)
        isAnySuccessForLocation = true
    }

    @Synchronized
    fun isLocationConfirmedValid(location: ChaoxingLocationSignEntity): Boolean {
        syncLocation(location)
        return isAnySuccessForLocation
    }

    /**
     * 判断当前已追踪的选点是否已有至少一次签到成功确认有效。
     */
    @Synchronized
    fun isCurrentLocationConfirmedValid(): Boolean =
        trackedLocation != null && isAnySuccessForLocation

    @Synchronized
    fun createSnapshot(
        accountKey: String,
        location: ChaoxingLocationSignEntity
    ): ChaoxingLocationSnapshot {
        return location.createSnapshot(isTightened(accountKey, location))
    }

    private fun syncLocation(location: ChaoxingLocationSignEntity) {
        if (trackedLocation != location) {
            trackedLocation = location
            tightenedAccountKeys.clear()
            isAnySuccessForLocation = false
        }
    }
}

@Immutable
@Serializable
data class ChaoxingLocationSignEntity(
    val latitude: Double,
    val longitude: Double,
    val address: String
) {
    companion object {
        private const val DEFAULT_RANDOM_RANGE = 0.00005
        private const val TIGHTENED_RANDOM_RANGE = 0.00001
    }

    fun createSnapshot(isTightened: Boolean = false): ChaoxingLocationSnapshot {
        val randomRange = if (isTightened) TIGHTENED_RANDOM_RANGE else DEFAULT_RANDOM_RANGE
        val roundedLatitude = "%.6f".format(
            Locale.US,
            latitude + Random.nextDouble(-randomRange, randomRange)
        ).toDouble()
        val roundedLongitude = "%.6f".format(
            Locale.US,
            longitude + Random.nextDouble(-randomRange, randomRange)
        ).toDouble()
        return ChaoxingLocationSnapshot(
            latitude = roundedLatitude,
            longitude = roundedLongitude,
            latitudeText = BigDecimal.valueOf(roundedLatitude).toPlainString(),
            longitudeText = BigDecimal.valueOf(roundedLongitude).toPlainString(),
            address = address,
            isRandomizationTightened = isTightened
        )
    }
}
