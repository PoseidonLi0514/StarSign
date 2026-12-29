/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.components

import android.Manifest
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RichTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.baidu.mapapi.model.CoordUtil
import com.baidu.mapapi.model.LatLng
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.rememberMultiplePermissionsState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import io.starsign.app.R
import io.starsign.app.data.location.LocationRepository
import io.starsign.app.data.settings.AppTooltipKey
import io.starsign.app.data.settings.TooltipRepository
import io.starsign.app.data.settings.isLearnt
import io.starsign.app.datastore.ChaoxingLocation
import io.starsign.app.entity.ChaoxingLocationDetailEntity
import io.starsign.app.entity.ChaoxingLocationSignEntity
import io.starsign.app.entity.sameCoordinatesAs
import io.starsign.app.feature.location.BaiduMapHost
import io.starsign.app.feature.location.BaiduMapSession
import io.starsign.app.feature.location.BaiduMapSessionConfig
import io.starsign.app.feature.location.LOCATION_ADDRESS_LOADING
import io.starsign.app.feature.location.LOCATION_ADDRESS_UNSPECIFIED
import io.starsign.app.feature.location.LocationPermissionPlaceholder
import io.starsign.app.feature.location.LocationSubmitRejection
import io.starsign.app.feature.location.MapSatelliteToggleFab
import io.starsign.app.feature.location.calculateHaversineDistanceMeters
import io.starsign.app.feature.location.isValidMapCoordinate
import io.starsign.app.feature.location.validateLocationSubmission
import io.starsign.app.utilities.LocalSnackbarHostState
import io.starsign.app.utilities.chaoxingDataStore
import io.starsign.app.utilities.displaySnackbar
import io.starsign.app.utilities.openAppPermissionSettings

