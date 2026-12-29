/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.feature.location

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.util.Log
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isUnspecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.baidu.mapapi.model.LatLng
import io.starsign.app.datastore.ChaoxingLocation
import io.starsign.app.utilities.MARKER_TITLE_VISIBLE_ZOOM
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Cache
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin

internal data class FallbackMapState(
    val center: LatLng = BaiduMapSession.DEFAULT_CAMPUS_CENTER,
    val zoom: Float = DEFAULT_CAMPUS_ZOOM,
    val isSatelliteMode: Boolean = false,
    val selectedPosition: LatLng? = null,
    val myLocation: LatLng? = null,
    val signRangeCircle: Pair<LatLng, Int>? = null,
    val favoriteLocations: List<ChaoxingLocation> = emptyList(),
    val lastSignedLocation: ChaoxingLocation? = null
)

private data class TileKey(
    val layer: FallbackTileLayer,
    val z: Int,
    val x: Int,
    val y: Int
)

/**
 * 兼容 2D 瓦片加载器：使用 OkHttp 磁盘缓存（24MB）+ 内存 LRU 缓存（16MB），
 * 不依赖 OpenGL/EGL，在任意支持 Compose 2D 绘制的真机或模拟器上均可稳定出图。
 */
private object FallbackMapTileLoader {
    private const val TAG = "FallbackMapTileLoader"
    private const val TILE_MEMORY_CACHE_KB = 16 * 1024
    private const val TILE_DISK_CACHE_BYTES = 24L * 1024L * 1024L
    private const val FAILURE_RETRY_COOLDOWN_MS = 10_000L
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    private val memoryCache = object : LruCache<TileKey, ImageBitmap>(TILE_MEMORY_CACHE_KB) {
        override fun sizeOf(key: TileKey, value: ImageBitmap): Int {
            val bytes = value.width.toLong() * value.height.toLong() * 4L
            return (bytes / 1024L).toInt().coerceAtLeast(1)
        }
    }

    private val inFlight = ConcurrentHashMap.newKeySet<TileKey>()
    private val failedTimestamps = ConcurrentHashMap<TileKey, Long>()

    @Volatile
    private var httpClient: OkHttpClient? = null

    private fun getOrCreateClient(context: Context): OkHttpClient {
        httpClient?.let { return it }
        return synchronized(this) {
            httpClient ?: OkHttpClient.Builder()
                .connectTimeout(6, TimeUnit.SECONDS)
                .readTimeout(8, TimeUnit.SECONDS)
                .cache(
                    Cache(
                        directory = File(context.applicationContext.cacheDir, "fallback_map_tiles"),
                        maxSize = TILE_DISK_CACHE_BYTES
                    )
                )
                .build()
                .also { httpClient = it }
        }
    }

    fun getCached(key: TileKey): ImageBitmap? = memoryCache.get(key)

    fun shouldRequest(key: TileKey): Boolean {
        if (memoryCache.get(key) != null) return false
        if (inFlight.contains(key)) return false
        val lastFailedAt = failedTimestamps[key]
        if (lastFailedAt != null &&
            SystemClock.elapsedRealtime() - lastFailedAt < FAILURE_RETRY_COOLDOWN_MS
        ) {
            return false
        }
        return true
    }

    suspend fun loadTile(context: Context, key: TileKey): Boolean {
        if (memoryCache.get(key) != null) return false
        if (!inFlight.add(key)) return false
        return try {
            val bitmap = withContext(Dispatchers.IO) {
                runCatching {
                    val request = Request.Builder()
                        .url(buildAmapTileUrl(key.layer, key.z, key.x, key.y))
                        .header("User-Agent", USER_AGENT)
                        .build()
                    getOrCreateClient(context).newCall(request).execute().use { response ->
                        if (!response.isSuccessful) return@runCatching null
                        val bytes = response.body.bytes()
                        if (bytes.isEmpty()) return@runCatching null
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                    }
                }.onFailure { throwable ->
                    if (throwable is CancellationException) throw throwable
                    Log.d(TAG, "Tile load failed for $key: ${throwable.message}")
                }.getOrNull()
            }
            if (bitmap != null) {
                failedTimestamps.remove(key)
                memoryCache.put(key, bitmap)
                true
            } else {
                failedTimestamps[key] = SystemClock.elapsedRealtime()
                false
            }
        } finally {
            inFlight.remove(key)
        }
    }
}

