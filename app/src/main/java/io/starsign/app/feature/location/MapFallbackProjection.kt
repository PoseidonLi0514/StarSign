/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.feature.location

import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * 默认地图初始中心（西安电子科技大学南校区核心教学区，BD-09 坐标系）。
 * 当设备尚未拿到有效定位、无课程记忆点或处于无 GPS 模拟器环境时，直接聚焦南校区便于快速选点。
 */
internal const val DEFAULT_CAMPUS_LATITUDE = 34.130670
internal const val DEFAULT_CAMPUS_LONGITUDE = 108.840279
internal const val DEFAULT_CAMPUS_ZOOM = 16.5f

internal const val FALLBACK_MAP_MIN_ZOOM = 4f
internal const val FALLBACK_MAP_MAX_ZOOM = 18.5f
internal const val FALLBACK_MAP_MAX_TILE_ZOOM = 18
internal const val FALLBACK_MAP_MIN_TILE_ZOOM = 3

private const val X_PI = PI * 3000.0 / 180.0
private const val MAX_MERCATOR_LATITUDE = 85.05112878
private const val EARTH_RADIUS_METERS = 6_378_137.0

internal data class GeoPoint2D(
    val latitude: Double,
    val longitude: Double
)

internal enum class FallbackTileLayer {
    /** 高德平面矢量底图（含中文道路与楼宇标注）。 */
    AMAP_NORMAL,

    /** 高德卫星影像底图。 */
    AMAP_SATELLITE_BASE,

    /** 高德卫星图叠加道路与地名标注透明层。 */
    AMAP_SATELLITE_LABEL
}

internal data class VisibleTileRange(
    val tileZoom: Int,
    val minTileX: Int,
    val maxTileX: Int,
    val minTileY: Int,
    val maxTileY: Int,
    val renderedTileSizePx: Double,
    val centerWorldX: Double,
    val centerWorldY: Double
)

/**
 * BD-09（百度坐标系）转 GCJ-02（高德/国测局坐标系）。
 * 兼顾国内瓦片地图渲染与超星 BD-09 签到坐标的一致性。
 */
internal fun bd09ToGcj02(bdLat: Double, bdLon: Double): GeoPoint2D {
    val x = bdLon - 0.0065
    val y = bdLat - 0.006
    val z = sqrt(x * x + y * y) - 0.00002 * sin(y * X_PI)
    val theta = atan2(y, x) - 0.000003 * cos(x * X_PI)
    return GeoPoint2D(
        latitude = z * sin(theta),
        longitude = z * cos(theta)
    )
}

/**
 * GCJ-02（高德/国测局坐标系）转 BD-09（百度坐标系）。
 */
internal fun gcj02ToBd09(gcjLat: Double, gcjLon: Double): GeoPoint2D {
    val z = sqrt(gcjLon * gcjLon + gcjLat * gcjLat) + 0.00002 * sin(gcjLat * X_PI)
    val theta = atan2(gcjLat, gcjLon) + 0.000003 * cos(gcjLon * X_PI)
    return GeoPoint2D(
        latitude = z * sin(theta) + 0.006,
        longitude = z * cos(theta) + 0.0065
    )
}

internal fun clampMercatorLatitude(latitude: Double): Double =
    latitude.coerceIn(-MAX_MERCATOR_LATITUDE, MAX_MERCATOR_LATITUDE)

internal fun clampLongitude(longitude: Double): Double =
    longitude.coerceIn(-180.0, 180.0)

/**
 * GCJ-02 经纬度投影到连续缩放层级下的 Web Mercator 世界像素坐标。
 */
internal fun gcj02ToWorldPixel(
    gcjLat: Double,
    gcjLon: Double,
    zoom: Float,
    tileSizePx: Double
): Pair<Double, Double> {
    val worldSize = tileSizePx * 2.0.pow(zoom.toDouble())
    val safeLat = clampMercatorLatitude(gcjLat)
    val safeLon = clampLongitude(gcjLon)
    val x = (safeLon + 180.0) / 360.0 * worldSize
    val latRad = Math.toRadians(safeLat)
    val y = (1.0 - asinh(tan(latRad)) / PI) / 2.0 * worldSize
    return x to y
}

/**
 * Web Mercator 世界像素坐标反算为 GCJ-02 经纬度。
 */
