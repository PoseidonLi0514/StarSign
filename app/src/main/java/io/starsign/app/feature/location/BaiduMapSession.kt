/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.feature.location

import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import com.baidu.location.BDAbstractLocationListener
import com.baidu.location.BDLocation
import com.baidu.location.LocationClient
import com.baidu.location.LocationClientOption
import com.baidu.mapapi.SDKInitializer
import com.baidu.mapapi.map.BaiduMap
import com.baidu.mapapi.map.BaiduMapOptions
import com.baidu.mapapi.map.BitmapDescriptor
import com.baidu.mapapi.map.BitmapDescriptorFactory
import com.baidu.mapapi.map.CircleOptions
import com.baidu.mapapi.map.MapPoi
import com.baidu.mapapi.map.MapStatus
import com.baidu.mapapi.map.MapStatusUpdateFactory
import com.baidu.mapapi.map.MapView
import com.baidu.mapapi.map.Marker
import com.baidu.mapapi.map.MarkerOptions
import com.baidu.mapapi.map.MyLocationData
import com.baidu.mapapi.model.LatLng
import com.baidu.mapapi.search.core.SearchResult
import com.baidu.mapapi.search.geocode.GeoCodeResult
import com.baidu.mapapi.search.geocode.GeoCoder
import com.baidu.mapapi.search.geocode.OnGetGeoCoderResultListener
import com.baidu.mapapi.search.geocode.ReverseGeoCodeOption
import com.baidu.mapapi.search.geocode.ReverseGeoCodeResult
import io.starsign.app.R
import io.starsign.app.datastore.ChaoxingLocation
import io.starsign.app.utilities.MARKER_BUNDLE_ADDRESS
import io.starsign.app.utilities.MARKER_BUNDLE_LABEL
import io.starsign.app.utilities.MARKER_BUNDLE_TYPE
import io.starsign.app.utilities.MARKER_TITLE_VISIBLE_ZOOM
import io.starsign.app.utilities.MarkerBundleType
import io.starsign.app.utilities.addFavoriteLocationMarker
import io.starsign.app.utilities.addOrUpdateLocationMarker
import io.starsign.app.utilities.createBitmapDescriptorFromVector
import io.starsign.app.utilities.markerTitleOptions
import io.starsign.app.utilities.updateMarkerTitlesVisibility

data class BaiduMapSessionConfig(
    val isScaleControlEnabled: Boolean = true,
    val isOverlookingGesturesEnabled: Boolean = true,
    val isLastSignedMarkerEnabled: Boolean = false
)

/**
 * 百度地图单所有权会话管理器：统一持有 MapView、LocationClient、GeoCoder、Marker 与图标资源，
 * 屏蔽异步回调与页面销毁竞态，并保证注销监听 -> 停定位 -> 关定位图层 -> onPause/onDestroy -> 回收图标的固定销毁顺序。
 */
