/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.components

import android.Manifest
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.baidu.mapapi.model.LatLng
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.rememberMultiplePermissionsState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import io.starsign.app.R
import io.starsign.app.data.location.LocationRepository
import io.starsign.app.data.settings.AppTooltipKey
import io.starsign.app.data.settings.TooltipRepository
import io.starsign.app.datastore.ChaoxingLocation
import io.starsign.app.entity.sameCoordinatesAs
import io.starsign.app.feature.location.BaiduMapHost
import io.starsign.app.feature.location.BaiduMapSession
import io.starsign.app.feature.location.BaiduMapSessionConfig
import io.starsign.app.feature.location.LOCATION_ADDRESS_LOADING
import io.starsign.app.feature.location.LOCATION_ADDRESS_UNSPECIFIED
import io.starsign.app.feature.location.LocationPermissionPlaceholder
import io.starsign.app.feature.location.LocationSubmitRejection
import io.starsign.app.feature.location.MapSatelliteToggleFab
import io.starsign.app.feature.location.validateLocationSubmission
import io.starsign.app.utilities.LocalSnackbarHostState
import io.starsign.app.utilities.chaoxingDataStore
import io.starsign.app.utilities.displaySnackbar
import io.starsign.app.utilities.openAppPermissionSettings

@Serializable
object FavoriteLocationSettingDestination