internal fun worldPixelToGcj02(
    worldX: Double,
    worldY: Double,
    zoom: Float,
    tileSizePx: Double
): GeoPoint2D {
    val worldSize = tileSizePx * 2.0.pow(zoom.toDouble())
    val clampedX = worldX.coerceIn(0.0, worldSize)
    val clampedY = worldY.coerceIn(0.0, worldSize)
    val lon = clampedX / worldSize * 360.0 - 180.0
    val n = PI * (1.0 - 2.0 * clampedY / worldSize)
    val lat = Math.toDegrees(atan(sinh(n)))
    return GeoPoint2D(
        latitude = clampMercatorLatitude(lat),
        longitude = clampLongitude(lon)
    )
}

internal fun bd09ToWorldPixel(
    bdLat: Double,
    bdLon: Double,
    zoom: Float,
    tileSizePx: Double
): Pair<Double, Double> {
    val gcj = bd09ToGcj02(bdLat, bdLon)
    return gcj02ToWorldPixel(gcj.latitude, gcj.longitude, zoom, tileSizePx)
}

internal fun worldPixelToBd09(
    worldX: Double,
    worldY: Double,
    zoom: Float,
    tileSizePx: Double
): GeoPoint2D {
    val gcj = worldPixelToGcj02(worldX, worldY, zoom, tileSizePx)
    return gcj02ToBd09(gcj.latitude, gcj.longitude)
}

internal fun bd09ToScreenPoint(
    targetLat: Double,
    targetLon: Double,
    centerLat: Double,
    centerLon: Double,
    zoom: Float,
    viewportWidthPx: Float,
    viewportHeightPx: Float,
    tileSizePx: Double
): Pair<Float, Float> {
    val (centerWorldX, centerWorldY) = bd09ToWorldPixel(centerLat, centerLon, zoom, tileSizePx)
    val (targetWorldX, targetWorldY) = bd09ToWorldPixel(targetLat, targetLon, zoom, tileSizePx)
    val screenX = (targetWorldX - centerWorldX + viewportWidthPx / 2.0).toFloat()
    val screenY = (targetWorldY - centerWorldY + viewportHeightPx / 2.0).toFloat()
    return screenX to screenY
}

internal fun screenPointToBd09(
    screenX: Float,
    screenY: Float,
    centerLat: Double,
    centerLon: Double,
    zoom: Float,
    viewportWidthPx: Float,
    viewportHeightPx: Float,
    tileSizePx: Double
): GeoPoint2D {
    val (centerWorldX, centerWorldY) = bd09ToWorldPixel(centerLat, centerLon, zoom, tileSizePx)
    val targetWorldX = centerWorldX + (screenX - viewportWidthPx / 2.0)
    val targetWorldY = centerWorldY + (screenY - viewportHeightPx / 2.0)
    return worldPixelToBd09(targetWorldX, targetWorldY, zoom, tileSizePx)
}

/**
 * 结合单指平移与双指焦点缩放计算新的地图中心（BD-09）与缩放层级，确保缩放锚点不漂移。
 */
internal fun applyMapTransformGesture(
    centerLat: Double,
    centerLon: Double,
    zoom: Float,
    centroidX: Float,
    centroidY: Float,
    panX: Float,
    panY: Float,
    zoomChange: Float,
    viewportWidthPx: Float,
    viewportHeightPx: Float,
    tileSizePx: Double
): Pair<GeoPoint2D, Float> {
    val safeZoomChange = if (zoomChange.isFinite() && zoomChange > 0f) zoomChange else 1f
    val zoomDelta = (ln(safeZoomChange.toDouble()) / ln(2.0)).toFloat()
    val newZoom = (zoom + zoomDelta).coerceIn(FALLBACK_MAP_MIN_ZOOM, FALLBACK_MAP_MAX_ZOOM)
    val scaleRatio = 2.0.pow((newZoom - zoom).toDouble())

    val (oldCenterWorldX, oldCenterWorldY) = bd09ToWorldPixel(centerLat, centerLon, zoom, tileSizePx)
    val halfW = viewportWidthPx / 2.0
    val halfH = viewportHeightPx / 2.0

    val anchorWorldX = (oldCenterWorldX + (centroidX - halfW)) * scaleRatio
    val anchorWorldY = (oldCenterWorldY + (centroidY - halfH)) * scaleRatio
    val newCenterWorldX = anchorWorldX - (centroidX + panX - halfW)
    val newCenterWorldY = anchorWorldY - (centroidY + panY - halfH)

    return worldPixelToBd09(newCenterWorldX, newCenterWorldY, newZoom, tileSizePx) to newZoom
}