class BaiduMapSession(
    context: Context,
    config: BaiduMapSessionConfig = BaiduMapSessionConfig(),
    private val onLocationReceived: (BDLocation) -> Unit,
    private val onLocationFailed: (locType: Int) -> Unit = {},
    private val onReverseGeoCodeResult: (ReverseGeoCodeResult) -> Unit,
    private val onReverseGeoCodeFailed: () -> Unit = {},
    private val onMapClick: (LatLng) -> Unit,
    private val onMapPoiClick: (MapPoi) -> Unit,
    private val onFavoriteMarkerClick: (position: LatLng, label: String?, address: String?) -> Unit,
    private val onMarkerDragged: (LatLng) -> Unit
) {
    private val appContext = context.applicationContext

    init {
        if (!SDKInitializer.isInitialized()) {
            SDKInitializer.initialize(appContext)
        }
    }

    @Volatile
    private var isReleased = false

    private var mapType = BaiduMap.MAP_TYPE_NORMAL
    private var isMarkerTitleVisible = true

    private val clickPointBitmap: BitmapDescriptor =
        BitmapDescriptorFactory.fromResource(R.drawable.ic_geo_alt_fill)
    private val starBitmap: BitmapDescriptor =
        BitmapDescriptorFactory.fromResource(R.drawable.ic_map_star)
    private val lastSignedLocationBitmap: BitmapDescriptor? =
        if (config.isLastSignedMarkerEnabled) {
            appContext.createBitmapDescriptorFromVector(
                R.drawable.ic_map_pin_check_inside,
                backgroundColor = 0xFF3B82F6.toInt()
            )
        } else {
            null
        }

    private var selectedMarker: Marker? = null
    private var lastSignedLocationMarker: Marker? = null
    private val favoriteLocationMarkers = mutableListOf<Marker>()
    private val reverseGeoCodeGuard = ReverseGeoCodeRequestGuard()

    val hasSelectedMarker: Boolean
        get() = selectedMarker != null

    private val locationClient: LocationClient = LocationClient(appContext).apply {
        locOption = LocationClientOption().apply {
            setCoorType("bd09ll")
            setFirstLocType(LocationClientOption.FirstLocType.SPEED_IN_FIRST_LOC)
            setIsNeedAddress(true)
            setNeedNewVersionRgc(true)
        }
    }

    private val geoCoder: GeoCoder = GeoCoder.newInstance().apply {
        setOnGetGeoCodeResultListener(object : OnGetGeoCoderResultListener {
            override fun onGetGeoCodeResult(result: GeoCodeResult?) {}

            override fun onGetReverseGeoCodeResult(result: ReverseGeoCodeResult?) {
                if (isReleased) return
                val isSuccess = result != null && result.error == SearchResult.ERRORNO.NO_ERROR
                val resultLocation = result?.location
                when (
                    reverseGeoCodeGuard.onCallbackReceived(
                        isSuccess = isSuccess,
                        resultLatitude = resultLocation?.latitude,
                        resultLongitude = resultLocation?.longitude
                    )
                ) {
                    ReverseGeoCodeDecision.APPLY -> {
                        if (result != null) {
                            onReverseGeoCodeResult(result)
                        }
                    }

                    ReverseGeoCodeDecision.FAIL -> {
                        Log.w(TAG, "ReverseGeoCodeResult error: ${result?.error}")
                        onReverseGeoCodeFailed()
                    }

                    ReverseGeoCodeDecision.IGNORE -> {
                        Log.d(TAG, "Ignored stale ReverseGeoCodeResult: ${result?.error}")
                    }
                }
            }
        })
    }

    private val locationListener = object : BDAbstractLocationListener() {
        override fun onReceiveLocation(location: BDLocation?) {
            if (isReleased || location == null) return
            Log.d(TAG, "onReceiveLocation: $location")
            runCatching { locationClient.stop() }
            if (isReleased) return
            if (!isValidBaiduLocation(location.locType, location.latitude, location.longitude)) {
                Log.w(
                    TAG,
                    "Ignored invalid BDLocation: locType=${location.locType}, lat=${location.latitude}, lng=${location.longitude}"
                )
                onLocationFailed(location.locType)
                return
            }
            mapView.map.setMyLocationData(
                MyLocationData.Builder()
                    .accuracy(location.radius)
                    .direction(location.direction)
                    .latitude(location.latitude)
                    .longitude(location.longitude)
                    .build()
            )
            onLocationReceived(location)
        }
    }

    val mapView: MapView = MapView(
        context,
        BaiduMapOptions().apply {
            zoomControlsEnabled(false)
            compassEnabled(false)
            rotateGesturesEnabled(false)
            scaleControlEnabled(config.isScaleControlEnabled)
            overlookingGesturesEnabled(config.isOverlookingGesturesEnabled)
        }
    ).apply {
        isClickable = true
        map.setMapStatus(
            MapStatusUpdateFactory.newMapStatus(
                MapStatus.Builder()
                    .zoom(DEFAULT_ZOOM)
                    .build()
            )
        )
        map.isMyLocationEnabled = true
        locationClient.registerLocationListener(locationListener)
        map.setOnMapClickListener(object : BaiduMap.OnMapClickListener {
            override fun onMapClick(position: LatLng?) {
                if (isReleased || position == null) return
                selectPosition(position)
                // 显式指向外层构造回调，避免被同名接口方法遮蔽引发无限递归
                this@BaiduMapSession.onMapClick.invoke(position)
                reverseGeoCode(position)
            }

            override fun onMapPoiClick(poi: MapPoi?) {
                if (isReleased || poi == null) return
                selectPosition(poi.position)
                this@BaiduMapSession.onMapPoiClick.invoke(poi)
                reverseGeoCode(poi.position, pageSize = 2)
            }
        })
        map.setOnMarkerClickListener { marker ->
            if (isReleased || marker == null) return@setOnMarkerClickListener true
            val extraInfo = marker.extraInfo ?: return@setOnMarkerClickListener true
            if (extraInfo.getString(MARKER_BUNDLE_TYPE) != MarkerBundleType.FAVORITE.value) {
                return@setOnMarkerClickListener true
            }
            val position = marker.position
            val label = extraInfo.getString(MARKER_BUNDLE_LABEL)
            val address = extraInfo.getString(MARKER_BUNDLE_ADDRESS)
            selectPosition(position)
            onFavoriteMarkerClick(position, label, address)
            if (address == null) {
                reverseGeoCode(position, pageSize = 2)
            }
            true
        }
        map.setOnMarkerDragListener(object : BaiduMap.OnMarkerDragListener {
            override fun onMarkerDrag(marker: Marker?) {}

            override fun onMarkerDragStart(marker: Marker?) {}

            override fun onMarkerDragEnd(marker: Marker?) {
                if (isReleased || marker == null) return
                Log.d(TAG, "onMarkerDragEnd: $marker")
                onMarkerDragged(marker.position)
                reverseGeoCode(marker.position)
            }
        })
        map.setOnMapStatusChangeListener(object : BaiduMap.OnMapStatusChangeListener {
            override fun onMapStatusChangeStart(status: MapStatus?) {}

            override fun onMapStatusChangeStart(status: MapStatus?, reason: Int) {}

            override fun onMapStatusChange(status: MapStatus?) {}

            override fun onMapStatusChangeFinish(status: MapStatus?) {
                if (isReleased) return
                val isVisible = (status?.zoom ?: 0f) >= MARKER_TITLE_VISIBLE_ZOOM
                if (isMarkerTitleVisible != isVisible) {
                    isMarkerTitleVisible = isVisible
                    refreshMarkerTitles()
                }
            }
        })
    }

    fun requestCurrentLocation() {
        if (isReleased) return
        runCatching {
            if (locationClient.isStarted) {
                locationClient.requestLocation()
            } else {
                locationClient.start()
            }
        }.onFailure {
            Log.w(TAG, "requestCurrentLocation failed", it)
        }
    }

    fun reverseGeoCode(position: LatLng, pageSize: Int? = null) {
        if (isReleased) return
        reverseGeoCodeGuard.beginRequest(position.latitude, position.longitude)
        val option = ReverseGeoCodeOption()
            .location(position)
            .newVersion(1)
            .radius(500)
        if (pageSize != null) {
            option.pageSize(pageSize)
        }
        geoCoder.reverseGeoCode(option)
    }

    fun cancelPendingReverseGeoCode() {
        reverseGeoCodeGuard.invalidatePending()
    }

    fun selectPosition(position: LatLng, animateZoom: Float? = null) {
        if (isReleased) return
        // 新选点生效前使旧反地理编码失效，后续若该选点需要反地理编码会再登记新序号
        reverseGeoCodeGuard.invalidatePending()
        selectedMarker = mapView.map.addOrUpdateLocationMarker(
            selectedMarker,
            position,
            clickPointBitmap
        )
        if (animateZoom != null) {
            mapView.map.animateMapStatus(
                MapStatusUpdateFactory.newLatLngZoom(position, animateZoom)
            )
        }
    }

    fun moveCamera(
        position: LatLng,
        isAnimated: Boolean = false,
        zoom: Float? = null,
        durationMs: Int = 1000
    ) {
        if (isReleased) return
        val update = if (zoom != null) {
            MapStatusUpdateFactory.newLatLngZoom(position, zoom)
        } else {
            MapStatusUpdateFactory.newLatLng(position)
        }
        if (isAnimated) {
            mapView.map.animateMapStatus(update, durationMs)
        } else {
            mapView.map.setMapStatus(update)
        }
    }

    fun addSignRangeCircle(center: LatLng, radiusMeters: Int) {
        if (isReleased) return
        mapView.map.setMapStatus(MapStatusUpdateFactory.newLatLng(center))
        mapView.map.addOverlay(
            CircleOptions()
                .center(center)
                .radius(radiusMeters)
                .fillColor(Color.argb(128, 255, 0, 0))
        )
    }

    fun setFavoriteLocations(locations: List<ChaoxingLocation>) {
        if (isReleased) return
        favoriteLocationMarkers.forEach { it.remove() }
        favoriteLocationMarkers.clear()
        locations.forEach { location ->
            favoriteLocationMarkers.add(
                mapView.map.addFavoriteLocationMarker(location, starBitmap)
            )
        }
        refreshMarkerTitles()
    }

    fun addFavoriteMarker(location: ChaoxingLocation) {
        if (isReleased) return
        favoriteLocationMarkers.add(
            mapView.map.addFavoriteLocationMarker(location, starBitmap)
        )
        refreshMarkerTitles()
    }

    fun updateFavoriteMarker(target: ChaoxingLocation, updated: ChaoxingLocation) {
        if (isReleased) return
        favoriteLocationMarkers.firstOrNull { marker ->
            marker.position.latitude == target.latitude &&
                marker.position.longitude == target.longitude
        }?.let { marker ->
            marker.extraInfo.putString(MARKER_BUNDLE_LABEL, updated.label)
            marker.extraInfo.putString(MARKER_BUNDLE_ADDRESS, updated.address)
            marker.clearRichViews()
            if (isMarkerTitleVisible) {
                marker.titleOptions = markerTitleOptions(updated.label)
            }
        }
    }

    fun removeFavoriteMarker(target: ChaoxingLocation) {
        if (isReleased) return
        favoriteLocationMarkers.removeAll { marker ->
            val isMatch = marker.position.latitude == target.latitude &&
                marker.position.longitude == target.longitude
            if (isMatch) {
                marker.remove()
            }
            isMatch
        }
    }

    fun setLastSignedLocation(location: ChaoxingLocation) {
        if (isReleased) return
        val icon = lastSignedLocationBitmap ?: return
        lastSignedLocationMarker?.remove()
        val position = LatLng(location.latitude, location.longitude)
        lastSignedLocationMarker = mapView.map.addOverlay(
            MarkerOptions()
                .position(position)
                .anchor(0.5f, 0.5f)
                .icon(icon)
                .extraInfo(Bundle().apply {
                    putString(MARKER_BUNDLE_TYPE, MarkerBundleType.LAST_SIGNED.value)
                })
        ) as Marker
        refreshMarkerTitles()
    }

    fun toggleMapType(): Int {
        if (isReleased) return mapType
        mapType = if (mapType == BaiduMap.MAP_TYPE_NORMAL) {
            BaiduMap.MAP_TYPE_SATELLITE
        } else {
            BaiduMap.MAP_TYPE_NORMAL
        }
        mapView.map.mapType = mapType
        return mapType
    }

    fun onResume() {
        if (isReleased) return
        runCatching { mapView.onResume() }
    }

    fun onPause() {
        if (isReleased) return
        runCatching { mapView.onPause() }
    }

    fun release() {
        if (isReleased) return
        isReleased = true
        runCatching { locationClient.unRegisterLocationListener(locationListener) }
        runCatching { locationClient.stop() }
        runCatching {
            geoCoder.setOnGetGeoCodeResultListener(null)
            geoCoder.destroy()
        }
        runCatching { mapView.map.isMyLocationEnabled = false }
        runCatching { mapView.onPause() }
        runCatching { mapView.onDestroy() }
        runCatching { mapView.removeAllViews() }
        selectedMarker = null
        lastSignedLocationMarker = null
        favoriteLocationMarkers.clear()
        runCatching { clickPointBitmap.recycle() }
        runCatching { starBitmap.recycle() }
        runCatching { lastSignedLocationBitmap?.recycle() }
    }

    private fun refreshMarkerTitles() {
        if (isReleased) return
        updateMarkerTitlesVisibility(
            favoriteLocationMarkers,
            lastSignedLocationMarker,
            isMarkerTitleVisible
        )
    }

    companion object {
        const val DEFAULT_ZOOM = 18f
        private const val TAG = "BaiduMapSession"
    }
}