@OptIn(ExperimentalPermissionsApi::class, ExperimentalMaterial3Api::class)
@Composable
fun FavoriteLocationSettingComponent(modifier: Modifier = Modifier) {
    val hapticFeedback = LocalHapticFeedback.current
    val snackbarHost = LocalSnackbarHostState.current
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val locationRepository = remember(context) { LocationRepository(context.chaoxingDataStore) }
    val tooltipRepository = remember(context) { TooltipRepository(context.chaoxingDataStore) }

    var hasRequestedLocationPermission by rememberSaveable { mutableStateOf(false) }
    val locationPermissionsState = rememberMultiplePermissionsState(
        listOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
    ) {
        hasRequestedLocationPermission = true
    }
    if (!locationPermissionsState.allPermissionsGranted) {
        val isPermanentlyDenied =
            hasRequestedLocationPermission && !locationPermissionsState.shouldShowRationale
        LocationPermissionPlaceholder(
            message = if (isPermanentlyDenied) {
                "位置权限已被禁止，请前往系统设置开启位置权限。"
            } else {
                "需要位置权限才能设置收藏的签到位置。"
            },
            buttonText = "授予位置权限",
            onRequestPermission = { locationPermissionsState.launchMultiplePermissionRequest() },
            modifier = modifier,
            isPermanentlyDenied = isPermanentlyDenied,
            onOpenSettings = { context.openAppPermissionSettings() }
        )
        return
    }

    var isShowFavoriteLocationDialog by remember { mutableStateOf(false) }
    val favoriteLocations = remember { mutableStateListOf<ChaoxingLocation>() }
    var isNeedLocationDescribe by remember { mutableStateOf(false) }
    var isReverseGeoCoding by remember { mutableStateOf(false) }
    var isUserLocationRequested by remember { mutableStateOf(false) }
    var clickedPosition by remember { mutableStateOf(LatLng(0.0, 0.0)) }
    var clickedName by remember { mutableStateOf(LOCATION_ADDRESS_UNSPECIFIED) }
    var clickedLabel by remember { mutableStateOf<String?>(null) }

    val mapSession = remember {
        var sessionRef: BaiduMapSession? = null
        BaiduMapSession(
            context = context,
            config = BaiduMapSessionConfig(
                isScaleControlEnabled = false,
                isOverlookingGesturesEnabled = true,
                isLastSignedMarkerEnabled = false
            ),
            onLocationReceived = { location ->
                isUserLocationRequested = false
                val currentPosition = LatLng(location.latitude, location.longitude)
                if (clickedName == LOCATION_ADDRESS_UNSPECIFIED) {
                    isNeedLocationDescribe = false
                    isReverseGeoCoding = false
                    sessionRef?.moveCamera(currentPosition)
                    clickedPosition = currentPosition
                    clickedName = location.addrStr?.removePrefix("中国")?.takeIf { it.isNotBlank() }
                        ?: "自定义位置"
                    clickedLabel = null
                } else {
                    sessionRef?.moveCamera(
                        position = currentPosition,
                        isAnimated = true,
                        zoom = BaiduMapSession.DEFAULT_ZOOM
                    )
                }
            },
            onLocationFailed = { locType ->
                if (isUserLocationRequested) {
                    isUserLocationRequested = false
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.Reject)
                    snackbarHost.displaySnackbar(
                        "定位失败（错误码：$locType），请检查定位服务后重试",
                        coroutineScope
                    )
                }
            },
            onReverseGeoCodeResult = { result ->
                isReverseGeoCoding = false
                val firstPoi = result.poiList?.firstOrNull()?.name?.takeIf { it.isNotBlank() }
                val resolvedAddress = result.address?.takeIf { it.isNotBlank() }
                    ?: firstPoi
                    ?: clickedLabel?.takeIf { it.isNotBlank() }
                    ?: "自定义位置"
                if (isNeedLocationDescribe) {
                    clickedName = resolvedAddress
                    isNeedLocationDescribe = false
                } else {
                    clickedName = resolvedAddress
                    clickedLabel = firstPoi ?: "自定义位置"
                }
            },
            onReverseGeoCodeFailed = {
                isReverseGeoCoding = false
                isNeedLocationDescribe = false
                if (clickedName == LOCATION_ADDRESS_LOADING ||
                    clickedName == LOCATION_ADDRESS_UNSPECIFIED ||
                    clickedName.isBlank()
                ) {
                    clickedName = clickedLabel?.takeIf { it.isNotBlank() } ?: "自定义位置"
                }
                snackbarHost.displaySnackbar("获取位置描述失败，已使用默认名称", coroutineScope)
            },
            onMapClick = { position ->
                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                isNeedLocationDescribe = false
                isReverseGeoCoding = true
                clickedPosition = position
                clickedName = LOCATION_ADDRESS_LOADING
                clickedLabel = null
            },
            onMapPoiClick = { poi ->
                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                clickedPosition = poi.position
                clickedName = poi.name
                clickedLabel = poi.name
                isNeedLocationDescribe = true
                isReverseGeoCoding = true
            },
            onFavoriteMarkerClick = { position, label, address ->
                clickedPosition = position
                clickedLabel = label
                if (address == null) {
                    isNeedLocationDescribe = true
                    isReverseGeoCoding = true
                    clickedName = LOCATION_ADDRESS_LOADING
                } else {
                    isNeedLocationDescribe = false
                    isReverseGeoCoding = false
                    clickedName = address
                }
            },
            onMarkerDragged = { position ->
                hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                isNeedLocationDescribe = false
                isReverseGeoCoding = true
                clickedPosition = position
                clickedName = LOCATION_ADDRESS_LOADING
                clickedLabel = null
            }
        ).also { sessionRef = it }
    }

    LaunchedEffect(mapSession) {
        mapSession.requestCurrentLocation()
        val loadedFavorites = locationRepository.readFavoriteLocations()
        favoriteLocations.clear()
        favoriteLocations.addAll(loadedFavorites)
        mapSession.setFavoriteLocations(loadedFavorites)
    }

    if (isShowFavoriteLocationDialog) {
        FavoriteLocationSettingDialog(
            favoriteLocations = favoriteLocations.toList(),
            onDismiss = { isShowFavoriteLocationDialog = false },
            onSelectLocation = { target ->
                val position = LatLng(target.latitude, target.longitude)
                isNeedLocationDescribe = false
                isReverseGeoCoding = false
                clickedPosition = position
                clickedName = target.address
                clickedLabel = target.label
                mapSession.selectPosition(position, animateZoom = BaiduMapSession.DEFAULT_ZOOM)
            },
            onUpdateLocation = { target, newLabel, newAddress ->
                val updated = target.toBuilder()
                    .setLabel(newLabel)
                    .setAddress(newAddress)
                    .build()
                val index = favoriteLocations.indexOfFirst { it.sameCoordinatesAs(target) }
                if (index >= 0) {
                    favoriteLocations[index] = updated
                }
                if (target.sameCoordinatesAs(clickedPosition.latitude, clickedPosition.longitude)) {
                    isReverseGeoCoding = false
                    mapSession.cancelPendingReverseGeoCode()
                    clickedName = newAddress
                    clickedLabel = newLabel
                }
                mapSession.updateFavoriteMarker(target, updated)
                coroutineScope.launch(Dispatchers.IO) {
                    locationRepository.updateFavoriteLocation(target, newLabel, newAddress)
                }
            },
            onDeleteLocation = { target ->
                favoriteLocations.removeAll { it.sameCoordinatesAs(target) }
                mapSession.removeFavoriteMarker(target)
                coroutineScope.launch(Dispatchers.IO) {
                    locationRepository.removeFavoriteLocation(target)
                }
            },
            selectedLocation = favoriteLocations.find {
                it.sameCoordinatesAs(clickedPosition.latitude, clickedPosition.longitude)
            }
        )
    }

    Column(modifier = modifier) {
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(6.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "经度: ${"%.5f".format(clickedPosition.longitude)}, 纬度: ${
                        "%.5f".format(clickedPosition.latitude)
                    }",
                    maxLines = 1
                )
                Text(
                    "位置: $clickedName",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .zIndex(1f)
                    .padding(22.dp)
            ) {
                val satelliteTooltipState = rememberTooltipState(isPersistent = true)
                LaunchedEffect(Unit) {
                    if (!tooltipRepository.isLearnt(AppTooltipKey.MAP_SUPPORT_NORMAL_SATELLITE_SWITCH)) {
                        satelliteTooltipState.show()
                    }
                }

                FloatingActionButton(onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    isShowFavoriteLocationDialog = true
                }) {
                    Icon(
                        painterResource(R.drawable.ic_map_pinned),
                        contentDescription = "管理收藏的签到位置"
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
                FloatingActionButton(onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    val rejection = validateLocationSubmission(
                        hasSelectedPosition = true,
                        latitude = clickedPosition.latitude,
                        longitude = clickedPosition.longitude,
                        address = clickedName,
                        isReverseGeoCoding = isReverseGeoCoding
                    )
                    if (rejection != null) {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.Reject)
                        snackbarHost.displaySnackbar(
                            when (rejection) {
                                LocationSubmitRejection.RESOLVING_ADDRESS -> "正在解析位置地址，请稍候"
                                LocationSubmitRejection.NO_SELECTED_POSITION,
                                LocationSubmitRejection.INVALID_ADDRESS -> "请先点击地图选择要收藏的位置"
                            },
                            coroutineScope
                        )
                        return@FloatingActionButton
                    }
                    if (favoriteLocations.any {
                            it.sameCoordinatesAs(clickedPosition.latitude, clickedPosition.longitude)
                        }
                    ) {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.Reject)
                        snackbarHost.displaySnackbar("该位置已经收藏过了", coroutineScope)
                        return@FloatingActionButton
                    }
                    val newFavoriteLocation = ChaoxingLocation.newBuilder()
                        .setAddress(clickedName)
                        .setLabel(clickedLabel ?: clickedName)
                        .setLatitude(clickedPosition.latitude)
                        .setLongitude(clickedPosition.longitude)
                        .build()
                    favoriteLocations.add(newFavoriteLocation)
                    mapSession.addFavoriteMarker(newFavoriteLocation)
                    coroutineScope.launch(Dispatchers.IO) {
                        locationRepository.addFavoriteLocation(newFavoriteLocation)
                    }
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.Confirm)
                    snackbarHost.displaySnackbar("已添加收藏位置：$clickedName", coroutineScope)
                }) {
                    Icon(
                        painterResource(R.drawable.ic_map_pin_check_inside),
                        contentDescription = "添加收藏位置",
                        modifier = Modifier.size(36.dp)
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
                MapSatelliteToggleFab(
                    tooltipState = satelliteTooltipState,
                    onDismissTooltip = {
                        coroutineScope.launch(Dispatchers.IO) {
                            tooltipRepository.markLearnt(
                                AppTooltipKey.MAP_SUPPORT_NORMAL_SATELLITE_SWITCH
                            )
                        }
                    },
                    onToggleMapType = { mapSession.toggleMapType() }
                )

                Spacer(modifier = Modifier.height(8.dp))
                FloatingActionButton(onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                    isUserLocationRequested = true
                    mapSession.requestCurrentLocation()
                }) {
                    Icon(
                        painterResource(R.drawable.ic_locate_fixed),
                        contentDescription = "定位"
                    )
                }
            }
            BaiduMapHost(
                session = mapSession,
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(0f)
            )
        }
    }
}