/**
 * 将地面半径（米）转换为当前纬度与缩放级别下的屏幕像素半径，用于绘制老师设定的签到范围圆。
 */
internal fun metersToScreenRadiusPx(
    radiusMeters: Double,
    latitude: Double,
    zoom: Float,
    tileSizePx: Double
): Float {
    if (radiusMeters <= 0.0 || !radiusMeters.isFinite()) return 0f
    val cosLat = cos(Math.toRadians(clampMercatorLatitude(latitude))).coerceAtLeast(0.01)
    val metersPerPixel = (2.0 * PI * EARTH_RADIUS_METERS * cosLat) /
        (tileSizePx * 2.0.pow(zoom.toDouble()))
    return (radiusMeters / metersPerPixel).toFloat()
}

/**
 * 计算两点间的球面距离（米），作为百度原生 CoordUtil 在无 GL/兼容环境下的安全兜底实现。
 */
internal fun calculateHaversineDistanceMeters(
    lat1: Double,
    lon1: Double,
    lat2: Double,
    lon2: Double
): Double {
    val dLat = Math.toRadians(lat2 - lat1)
    val dLon = Math.toRadians(lon2 - lon1)
    val radLat1 = Math.toRadians(lat1)
    val radLat2 = Math.toRadians(lat2)
    val sinDLat = sin(dLat / 2.0)
    val sinDLon = sin(dLon / 2.0)
    val a = sinDLat * sinDLat + cos(radLat1) * cos(radLat2) * sinDLon * sinDLon
    val c = 2.0 * atan2(sqrt(a), sqrt((1.0 - a).coerceAtLeast(0.0)))
    return EARTH_RADIUS_METERS * c
}

internal fun computeVisibleTileRange(
    centerLat: Double,
    centerLon: Double,
    zoom: Float,
    viewportWidthPx: Float,
    viewportHeightPx: Float,
    tileSizePx: Double
): VisibleTileRange {
    val tileZoom = floor(zoom.toDouble()).toInt()
        .coerceIn(FALLBACK_MAP_MIN_TILE_ZOOM, FALLBACK_MAP_MAX_TILE_ZOOM)
    val maxTileIndex = (1 shl tileZoom) - 1
    val renderedTileSizePx = tileSizePx * 2.0.pow((zoom - tileZoom).toDouble())
    val (centerWorldX, centerWorldY) = bd09ToWorldPixel(centerLat, centerLon, zoom, tileSizePx)

    val leftWorld = centerWorldX - viewportWidthPx / 2.0
    val rightWorld = centerWorldX + viewportWidthPx / 2.0
    val topWorld = centerWorldY - viewportHeightPx / 2.0
    val bottomWorld = centerWorldY + viewportHeightPx / 2.0

    val minTileX = floor(leftWorld / renderedTileSizePx).toInt().coerceIn(0, maxTileIndex)
    val maxTileX = floor(rightWorld / renderedTileSizePx).toInt().coerceIn(0, maxTileIndex)
    val minTileY = floor(topWorld / renderedTileSizePx).toInt().coerceIn(0, maxTileIndex)
    val maxTileY = floor(bottomWorld / renderedTileSizePx).toInt().coerceIn(0, maxTileIndex)

    return VisibleTileRange(
        tileZoom = tileZoom,
        minTileX = minTileX,
        maxTileX = maxTileX,
        minTileY = minTileY,
        maxTileY = maxTileY,
        renderedTileSizePx = renderedTileSizePx,
        centerWorldX = centerWorldX,
        centerWorldY = centerWorldY
    )
}

internal fun buildAmapTileUrl(
    layer: FallbackTileLayer,
    z: Int,
    x: Int,
    y: Int
): String {
    val serverIndex = (((x + y) % 4) + 4) % 4 + 1
    return when (layer) {
        FallbackTileLayer.AMAP_NORMAL ->
            "https://webrd0$serverIndex.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=1&style=8&x=$x&y=$y&z=$z"

        FallbackTileLayer.AMAP_SATELLITE_BASE ->
            "https://webst0$serverIndex.is.autonavi.com/appmaptile?style=6&x=$x&y=$y&z=$z"

        FallbackTileLayer.AMAP_SATELLITE_LABEL ->
            "https://webst0$serverIndex.is.autonavi.com/appmaptile?style=8&x=$x&y=$y&z=$z"
    }
}