/**
 * 纯 Compose Canvas 实现的 2D 兼容地图视图。
 * 当设备/模拟器的 EGL 驱动无法满足百度原生 MapView 要求时自动启用，完整支持：
 * - 单指拖动、双指缩放、双击放大与左下角 +/- 按钮缩放（适配模拟器触控）
 * - 点击地图选点（精确转换回 BD-09 坐标并触发反地理编码）、点击收藏点/上次签到点快速选中
 * - 平面图/卫星图（含路网地名叠加层）切换、签到范围圆、定位蓝点、收藏星标与名称气泡
 */
@Composable
internal fun FallbackTileMapView(
    session: BaiduMapSession,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val state by session.fallbackMapState.collectAsState()

    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var tileRevision by remember { mutableIntStateOf(0) }

    val tileSizePx = remember(density) { (256.dp.value * density.density).toDouble() }
    val hitRadiusPx = remember(density) { 28.dp.value * density.density }

    val latestState by rememberUpdatedState(state)
    val latestViewportSize by rememberUpdatedState(viewportSize)

    val layers = remember(state.isSatelliteMode) {
        if (state.isSatelliteMode) {
            listOf(FallbackTileLayer.AMAP_SATELLITE_BASE, FallbackTileLayer.AMAP_SATELLITE_LABEL)
        } else {
            listOf(FallbackTileLayer.AMAP_NORMAL)
        }
    }

    val visibleRange = remember(
        state.center,
        state.zoom,
        viewportSize,
        tileSizePx
    ) {
        if (viewportSize.width <= 0 || viewportSize.height <= 0) {
            null
        } else {
            computeVisibleTileRange(
                centerLat = state.center.latitude,
                centerLon = state.center.longitude,
                zoom = state.zoom,
                viewportWidthPx = viewportSize.width.toFloat(),
                viewportHeightPx = viewportSize.height.toFloat(),
                tileSizePx = tileSizePx
            )
        }
    }

    // 异步拉取当前视口内缺失的瓦片，每张就绪后触发重绘
    LaunchedEffect(visibleRange, layers) {
        val range = visibleRange ?: return@LaunchedEffect
        val keys = buildList {
            for (layer in layers) {
                for (tx in range.minTileX..range.maxTileX) {
                    for (ty in range.minTileY..range.maxTileY) {
                        val key = TileKey(layer, range.tileZoom, tx, ty)
                        if (FallbackMapTileLoader.shouldRequest(key)) {
                            add(key)
                        }
                    }
                }
            }
        }
        keys.forEach { key ->
            launch {
                val loaded = FallbackMapTileLoader.loadTile(context, key)
                if (loaded) {
                    tileRevision++
                }
            }
        }
    }

    val labelTextPaint = remember(density) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.parseColor("#1F2937")
            textSize = 11.5f * density.density
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
    }
    val labelBgPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.argb(235, 255, 255, 255)
            style = Paint.Style.FILL
        }
    }
    val labelBorderPaint = remember(density) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.argb(90, 15, 23, 42)
            style = Paint.Style.STROKE
            strokeWidth = 1f * density.density
        }
    }

    Box(
        modifier = modifier
            .background(Color(0xFFF2EFE9))
            .onSizeChanged { viewportSize = it }
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(tileSizePx) {
                    detectTransformGestures { centroid, pan, zoomChange, _ ->
                        val size = latestViewportSize
                        if (size.width <= 0 || size.height <= 0) return@detectTransformGestures
                        if (centroid.isUnspecified || !centroid.x.isFinite() || !centroid.y.isFinite()) {
                            return@detectTransformGestures
                        }
                        if (!pan.x.isFinite() || !pan.y.isFinite()) {
                            return@detectTransformGestures
                        }
                        val current = latestState
                        val (nextCenter, nextZoom) = applyMapTransformGesture(
                            centerLat = current.center.latitude,
                            centerLon = current.center.longitude,
                            zoom = current.zoom,
                            centroidX = centroid.x,
                            centroidY = centroid.y,
                            panX = pan.x,
                            panY = pan.y,
                            zoomChange = zoomChange,
                            viewportWidthPx = size.width.toFloat(),
                            viewportHeightPx = size.height.toFloat(),
                            tileSizePx = tileSizePx
                        )
                        session.updateFallbackViewport(
                            center = LatLng(nextCenter.latitude, nextCenter.longitude),
                            zoom = nextZoom
                        )
                    }
                }
                .pointerInput(tileSizePx, hitRadiusPx) {
                    detectTapGestures(
                        onTap = { offset ->
                            val size = latestViewportSize
                            if (size.width <= 0 || size.height <= 0) return@detectTapGestures
                            val current = latestState
                            val widthF = size.width.toFloat()
                            val heightF = size.height.toFloat()

                            // 1. 优先命中收藏点星标
                            val hitFavorite = current.favoriteLocations
                                .mapNotNull { loc ->
                                    val (sx, sy) = bd09ToScreenPoint(
                                        targetLat = loc.latitude,
                                        targetLon = loc.longitude,
                                        centerLat = current.center.latitude,
                                        centerLon = current.center.longitude,
                                        zoom = current.zoom,
                                        viewportWidthPx = widthF,
                                        viewportHeightPx = heightF,
                                        tileSizePx = tileSizePx
                                    )
                                    val dist = hypot(offset.x - sx, offset.y - sy)
                                    if (dist <= hitRadiusPx) loc to dist else null
                                }
                                .minByOrNull { it.second }
                                ?.first
                            if (hitFavorite != null) {
                                session.onFallbackFavoriteMarkerTapped(hitFavorite)
                                return@detectTapGestures
                            }

                            // 2. 次优先命中“上次签到的位置”标记
                            current.lastSignedLocation?.let { lastSigned ->
                                val (sx, sy) = bd09ToScreenPoint(
                                    targetLat = lastSigned.latitude,
                                    targetLon = lastSigned.longitude,
                                    centerLat = current.center.latitude,
                                    centerLon = current.center.longitude,
                                    zoom = current.zoom,
                                    viewportWidthPx = widthF,
                                    viewportHeightPx = heightF,
                                    tileSizePx = tileSizePx
                                )
                                if (hypot(offset.x - sx, offset.y - sy) <= hitRadiusPx) {
                                    session.onFallbackLastSignedTapped(lastSigned)
                                    return@detectTapGestures
                                }
                            }

                            // 3. 普通点击地图选点（精确换算为 BD-09）
                            val tapped = screenPointToBd09(
                                screenX = offset.x,
                                screenY = offset.y,
                                centerLat = current.center.latitude,
                                centerLon = current.center.longitude,
                                zoom = current.zoom,
                                viewportWidthPx = widthF,
                                viewportHeightPx = heightF,
                                tileSizePx = tileSizePx
                            )
                            session.onFallbackMapTapped(LatLng(tapped.latitude, tapped.longitude))
                        },
                        onDoubleTap = { offset ->
                            val size = latestViewportSize
                            if (size.width <= 0 || size.height <= 0) return@detectTapGestures
                            val current = latestState
                            val (nextCenter, nextZoom) = applyMapTransformGesture(
                                centerLat = current.center.latitude,
                                centerLon = current.center.longitude,
                                zoom = current.zoom,
                                centroidX = offset.x,
                                centroidY = offset.y,
                                panX = 0f,
                                panY = 0f,
                                zoomChange = 2f,
                                viewportWidthPx = size.width.toFloat(),
                                viewportHeightPx = size.height.toFloat(),
                                tileSizePx = tileSizePx
                            )
                            session.updateFallbackViewport(
                                center = LatLng(nextCenter.latitude, nextCenter.longitude),
                                zoom = nextZoom
                            )
                        }
                    )
                }
        ) {
            // 读取 tileRevision 确保异步瓦片下载完成后触发 Canvas 重绘
            @Suppress("UNUSED_VARIABLE")
            val currentRevision = tileRevision

            val range = visibleRange ?: return@Canvas
            val widthF = size.width
            val heightF = size.height
            val halfW = widthF / 2.0
            val halfH = heightF / 2.0

            // 1. 绘制瓦片图层（缺失时尝试用上一缩放层级父瓦片平滑占位，避免缩放闪烁白屏）
            for (layer in layers) {
                for (tx in range.minTileX..range.maxTileX) {
                    val left = tx * range.renderedTileSizePx - range.centerWorldX + halfW
                    val right = left + range.renderedTileSizePx
                    val dstX = floor(left).toInt()
                    val dstW = (ceil(right).toInt() - dstX).coerceAtLeast(1)

                    for (ty in range.minTileY..range.maxTileY) {
                        val top = ty * range.renderedTileSizePx - range.centerWorldY + halfH
                        val bottom = top + range.renderedTileSizePx
                        val dstY = floor(top).toInt()
                        val dstH = (ceil(bottom).toInt() - dstY).coerceAtLeast(1)

                        val key = TileKey(layer, range.tileZoom, tx, ty)
                        val tileBitmap = FallbackMapTileLoader.getCached(key)
                        if (tileBitmap != null) {
                            drawImage(
                                image = tileBitmap,
                                dstOffset = IntOffset(dstX, dstY),
                                dstSize = IntSize(dstW, dstH)
                            )
                        } else {
                            drawParentTileFallbackIfCached(
                                layer = layer,
                                z = range.tileZoom,
                                tx = tx,
                                ty = ty,
                                dstOffset = IntOffset(dstX, dstY),
                                dstSize = IntSize(dstW, dstH)
                            )
                            if (layer != FallbackTileLayer.AMAP_SATELLITE_LABEL) {
                                drawRect(
                                    color = Color(0x14000000),
                                    topLeft = Offset(dstX.toFloat(), dstY.toFloat()),
                                    size = androidx.compose.ui.geometry.Size(dstW.toFloat(), dstH.toFloat()),
                                    style = Stroke(width = 1f)
                                )
                            }
                        }
                    }
                }
            }

            // 2. 绘制老师设定的签到范围圆
            state.signRangeCircle?.let { (circleCenter, radiusMeters) ->
                val (cx, cy) = bd09ToScreenPoint(
                    targetLat = circleCenter.latitude,
                    targetLon = circleCenter.longitude,
                    centerLat = state.center.latitude,
                    centerLon = state.center.longitude,
                    zoom = state.zoom,
                    viewportWidthPx = widthF,
                    viewportHeightPx = heightF,
                    tileSizePx = tileSizePx
                )
                val radiusPx = metersToScreenRadiusPx(
                    radiusMeters = radiusMeters.toDouble(),
                    latitude = circleCenter.latitude,
                    zoom = state.zoom,
                    tileSizePx = tileSizePx
                )
                if (radiusPx > 1f) {
                    drawCircle(
                        color = Color(0x44FF3B30),
                        radius = radiusPx,
                        center = Offset(cx, cy)
                    )
                    drawCircle(
                        color = Color(0xCCFF3B30),
                        radius = radiusPx,
                        center = Offset(cx, cy),
                        style = Stroke(width = 2.dp.toPx())
                    )
                }
            }

            // 3. 绘制当前定位蓝点
            state.myLocation?.let { myLoc ->
                val (mx, my) = bd09ToScreenPoint(
                    targetLat = myLoc.latitude,
                    targetLon = myLoc.longitude,
                    centerLat = state.center.latitude,
                    centerLon = state.center.longitude,
                    zoom = state.zoom,
                    viewportWidthPx = widthF,
                    viewportHeightPx = heightF,
                    tileSizePx = tileSizePx
                )
                drawCircle(
                    color = Color(0x332563EB),
                    radius = 16.dp.toPx(),
                    center = Offset(mx, my)
                )
                drawCircle(
                    color = Color.White,
                    radius = 7.dp.toPx(),
                    center = Offset(mx, my)
                )
                drawCircle(
                    color = Color(0xFF2563EB),
                    radius = 5.dp.toPx(),
                    center = Offset(mx, my)
                )
            }

            val showTitles = state.zoom >= MARKER_TITLE_VISIBLE_ZOOM

            // 4. 绘制上次签到位置标记
            state.lastSignedLocation?.let { lastSigned ->
                val (lx, ly) = bd09ToScreenPoint(
                    targetLat = lastSigned.latitude,
                    targetLon = lastSigned.longitude,
                    centerLat = state.center.latitude,
                    centerLon = state.center.longitude,
                    zoom = state.zoom,
                    viewportWidthPx = widthF,
                    viewportHeightPx = heightF,
                    tileSizePx = tileSizePx
                )
                drawCircle(
                    color = Color.White,
                    radius = 11.dp.toPx(),
                    center = Offset(lx, ly)
                )
                drawCircle(
                    color = Color(0xFF3B82F6),
                    radius = 9.dp.toPx(),
                    center = Offset(lx, ly)
                )
                drawCircle(
                    color = Color.White,
                    radius = 3.2.dp.toPx(),
                    center = Offset(lx, ly)
                )
                if (showTitles) {
                    drawMarkerLabelChip(
                        text = "上次签到的位置",
                        anchorX = lx,
                        anchorTopY = ly + 14.dp.toPx(),
                        textPaint = labelTextPaint,
                        bgPaint = labelBgPaint,
                        borderPaint = labelBorderPaint
                    )
                }
            }

            // 5. 绘制收藏位置星标
            state.favoriteLocations.forEach { fav ->
                val (fx, fy) = bd09ToScreenPoint(
                    targetLat = fav.latitude,
                    targetLon = fav.longitude,
                    centerLat = state.center.latitude,
                    centerLon = state.center.longitude,
                    zoom = state.zoom,
                    viewportWidthPx = widthF,
                    viewportHeightPx = heightF,
                    tileSizePx = tileSizePx
                )
                drawFavoriteStarMarker(center = Offset(fx, fy))
                if (showTitles) {
                    drawMarkerLabelChip(
                        text = fav.label.ifBlank { "收藏点" },
                        anchorX = fx,
                        anchorTopY = fy + 14.dp.toPx(),
                        textPaint = labelTextPaint,
                        bgPaint = labelBgPaint,
                        borderPaint = labelBorderPaint
                    )
                }
            }

            // 6. 绘制当前选中的位置大头针
            state.selectedPosition?.let { selected ->
                val (sx, sy) = bd09ToScreenPoint(
                    targetLat = selected.latitude,
                    targetLon = selected.longitude,
                    centerLat = state.center.latitude,
                    centerLon = state.center.longitude,
                    zoom = state.zoom,
                    viewportWidthPx = widthF,
                    viewportHeightPx = heightF,
                    tileSizePx = tileSizePx
                )
                drawSelectedPinMarker(tip = Offset(sx, sy))
            }
        }

        // 左上角轻提示：标明当前处于兼容 2D 地图模式，避免误以为原地图加载异常
        Surface(
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
            shape = RoundedCornerShape(16.dp),
            tonalElevation = 2.dp,
            shadowElevation = 2.dp,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(12.dp)
        ) {
            Text(
                text = "兼容地图模式 · 点选即可定位",
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }

        // 左下角缩放与回到南校区按钮，方便模拟器单指/鼠标操作
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 16.dp, bottom = 22.dp)
        ) {
            SmallFloatingActionButton(
                onClick = { session.zoomFallbackBy(1f) },
                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                contentColor = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(40.dp)
            ) {
                Text("+", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
            SmallFloatingActionButton(
                onClick = { session.zoomFallbackBy(-1f) },
                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                contentColor = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(40.dp)
            ) {
                Text("−", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

private fun DrawScope.drawParentTileFallbackIfCached(
    layer: FallbackTileLayer,
    z: Int,
    tx: Int,
    ty: Int,
    dstOffset: IntOffset,
    dstSize: IntSize
) {
    if (z <= FALLBACK_MAP_MIN_TILE_ZOOM) return
    val parentKey = TileKey(layer, z - 1, tx ushr 1, ty ushr 1)
    val parentBitmap = FallbackMapTileLoader.getCached(parentKey) ?: return
    val halfW = (parentBitmap.width / 2).coerceAtLeast(1)
    val halfH = (parentBitmap.height / 2).coerceAtLeast(1)
    val srcX = if ((tx and 1) == 1) halfW else 0
    val srcY = if ((ty and 1) == 1) halfH else 0
    drawImage(
        image = parentBitmap,
        srcOffset = IntOffset(srcX, srcY),
        srcSize = IntSize(halfW, halfH),
        dstOffset = dstOffset,
        dstSize = dstSize
    )
}

private fun DrawScope.drawFavoriteStarMarker(center: Offset) {
    val outerBgRadius = 12.dp.toPx()
    val starOuterRadius = 7.dp.toPx()
    val starInnerRadius = 3.2.dp.toPx()

    drawCircle(
        color = Color.White,
        radius = outerBgRadius,
        center = center
    )
    drawCircle(
        color = Color(0xFFF59E0B),
        radius = outerBgRadius - 2.dp.toPx(),
        center = center
    )

    val path = Path()
    for (i in 0 until 10) {
        val angleRad = Math.toRadians(-90.0 + i * 36.0)
        val r = if (i % 2 == 0) starOuterRadius else starInnerRadius
        val x = center.x + (cos(angleRad) * r).toFloat()
        val y = center.y + (sin(angleRad) * r).toFloat()
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    drawPath(path = path, color = Color.White)
}

private fun DrawScope.drawSelectedPinMarker(tip: Offset) {
    val headRadius = 11.dp.toPx()
    val pinHeight = 30.dp.toPx()
    val headCenter = Offset(tip.x, tip.y - pinHeight + headRadius)

    // 底部轻投影
    drawCircle(
        color = Color(0x33000000),
        radius = 5.dp.toPx(),
        center = tip
    )

    // 水滴形针体
    val tailPath = Path().apply {
        moveTo(tip.x, tip.y)
        lineTo(headCenter.x - headRadius * 0.82f, headCenter.y + headRadius * 0.45f)
        lineTo(headCenter.x + headRadius * 0.82f, headCenter.y + headRadius * 0.45f)
        close()
    }
    drawPath(tailPath, color = Color(0xFFE11D48))
    drawCircle(
        color = Color.White,
        radius = headRadius + 1.5.dp.toPx(),
        center = headCenter
    )
    drawCircle(
        color = Color(0xFFE11D48),
        radius = headRadius,
        center = headCenter
    )
    drawCircle(
        color = Color.White,
        radius = 4.dp.toPx(),
        center = headCenter
    )
}

private fun DrawScope.drawMarkerLabelChip(
    text: String,
    anchorX: Float,
    anchorTopY: Float,
    textPaint: Paint,
    bgPaint: Paint,
    borderPaint: Paint
) {
    val displayText = if (text.length > 14) text.take(13) + "…" else text
    val textWidth = textPaint.measureText(displayText)
    val metrics = textPaint.fontMetrics
    val textHeight = metrics.descent - metrics.ascent
    val padH = 6.dp.toPx()
    val padV = 3.dp.toPx()
    val rect = RectF(
        anchorX - textWidth / 2f - padH,
        anchorTopY,
        anchorX + textWidth / 2f + padH,
        anchorTopY + textHeight + padV * 2f
    )
    val radius = 6.dp.toPx()
    val nativeCanvas = drawContext.canvas.nativeCanvas
    nativeCanvas.drawRoundRect(rect, radius, radius, bgPaint)
    nativeCanvas.drawRoundRect(rect, radius, radius, borderPaint)
    val baseline = rect.top + padV - metrics.ascent
    nativeCanvas.drawText(displayText, anchorX, baseline, textPaint)
}
