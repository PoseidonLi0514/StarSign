/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.data.location

import androidx.datastore.core.DataStore
import kotlinx.coroutines.flow.first
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingLocation
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingSignFakerDataStore
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingLocationSignEntity
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.sameCoordinatesAs
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.toChaoxingLocation
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.toChaoxingLocationSignEntity

data class FavoriteLocationSnapshot(
    val favoriteLocations: List<ChaoxingLocation>,
    val dontSaveNearbyPositions: List<ChaoxingLocation>
)

/**
 * 统一封装收藏位置、忽略附近提示位置以及按班级记忆签到位置的 Proto DataStore 读写。
 */
class LocationRepository(
    private val store: DataStore<ChaoxingSignFakerDataStore>
) {
    suspend fun readFavoriteLocations(): List<ChaoxingLocation> {
        return store.data.first().locationsList
    }

    suspend fun readFavoriteAndMutedLocations(): FavoriteLocationSnapshot {
        val data = store.data.first()
        return FavoriteLocationSnapshot(
            favoriteLocations = data.locationsList,
            dontSaveNearbyPositions = data.dontSaveNearbyPositionList
        )
    }

    suspend fun addFavoriteLocation(location: ChaoxingLocation): List<ChaoxingLocation> {
        val updated = store.updateData { current ->
            val existingIndex = current.locationsList.indexOfFirst { it.sameCoordinatesAs(location) }
            if (existingIndex >= 0) {
                current.toBuilder().setLocations(existingIndex, location).build()
            } else {
                current.toBuilder().addLocations(location).build()
            }
        }
        return updated.locationsList
    }

    suspend fun updateFavoriteLocation(
        target: ChaoxingLocation,
        newLabel: String,
        newAddress: String
    ): ChaoxingLocation? {
        val updatedLocation = target.toBuilder()
            .setLabel(newLabel)
            .setAddress(newAddress)
            .build()
        var isUpdated = false
        store.updateData { current ->
            isUpdated = false
            val index = current.locationsList.indexOfFirst { it.sameCoordinatesAs(target) }
            if (index >= 0) {
                isUpdated = true
                current.toBuilder().setLocations(index, updatedLocation).build()
            } else {
                current
            }
        }
        return if (isUpdated) updatedLocation else null
    }

    suspend fun removeFavoriteLocation(target: ChaoxingLocation): Boolean {
        var isRemoved = false
        store.updateData { current ->
            isRemoved = false
            val remaining = current.locationsList.filterNot { it.sameCoordinatesAs(target) }
            if (remaining.size < current.locationsCount) {
                isRemoved = true
                current.toBuilder()
                    .clearLocations()
                    .addAllLocations(remaining)
                    .build()
            } else {
                current
            }
        }
        return isRemoved
    }

    suspend fun addDontSaveNearbyPosition(location: ChaoxingLocation) {
        store.updateData { current ->
            current.toBuilder().addDontSaveNearbyPosition(location).build()
        }
    }

    suspend fun readClassSelectedLocation(classId: Int): ChaoxingLocationSignEntity? {
        val data = store.data.first()
        return if (data.containsClassSelectedLocation(classId)) {
            data.getClassSelectedLocationOrThrow(classId).toChaoxingLocationSignEntity()
        } else {
            null
        }
    }

    suspend fun saveClassSelectedLocation(
        classId: Int,
        location: ChaoxingLocationSignEntity
    ) {
        val locationProto = location.toChaoxingLocation()
        store.updateData { current ->
            current.toBuilder()
                .putClassSelectedLocation(classId, locationProto)
                .build()
        }
    }

    suspend fun readRememberedLocation(classId: Int): ChaoxingLocation? {
        val data = store.data.first()
        return when {
            data.containsClassRememberedLocation(classId) ->
                data.getClassRememberedLocationOrThrow(classId)

            data.preferences.hasLastSignedLocation() ->
                data.preferences.lastSignedLocation

            else -> null
        }
    }

    /**
     * 位置签到完成后同步写入班级当前选点、班级记忆选点以及全局最近签到位置，保持 Proto 原子更新。
     */
    suspend fun recordSignedLocation(
        classId: Int,
        location: ChaoxingLocationSignEntity
    ) {
        val signedLocationProto = location.toChaoxingLocation()
        store.updateData { current ->
            current.toBuilder()
                .putClassSelectedLocation(classId, signedLocationProto)
                .putClassRememberedLocation(classId, signedLocationProto)
                .setPreferences(
                    current.preferences.toBuilder()
                        .setLastSignedLocation(signedLocationProto)
                        .build()
                )
                .build()
        }
    }
}
