/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.entity

import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingLocation

/**
 * 判断两个定位点是否视为“附近不再提醒收藏”的距离阈值（单位：米）。
 */
const val DONT_SAVE_NEARBY_DISTANCE = 500.0

fun ChaoxingLocationSignEntity.toChaoxingLocation(label: String = address): ChaoxingLocation {
    return ChaoxingLocation.newBuilder()
        .setAddress(address)
        .setLabel(label)
        .setLatitude(latitude)
        .setLongitude(longitude)
        .build()
}

fun ChaoxingLocation.toChaoxingLocationSignEntity(): ChaoxingLocationSignEntity {
    return ChaoxingLocationSignEntity(latitude, longitude, address)
}

fun ChaoxingLocation.sameCoordinatesAs(latitude: Double, longitude: Double): Boolean {
    return this.latitude == latitude && this.longitude == longitude
}

fun ChaoxingLocation.sameCoordinatesAs(other: ChaoxingLocation): Boolean {
    return sameCoordinatesAs(other.latitude, other.longitude)
}
