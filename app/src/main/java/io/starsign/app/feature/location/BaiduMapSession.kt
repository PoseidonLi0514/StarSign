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
import io.starsign.app.entity.sameCoordinatesAs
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class BaiduMapSessionConfig(
    val isScaleControlEnabled: Boolean = true,
    val isOverlookingGesturesEnabled: Boolean = true,
    val isLastSignedMarkerEnabled: Boolean = false
)

/**
 * 百度地图单所有权会话管理器：统一持有 MapView（或 2D 兼容地图状态）、LocationClient、GeoCoder、
 * Marker 与图标资源，屏蔽异步回调与页面销毁竞态；并在构造原生 MapView 前执行 EGL 兼容性预检，
 * 不兼容设备（如 iOS 安卓模拟器）自动无缝降级为 2D 瓦片交互地图，避免 GLThread 崩溃。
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
        runCatching {
            if (!SDKInitializer.isInitialized()) {
                SDKInitializer.initialize(appContext)
            }
        }.onFailure {
            Log.w(TAG, "SDKInitializer.initialize failed", it)
        }
    }

    @Volatile
    private var isReleased = false

    private var mapType = BaiduMap.MAP_TYPE_NORMAL
    private var isMarkerTitleVisible = true

    private val _fallbackMapState = MutableStateFlow(FallbackMapState())
    internal val fallbackMapState: StateFlow<FallbackMapState> = _fallbackMapState.asStateFlow()

    private val reverseGeoCodeGuard = ReverseGeoCodeRequestGuard()

    private var selectedMarker: Marker? = null
    private var lastSignedLocationMarker: Marker? = null
    private val favoriteLocationMarkers = mutableListOf<Marker>()

    private var clickPointBitmap: BitmapDescriptor? = null
    private var starBitmap: BitmapDescriptor? = null
    private var lastSignedLocationBitmap: BitmapDescriptor? = null

    private val locationClient: LocationClient? = runCatching {
        LocationClient(appContext).apply {
            locOption = LocationClientOption().apply {
                setCoorType("bd09ll")
                setFirstLocType(LocationClientOption.FirstLocType.SPEED_IN_FIRST_LOC)
                setIsNeedAddress(true)
                setNeedNewVersionRgc(true)
            }
        }
    }.onFailure {
        Log.w(TAG, "LocationClient init failed", it)
    }.getOrNull()

    private val geoCoder: GeoCoder? = runCatching {
        GeoCoder.newInstance()?.apply {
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
    }.onFailure {
        Log.w(TAG, "GeoCoder init failed", it)
    }.getOrNull()

    private val locationListener = object : BDAbstractLocationListener() {
        override fun onReceiveLocation(location: BDLocation?) {
            if (isReleased || location == null) return
            Log.d(TAG, "onReceiveLocation: $location")
            runCatching { locationClient?.stop() }
            if (isReleased) return
            if (!isValidBaiduLocation(location.locType, location.latitude, location.longitude)) {
                Log.w(
                    TAG,
                    "Ignored invalid BDLocation: locType=${location.locType}, lat=${location.latitude}, lng=${location.longitude}"
                )
                onLocationFailed(location.locType)
                return
            }
            val position = LatLng(location.latitude, location.longitude)
            nativeMapView?.map?.setMyLocationData(
                MyLocationData.Builder()
                    .accuracy(location.radius)
                    .direction(location.direction)
                    .latitude(location.latitude)
                    .longitude(location.longitude)
                    .build()
            )
            _fallbackMapState.update { it.copy(myLocation = position) }
            onLocationReceived(location)
        }
    }

    val nativeMapView: MapView? = if (BaiduMapEglCompatibility.probe().isNativeMapSupported) {
        runCatching {
            clickPointBitmap = BitmapDescriptorFactory.fromResource(R.drawable.ic_geo_alt_fill)
            starBitmap = BitmapDescriptorFactory.fromResource(R.drawable.ic_map_star)
            if (config.isLastSignedMarkerEnabled) {
                lastSignedLocationBitmap = appContext.createBitmapDescriptorFromVector(
                    R.drawable.ic_map_pin_check_inside,
                    backgroundColor = 0xFF3B82F6.toInt()
                )
            }
            MapView(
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
                // 默认中心定位于西安电子科技大学南校区，避免无定位时落在天安门默认点
                map.setMapStatus(
                    MapStatusUpdateFactory.newMapStatus(
                        MapStatus.Builder()
                            .target(DEFAULT_CAMPUS_CENTER)
                            .zoom(DEFAULT_CAMPUS_ZOOM)
                            .build()
                    )
                )
                map.isMyLocationEnabled = true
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
        }.onFailure {
            Log.w(TAG, "Native Baidu MapView creation failed, falling back to 2D tile map", it)
            recycleNativeBitmaps()
        }.getOrNull()
    } else {
        null
    }

    val isFallbackMapMode: Boolean
        get() = nativeMapView == null

    val hasSelectedMarker: Boolean
        get() = if (isFallbackMapMode) {
            _fallbackMapState.value.selectedPosition != null
        } else {
            selectedMarker != null
        }

    init {
        runCatching { locationClient?.registerLocationListener(locationListener) }
            .onFailure { Log.w(TAG, "registerLocationListener failed", it) }
    }

    fun requestCurrentLocation() {
        if (isReleased) return
        val client = locationClient ?: run {
            onLocationFailed(-1)
            return
        }
        runCatching {
            if (client.isStarted) {
                client.requestLocation()
            } else {
                client.start()
            }
        }.onFailure {
            Log.w(TAG, "requestCurrentLocation failed", it)
            onLocationFailed(-1)
        }
    }

    fun reverseGeoCode(position: LatLng, pageSize: Int? = null) {
        if (isReleased) return
        val activeGeoCoder = geoCoder
        if (activeGeoCoder == null) {
            onReverseGeoCodeFailed()
            return
        }
        reverseGeoCodeGuard.beginRequest(position.latitude, position.longitude)
        val option = ReverseGeoCodeOption()
            .location(position)
            .newVersion(1)
            .radius(500)
        if (pageSize != null) {
            option.pageSize(pageSize)
        }
        val dispatched = runCatching { activeGeoCoder.reverseGeoCode(option) }.getOrDefault(false)
        if (!dispatched) {
            val decision = reverseGeoCodeGuard.onCallbackReceived(
                isSuccess = false,
                resultLatitude = position.latitude,
                resultLongitude = position.longitude
            )
            if (decision == ReverseGeoCodeDecision.FAIL) {
                onReverseGeoCodeFailed()
            }
        }
    }

    fun cancelPendingReverseGeoCode() {
        reverseGeoCodeGuard.invalidatePending()
    }

    fun selectPosition(position: LatLng, animateZoom: Float? = null) {
        if (isReleased) return
        // 新选点生效前使旧反地理编码失效，后续若该选点需要反地理编码会再登记新序号
        reverseGeoCodeGuard.invalidatePending()
        val nativeView = nativeMapView
        val icon = clickPointBitmap
        if (nativeView != null && icon != null) {
            selectedMarker = nativeView.map.addOrUpdateLocationMarker(
                selectedMarker,
                position,
                icon
            )
            if (animateZoom != null) {
                nativeView.map.animateMapStatus(
                    MapStatusUpdateFactory.newLatLngZoom(position, animateZoom)
                )
            }
        } else {
            _fallbackMapState.update { state ->
                state.copy(
                    selectedPosition = position,
                    center = if (animateZoom != null) position else state.center,
                    zoom = animateZoom?.coerceIn(FALLBACK_MAP_MIN_ZOOM, FALLBACK_MAP_MAX_ZOOM)
                        ?: state.zoom
                )
            }
        }
    }

    fun moveCamera(
        position: LatLng,
        isAnimated: Boolean = false,
        zoom: Float? = null,
        durationMs: Int = 1000
    ) {
        if (isReleased) return
        val nativeView = nativeMapView
        if (nativeView != null) {
            val update = if (zoom != null) {
                MapStatusUpdateFactory.newLatLngZoom(position, zoom)
            } else {
                MapStatusUpdateFactory.newLatLng(position)
            }
            if (isAnimated) {
                nativeView.map.animateMapStatus(update, durationMs)
            } else {
                nativeView.map.setMapStatus(update)
            }
        } else {
            _fallbackMapState.update { state ->
                state.copy(
                    center = position,
                    zoom = zoom?.coerceIn(FALLBACK_MAP_MIN_ZOOM, FALLBACK_MAP_MAX_ZOOM) ?: state.zoom
                )
            }
        }
    }

    fun addSignRangeCircle(center: LatLng, radiusMeters: Int) {
        if (isReleased) return
        val nativeView = nativeMapView
        if (nativeView != null) {
            nativeView.map.setMapStatus(MapStatusUpdateFactory.newLatLng(center))
            nativeView.map.addOverlay(
                CircleOptions()
                    .center(center)
                    .radius(radiusMeters)
                    .fillColor(Color.argb(128, 255, 0, 0))
            )
        } else {
            _fallbackMapState.update { state ->
                state.copy(
                    center = center,
                    signRangeCircle = center to radiusMeters
                )
            }
        }
    }

    fun setFavoriteLocations(locations: List<ChaoxingLocation>) {
        if (isReleased) return
        val nativeView = nativeMapView
        val icon = starBitmap
        if (nativeView != null && icon != null) {
            favoriteLocationMarkers.forEach { it.remove() }
            favoriteLocationMarkers.clear()
            locations.forEach { location ->
                favoriteLocationMarkers.add(
                    nativeView.map.addFavoriteLocationMarker(location, icon)
                )
            }
            refreshMarkerTitles()
        } else {
            _fallbackMapState.update { it.copy(favoriteLocations = locations.toList()) }
        }
    }

    fun addFavoriteMarker(location: ChaoxingLocation) {
        if (isReleased) return
        val nativeView = nativeMapView
        val icon = starBitmap
        if (nativeView != null && icon != null) {
            favoriteLocationMarkers.add(
                nativeView.map.addFavoriteLocationMarker(location, icon)
            )
            refreshMarkerTitles()
        } else {
            _fallbackMapState.update { it.copy(favoriteLocations = it.favoriteLocations + location) }
        }
    }

    fun updateFavoriteMarker(target: ChaoxingLocation, updated: ChaoxingLocation) {
        if (isReleased) return
        val nativeView = nativeMapView
        if (nativeView != null) {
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
        } else {
            _fallbackMapState.update { state ->
                state.copy(
                    favoriteLocations = state.favoriteLocations.map { loc ->
                        if (loc.sameCoordinatesAs(target)) updated else loc
                    }
                )
            }
        }
    }

    fun removeFavoriteMarker(target: ChaoxingLocation) {
        if (isReleased) return
        val nativeView = nativeMapView
        if (nativeView != null) {
            favoriteLocationMarkers.removeAll { marker ->
                val isMatch = marker.position.latitude == target.latitude &&
                    marker.position.longitude == target.longitude
                if (isMatch) {
                    marker.remove()
                }
                isMatch
            }
        } else {
            _fallbackMapState.update { state ->
                state.copy(
                    favoriteLocations = state.favoriteLocations.filterNot { it.sameCoordinatesAs(target) }
                )
            }
        }
    }

    fun setLastSignedLocation(location: ChaoxingLocation) {
        if (isReleased) return
        val nativeView = nativeMapView
        if (nativeView != null) {
            val icon = lastSignedLocationBitmap ?: return
            lastSignedLocationMarker?.remove()
            val position = LatLng(location.latitude, location.longitude)
            lastSignedLocationMarker = nativeView.map.addOverlay(
                MarkerOptions()
                    .position(position)
                    .anchor(0.5f, 0.5f)
                    .icon(icon)
                    .extraInfo(Bundle().apply {
                        putString(MARKER_BUNDLE_TYPE, MarkerBundleType.LAST_SIGNED.value)
                    })
            ) as Marker
            refreshMarkerTitles()
        } else {
            _fallbackMapState.update { it.copy(lastSignedLocation = location) }
        }
    }

    fun toggleMapType(): Int {
        if (isReleased) return mapType
        mapType = if (mapType == BaiduMap.MAP_TYPE_NORMAL) {
            BaiduMap.MAP_TYPE_SATELLITE
        } else {
            BaiduMap.MAP_TYPE_NORMAL
        }
        nativeMapView?.map?.mapType = mapType
        _fallbackMapState.update {
            it.copy(isSatelliteMode = mapType == BaiduMap.MAP_TYPE_SATELLITE)
        }
        return mapType
    }

    internal fun updateFallbackViewport(center: LatLng, zoom: Float) {
        if (isReleased) return
        if (!center.latitude.isFinite() || !center.longitude.isFinite() || !zoom.isFinite()) return
        _fallbackMapState.update {
            it.copy(
                center = LatLng(
                    clampMercatorLatitude(center.latitude),
                    clampLongitude(center.longitude)
                ),
                zoom = zoom.coerceIn(FALLBACK_MAP_MIN_ZOOM, FALLBACK_MAP_MAX_ZOOM)
            )
        }
    }

    internal fun zoomFallbackBy(delta: Float) {
        if (isReleased) return
        _fallbackMapState.update {
            it.copy(zoom = (it.zoom + delta).coerceIn(FALLBACK_MAP_MIN_ZOOM, FALLBACK_MAP_MAX_ZOOM))
        }
    }

    internal fun onFallbackMapTapped(position: LatLng) {
        if (isReleased) return
        selectPosition(position)
        onMapClick.invoke(position)
        reverseGeoCode(position)
    }

    internal fun onFallbackFavoriteMarkerTapped(location: ChaoxingLocation) {
        if (isReleased) return
        val position = LatLng(location.latitude, location.longitude)
        selectPosition(position)
        val address = location.address.takeIf { it.isNotBlank() }
        onFavoriteMarkerClick(position, location.label.takeIf { it.isNotBlank() }, address)
        if (address == null) {
            reverseGeoCode(position, pageSize = 2)
        }
    }

    internal fun onFallbackLastSignedTapped(location: ChaoxingLocation) {
        if (isReleased) return
        val position = LatLng(location.latitude, location.longitude)
        selectPosition(position)
        val address = location.address.takeIf { it.isNotBlank() }
        onFavoriteMarkerClick(
            position,
            location.label.takeIf { it.isNotBlank() },
            address
        )
        if (address == null) {
            reverseGeoCode(position, pageSize = 2)
        }
    }

    fun onResume() {
        if (isReleased) return
        runCatching { nativeMapView?.onResume() }
    }

    fun onPause() {
        if (isReleased) return
        runCatching { nativeMapView?.onPause() }
    }

    fun release() {
        if (isReleased) return
        isReleased = true
        runCatching { locationClient?.unRegisterLocationListener(locationListener) }
        runCatching { locationClient?.stop() }
        runCatching {
            geoCoder?.setOnGetGeoCodeResultListener(null)
            geoCoder?.destroy()
        }
        nativeMapView?.let { mapView ->
            runCatching { mapView.map.isMyLocationEnabled = false }
            runCatching { mapView.onPause() }
            runCatching { mapView.onDestroy() }
            runCatching { mapView.removeAllViews() }
        }
        selectedMarker = null
        lastSignedLocationMarker = null
        favoriteLocationMarkers.clear()
        recycleNativeBitmaps()
    }

    private fun recycleNativeBitmaps() {
        runCatching { clickPointBitmap?.recycle() }
        runCatching { starBitmap?.recycle() }
        runCatching { lastSignedLocationBitmap?.recycle() }
        clickPointBitmap = null
        starBitmap = null
        lastSignedLocationBitmap = null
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
        val DEFAULT_CAMPUS_CENTER = LatLng(DEFAULT_CAMPUS_LATITUDE, DEFAULT_CAMPUS_LONGITUDE)
        private const val TAG = "BaiduMapSession"
    }
}
