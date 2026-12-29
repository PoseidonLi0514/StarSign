/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.feature.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class MapFallbackProjectionTest {

    @Test
    fun bd09AndGcj02RoundTripWithinHalfMeterAtXidianSouthCampus() {
        val gcj = bd09ToGcj02(DEFAULT_CAMPUS_LATITUDE, DEFAULT_CAMPUS_LONGITUDE)
        val backToBd09 = gcj02ToBd09(gcj.latitude, gcj.longitude)

        val roundTripErrorMeters = calculateHaversineDistanceMeters(
            DEFAULT_CAMPUS_LATITUDE,
            DEFAULT_CAMPUS_LONGITUDE,
            backToBd09.latitude,
            backToBd09.longitude
        )
        assertTrue(
            "BD-09 <-> GCJ-02 往返误差应小于 0.5 米，实际为 $roundTripErrorMeters 米",
            roundTripErrorMeters < 0.5
        )
    }

    @Test
    fun defaultCampusCenterProjectsToXidianSouthCampusTileAtZoom16() {
        val range = computeVisibleTileRange(
            centerLat = DEFAULT_CAMPUS_LATITUDE,
            centerLon = DEFAULT_CAMPUS_LONGITUDE,
            zoom = 16f,
            viewportWidthPx = 256f,
            viewportHeightPx = 256f,
            tileSizePx = 256.0
        )
        assertEquals(16, range.tileZoom)
        assertTrue(52580 in range.minTileX..range.maxTileX)
        assertTrue(26152 in range.minTileY..range.maxTileY)
    }

    @Test
    fun screenPointAndBd09RoundTripAtFractionalZoom() {
        val viewportW = 1080f
        val viewportH = 1920f
        val tileSize = 768.0
        val zoom = 16.5f
        val targetLat = 34.128953
        val targetLon = 108.836659

        val (screenX, screenY) = bd09ToScreenPoint(
            targetLat = targetLat,
            targetLon = targetLon,
            centerLat = DEFAULT_CAMPUS_LATITUDE,
            centerLon = DEFAULT_CAMPUS_LONGITUDE,
            zoom = zoom,
            viewportWidthPx = viewportW,
            viewportHeightPx = viewportH,
            tileSizePx = tileSize
        )
        val decoded = screenPointToBd09(
            screenX = screenX,
            screenY = screenY,
            centerLat = DEFAULT_CAMPUS_LATITUDE,
            centerLon = DEFAULT_CAMPUS_LONGITUDE,
            zoom = zoom,
            viewportWidthPx = viewportW,
            viewportHeightPx = viewportH,
            tileSizePx = tileSize
        )

        val errorMeters = calculateHaversineDistanceMeters(
            targetLat,
            targetLon,
            decoded.latitude,
            decoded.longitude
        )
        assertTrue("屏幕点与 BD-09 往返误差应小于 1 米，实际为 $errorMeters 米", errorMeters < 1.0)
    }

    @Test
    fun pinchZoomPreservesGeographicAnchorUnderCentroid() {
        val viewportW = 1080f
        val viewportH = 1920f
        val tileSize = 768.0
        val oldZoom = 16.0f
        val centroidX = 320f
        val centroidY = 640f

        val anchorBefore = screenPointToBd09(
            screenX = centroidX,
            screenY = centroidY,
            centerLat = DEFAULT_CAMPUS_LATITUDE,
            centerLon = DEFAULT_CAMPUS_LONGITUDE,
            zoom = oldZoom,
            viewportWidthPx = viewportW,
            viewportHeightPx = viewportH,
            tileSizePx = tileSize
        )

        val (newCenter, newZoom) = applyMapTransformGesture(
            centerLat = DEFAULT_CAMPUS_LATITUDE,
            centerLon = DEFAULT_CAMPUS_LONGITUDE,
            zoom = oldZoom,
            centroidX = centroidX,
            centroidY = centroidY,
            panX = 0f,
            panY = 0f,
            zoomChange = 1.5f,
            viewportWidthPx = viewportW,
            viewportHeightPx = viewportH,
            tileSizePx = tileSize
        )

        assertTrue(newZoom > oldZoom)
        val anchorAfter = screenPointToBd09(
            screenX = centroidX,
            screenY = centroidY,
            centerLat = newCenter.latitude,
            centerLon = newCenter.longitude,
            zoom = newZoom,
            viewportWidthPx = viewportW,
            viewportHeightPx = viewportH,
            tileSizePx = tileSize
        )

        val driftMeters = calculateHaversineDistanceMeters(
            anchorBefore.latitude,
            anchorBefore.longitude,
            anchorAfter.latitude,
            anchorAfter.longitude
        )
        assertTrue("缩放锚点不应发生漂移，实际漂移 $driftMeters 米", driftMeters < 1.0)
    }

    @Test
    fun transformGestureClampsZoomAndIgnoresInvalidZoomFactor() {
        val (_, clampedHigh) = applyMapTransformGesture(
            centerLat = DEFAULT_CAMPUS_LATITUDE,
            centerLon = DEFAULT_CAMPUS_LONGITUDE,
            zoom = FALLBACK_MAP_MAX_ZOOM,
            centroidX = 500f,
            centroidY = 500f,
            panX = 0f,
            panY = 0f,
            zoomChange = 4f,
            viewportWidthPx = 1000f,
            viewportHeightPx = 1000f,
            tileSizePx = 512.0
        )
        assertEquals(FALLBACK_MAP_MAX_ZOOM, clampedHigh, 1e-4f)

        val (_, invalidZoomFallback) = applyMapTransformGesture(
            centerLat = DEFAULT_CAMPUS_LATITUDE,
            centerLon = DEFAULT_CAMPUS_LONGITUDE,
            zoom = 16f,
            centroidX = 500f,
            centroidY = 500f,
            panX = 10f,
            panY = -10f,
            zoomChange = Float.NaN,
            viewportWidthPx = 1000f,
            viewportHeightPx = 1000f,
            tileSizePx = 512.0
        )
        assertEquals(16f, invalidZoomFallback, 1e-4f)
    }

    @Test
    fun haversineAndMetersToScreenRadiusAreConsistent() {
        assertEquals(
            0.0,
            calculateHaversineDistanceMeters(
                DEFAULT_CAMPUS_LATITUDE,
                DEFAULT_CAMPUS_LONGITUDE,
                DEFAULT_CAMPUS_LATITUDE,
                DEFAULT_CAMPUS_LONGITUDE
            ),
            1e-6
        )
        // 纬度相差 1 度约 111.3 km
        val oneDegreeLatMeters = calculateHaversineDistanceMeters(34.0, 108.8, 35.0, 108.8)
        assertTrue(abs(oneDegreeLatMeters - 111_319.0) < 500.0)

        val radiusPx = metersToScreenRadiusPx(
            radiusMeters = 200.0,
            latitude = DEFAULT_CAMPUS_LATITUDE,
            zoom = 16.5f,
            tileSizePx = 768.0
        )
        assertTrue("200m 签到圈在南校区 16.5 级下应具有合理的像素半径，实际=$radiusPx", radiusPx in 50f..600f)
    }

    @Test
    fun amapTileUrlsDistributeSubdomainsAndLayersCorrectly() {
        val normalUrl = buildAmapTileUrl(FallbackTileLayer.AMAP_NORMAL, 17, 105159, 52305)
        assertTrue(normalUrl.startsWith("https://webrd0"))
        assertTrue(normalUrl.contains("style=8"))
        assertTrue(normalUrl.contains("x=105159&y=52305&z=17"))

        val satUrl = buildAmapTileUrl(FallbackTileLayer.AMAP_SATELLITE_BASE, 17, 105159, 52305)
        assertTrue(satUrl.startsWith("https://webst0"))
        assertTrue(satUrl.contains("style=6"))

        val labelUrl = buildAmapTileUrl(FallbackTileLayer.AMAP_SATELLITE_LABEL, 17, 105159, 52305)
        assertTrue(labelUrl.startsWith("https://webst0"))
        assertTrue(labelUrl.contains("style=8"))
    }
}