@OptIn(ExperimentalPermissionsApi::class, ExperimentalMaterial3Api::class)
@Composable
fun GetLocationComponent(
    locationInfo: ChaoxingLocationDetailEntity? = null,
    classId: Int,
    confirmButtonText: @Composable () -> Unit,
    submissionSessionKey: Any = Unit,
    onLocationResult: (ChaoxingLocationSignEntity) -> Unit
) {
    val hapticFeedback = LocalHapticFeedback.current
    val snackbarHost = LocalSnackbarHostState.current
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val locationRepository = remember(context) { LocationRepository(context.chaoxingDataStore) }
    val tooltipRepository = remember(context) { TooltipRepository(context.chaoxingDataStore) }

    var isShowDialog by remember { mutableStateOf(false) }
    var dialogLongitude by remember { mutableStateOf("") }
    var dialogLatitude by remember { mutableStateOf("") }
    var dialogAddress by remember { mutableStateOf("") }
    var dialogOriginalName by remember { mutableStateOf("") }
    var isLocationResultSubmitted by remember(submissionSessionKey) { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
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
            val allPermissionsRevoked =
                locationPermissionsState.permissions.size ==
                    locationPermissionsState.revokedPermissions.size
            val isPermanentlyDenied =
                hasRequestedLocationPermission && !locationPermissionsState.shouldShowRationale
            val textToShow = when {
                isPermanentlyDenied -> "位置权限已被禁止，请前往系统设置开启精准位置权限。"
                !allPermissionsRevoked -> "我们需要更加精确的位置信息。"
                locationPermissionsState.shouldShowRationale -> "我们真的需要你的位置信息。"
                else -> "我们需要你的位置信息。"
            }
            val buttonText = if (!allPermissionsRevoked) {
                "授予精准位置权限"
            } else {
                "授予位置权限"
            }
            LocationPermissionPlaceholder(
                message = textToShow,
                buttonText = buttonText,
                onRequestPermission = { locationPermissionsState.launchMultiplePermissionRequest() },
                isPermanentlyDenied = isPermanentlyDenied,
                onOpenSettings = { context.openAppPermissionSettings() }
            )
            return@Column
        }

        val targetRange = remember(locationInfo) {
            locationInfo?.takeIf { it.isAvailable() }?.locationRange
        }
        val targetCenter = remember(locationInfo) {
            locationInfo?.takeIf { it.isAvailable() }?.let { info ->
                val latitude = info.latitude
                val longitude = info.longitude
                if (latitude != null && longitude != null) LatLng(latitude, longitude) else null
            }
        }
        var isNeedLocationDescribe by remember { mutableStateOf(false) }
        var isReverseGeoCoding by remember { mutableStateOf(false) }
        var hasAppliedInitialLocation by remember { mutableStateOf(false) }
        var isUserLocationRequested by remember { mutableStateOf(false) }
        var clickedPosition by remember { mutableStateOf(LatLng(0.0, 0.0)) }
        var clickedName by remember { mutableStateOf(LOCATION_ADDRESS_UNSPECIFIED) }
        var clickedLabel by remember { mutableStateOf<String?>(null) }
        var isShowFavoriteLocationDialog by remember { mutableStateOf(false) }
        val favoriteLocations = remember { mutableStateListOf<ChaoxingLocation>() }
        var rememberedSignedLocation by remember { mutableStateOf<ChaoxingLocation?>(null) }

        val mapSession = remember {
            var sessionRef: BaiduMapSession? = null
            BaiduMapSession(
                context = context,
                config = BaiduMapSessionConfig(
                    isScaleControlEnabled = true,
                    isOverlookingGesturesEnabled = false,
                    isLastSignedMarkerEnabled = true
                ),
                onLocationReceived = { location ->
                    val session = sessionRef ?: return@BaiduMapSession
                    val isExplicitLocate = isUserLocationRequested
                    isUserLocationRequested = false
                    if (!isExplicitLocate && !hasAppliedInitialLocation && !session.hasSelectedMarker) {
                        hasAppliedInitialLocation = true
                        isNeedLocationDescribe = false
                        isReverseGeoCoding = false
                        val remembered = rememberedSignedLocation
                        val initialPosition = remembered?.let {
                            LatLng(it.latitude, it.longitude)
                        } ?: LatLng(location.latitude, location.longitude)
                        session.moveCamera(initialPosition)
                        clickedPosition = initialPosition
                        clickedName = remembered?.address
                            ?: location.addrStr?.removePrefix("中国")?.takeIf { it.isNotBlank() }
                            ?: "自定义位置"
                        clickedLabel = remembered?.label
                    } else {
                        hasAppliedInitialLocation = true
                        session.moveCamera(
                            position = LatLng(location.latitude, location.longitude),
                            isAnimated = true,
                            zoom = BaiduMapSession.DEFAULT_ZOOM
                        )
                    }
                },
                onLocationFailed = { locType ->
                    val isExplicitLocate = isUserLocationRequested
                    isUserLocationRequested = false
                    if (isExplicitLocate) {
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
                    clickedName = result.address?.takeIf { it.isNotBlank() }
                        ?: firstPoi
                        ?: clickedLabel?.takeIf { it.isNotBlank() }
                        ?: "自定义位置"
                    if (isNeedLocationDescribe) {
                        clickedLabel = clickedLabel ?: firstPoi ?: "自定义位置"
                        isNeedLocationDescribe = false
                    } else {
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
            ).also { session ->
                sessionRef = session
                if (targetCenter != null && targetRange != null) {
                    session.addSignRangeCircle(targetCenter, targetRange)
                }
                session.requestCurrentLocation()
            }
        }

        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(6.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    buildAnnotatedString {
                        withStyle(
                            SpanStyle(
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold
                            )
                        ) {
                            append("经度: ")
                        }
                        append("%.5f, ".format(clickedPosition.longitude))
                        withStyle(
                            SpanStyle(
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold
                            )
                        ) {
                            append("纬度: ")
                        }
                        append("%.5f".format(clickedPosition.latitude))
                    },
                    maxLines = 1,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "位置: $clickedName",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )
            }
            Button(
                onClick = {
                    if (isLocationResultSubmitted) return@Button
                    val rejection = validateLocationSubmission(
                        hasSelectedPosition = mapSession.hasSelectedMarker,
                        latitude = clickedPosition.latitude,
                        longitude = clickedPosition.longitude,
                        address = clickedName,
                        isReverseGeoCoding = isReverseGeoCoding
                    )
                    if (rejection != null) {
                        val message = when (rejection) {
                            LocationSubmitRejection.NO_SELECTED_POSITION -> "请先点击地图选择位置"
                            LocationSubmitRejection.RESOLVING_ADDRESS -> "正在解析位置地址，请稍候"
                            LocationSubmitRejection.INVALID_ADDRESS -> "请等待位置地址解析完成或手动填写地址"
                        }
                        snackbarHost.displaySnackbar(message, coroutineScope)
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.Reject)
                        return@Button
                    }
                    if (targetRange != null && targetCenter != null) {
                        val distanceMeters = runCatching {
                            CoordUtil.getDistance(
                                CoordUtil.ll2point(clickedPosition),
                                CoordUtil.ll2point(targetCenter)
                            )
                        }.getOrElse {
                            calculateHaversineDistanceMeters(
                                clickedPosition.latitude,
                                clickedPosition.longitude,
                                targetCenter.latitude,
                                targetCenter.longitude
                            )
                        }
                        if (distanceMeters > targetRange) {
                            snackbarHost.displaySnackbar("位置超出范围", coroutineScope)
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.Reject)
                            return@Button
                        }
                    }
                    isLocationResultSubmitted = true
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.Confirm)
                    onLocationResult(
                        ChaoxingLocationSignEntity(
                            clickedPosition.latitude,
                            clickedPosition.longitude,
                            clickedName
                        )
                    )
                },
                enabled = !isLocationResultSubmitted,
                modifier = Modifier.width(80.dp)
            ) {
                confirmButtonText()
            }
        }

        if (isShowDialog) {
            ManualLocationCoordinateDialog(
                longitude = dialogLongitude,
                latitude = dialogLatitude,
                address = dialogAddress,
                onLongitudeChange = { dialogLongitude = it },
                onLatitudeChange = { dialogLatitude = it },
                onAddressChange = { dialogAddress = it },
                onDismiss = { isShowDialog = false },
                onConfirm = { newPosition ->
                    clickedPosition = newPosition
                    isNeedLocationDescribe = false
                    mapSession.selectPosition(
                        newPosition,
                        animateZoom = BaiduMapSession.DEFAULT_ZOOM
                    )
                    if (dialogAddress == dialogOriginalName) {
                        clickedLabel = null
                        clickedName = LOCATION_ADDRESS_LOADING
                        isReverseGeoCoding = true
                        mapSession.reverseGeoCode(newPosition)
                    } else {
                        clickedName = dialogAddress.trim().ifBlank { "自定义位置" }
                        isReverseGeoCoding = false
                    }
                    isShowDialog = false
                }
            )
        }

        LaunchedEffect(mapSession, classId) {
            val loadedFavorites = locationRepository.readFavoriteLocations()
            favoriteLocations.clear()
            favoriteLocations.addAll(loadedFavorites)
            mapSession.setFavoriteLocations(loadedFavorites)

            val remembered = locationRepository.readRememberedLocation(classId)
            rememberedSignedLocation = remembered
            remembered?.let { last ->
                val rememberedPosition = LatLng(last.latitude, last.longitude)
                mapSession.setLastSignedLocation(last)
                if (!mapSession.hasSelectedMarker) {
                    mapSession.moveCamera(rememberedPosition, isAnimated = true)
                    clickedPosition = rememberedPosition
                    clickedName = last.address
                    clickedLabel = last.label
                }
            }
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

        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .zIndex(1f)
                    .padding(22.dp)
            ) {
                val satelliteTooltipState = rememberTooltipState(isPersistent = true)
                val favoriteLocationTooltipState = rememberTooltipState(isPersistent = true)
                LaunchedEffect(Unit) {
                    val learnt = tooltipRepository.readLearntTooltips()
                    if (!learnt.isLearnt(AppTooltipKey.MAP_SUPPORT_NORMAL_SATELLITE_SWITCH)) {
                        satelliteTooltipState.show()
                    } else if (!learnt.isLearnt(AppTooltipKey.SUPPORT_FAVORITE_LOCATION)) {
                        favoriteLocationTooltipState.show()
                    }
                }
                TooltipBox(
                    onDismissRequest = {},
                    positionProvider = TooltipDefaults.rememberTooltipPositionProvider(
                        TooltipAnchorPosition.Start,
                        spacingBetweenTooltipAndAnchor = 12.dp
                    ),
                    hasAction = true,
                    tooltip = {
                        RichTooltip(
                            maxWidth = 200.dp,
                            caretShape = TooltipDefaults.caretShape(DpSize(14.dp, 7.dp))
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                                modifier = Modifier.padding(2.dp, 6.dp, 0.dp, 6.dp)
                            ) {
                                Text(
                                    "现在可以收藏常用的签到位置了。",
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = {
                                        hapticFeedback.performHapticFeedback(
                                            HapticFeedbackType.ContextClick
                                        )
                                        favoriteLocationTooltipState.dismiss()
                                        coroutineScope.launch(Dispatchers.IO) {
                                            tooltipRepository.markLearnt(
                                                AppTooltipKey.SUPPORT_FAVORITE_LOCATION
                                            )
                                        }
                                    },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        painterResource(R.drawable.ic_x),
                                        contentDescription = "关闭提示"
                                    )
                                }
                            }
                        }
                    },
                    state = favoriteLocationTooltipState
                ) {
                    FloatingActionButton(onClick = {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                        isShowFavoriteLocationDialog = true
                    }) {
                        Icon(
                            painterResource(R.drawable.ic_map_pinned),
                            contentDescription = "管理收藏的签到位置"
                        )
                    }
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
                    val initialCoordinate = if (
                        isValidMapCoordinate(clickedPosition.latitude, clickedPosition.longitude)
                    ) {
                        clickedPosition
                    } else {
                        BaiduMapSession.DEFAULT_CAMPUS_CENTER
                    }
                    dialogLongitude = initialCoordinate.longitude.toString()
                    dialogLatitude = initialCoordinate.latitude.toString()
                    dialogAddress = clickedName
                    dialogOriginalName = clickedName
                    isShowDialog = true
                }) {
                    Icon(
                        painterResource(R.drawable.ic_edit),
                        contentDescription = "修改备注"
                    )
                }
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

@Composable
private fun ManualLocationCoordinateDialog(
    longitude: String,
    latitude: String,
    address: String,
    onLongitudeChange: (String) -> Unit,
    onLatitudeChange: (String) -> Unit,
    onAddressChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: (LatLng) -> Unit
) {
    val hapticFeedback = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()
    SnackbarAlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            val dialogSnackbarHost = LocalSnackbarHostState.current
            Button(onClick = {
                val parsedLongitude = longitude.toDoubleOrNull()
                val parsedLatitude = latitude.toDoubleOrNull()
                if (parsedLongitude == null || parsedLatitude == null ||
                    parsedLongitude !in -180.0..180.0 || parsedLatitude !in -90.0..90.0
                ) {
                    dialogSnackbarHost.displaySnackbar("请输入有效的经纬度", coroutineScope)
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.Reject)
                    return@Button
                }
                hapticFeedback.performHapticFeedback(HapticFeedbackType.Confirm)
                onConfirm(LatLng(parsedLatitude, parsedLongitude))
            }) {
                Text("OK")
            }
        },
        text = { _ ->
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TextField(
                        value = longitude,
                        onValueChange = onLongitudeChange,
                        label = { Text("经度") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    TextField(
                        value = latitude,
                        onValueChange = onLatitudeChange,
                        label = { Text("纬度") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                TextField(
                    value = address,
                    onValueChange = onAddressChange,
                    label = { Text("位置描述") }
                )
                Spacer(modifier = Modifier.height(3.dp))
                CommonCardTip(
                    icon = R.drawable.ic_info,
                    containerColor = Color(83, 83, 83),
                    text = {
                        Text(
                            buildAnnotatedString {
                                append("位置描述和选择的签到位置")
                                withStyle(style = SpanStyle(fontWeight = FontWeight.Bold)) {
                                    append("无关")
                                }
                                append("，并不会影响签到范围的判断，理论上位置描述可以随便填写，但老师会直接看到你填写的位置描述。")
                            },
                            color = Color.White,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.W500,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                )
            }
        }
    )
}
