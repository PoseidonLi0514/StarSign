/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.feature.location

import android.util.Log
import io.starsign.app.logging.DiagnosticLevel
import io.starsign.app.logging.DiagnosticLogger
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLContext
import javax.microedition.khronos.egl.EGLDisplay

internal data class BaiduMapEglProbeResult(
    val isNativeMapSupported: Boolean,
    val branch: String,
    val reason: String,
    val matchedConfigCount: Int = 0
)

/**
 * 百度地图 SDK（8.0.0）原生 OpenGL 渲染线程兼容性预检器。
 *
 * 背景：BaiduMapSDK_Map 8.0.0 的 `RenderControlFactory` 会强制要求 OpenGL ES 3 与 4x MSAA
 * （即使走兜底 `SimpleEGLConfigChooser` 仍硬编码 `EGL_SAMPLE_BUFFERS=1, EGL_SAMPLES=4`），
 * 并在 `EglHelper.start()` 中吞掉 `IllegalArgumentException` 导致 `mEglConfig == null`，
 * 紧接着在 `GLThread` 抛出未捕获的 `RuntimeException: mEglConfig not initialized` 杀死进程
 * （在 iOS 安卓模拟器等虚拟 EGL 驱动上必现）。
 *
 * 本探针在创建 `MapView` 前严格复刻 SDK 实际请求的 EGL 属性做只读探测（绝不调用 `eglTerminate`
 * 影响宿主进程默认 Display），不支持时直接切换为 2D 瓦片兼容地图模式。
 */
internal object BaiduMapEglCompatibility {
    private const val TAG = "BaiduMapEglCompat"

    // 与 javax.microedition.khronos.egl.EGL10 / EGL_KHR_create_context 常量一致
    private const val EGL_OPENGL_ES3_BIT_KHR = 0x0040

    @Volatile
    private var cachedResult: BaiduMapEglProbeResult? = null

    fun probe(): BaiduMapEglProbeResult {
        cachedResult?.let { return it }
        val result = runCatching { probeInternal() }.getOrElse { throwable ->
            Log.w(TAG, "EGL compatibility probe threw unexpectedly, falling back to 2D map", throwable)
            BaiduMapEglProbeResult(
                isNativeMapSupported = false,
                branch = "exception",
                reason = throwable.javaClass.simpleName + ":" + (throwable.message ?: "unknown")
            )
        }
        cachedResult = result
        DiagnosticLogger.logLifecycle(
            subCategory = "lifecycle.map_egl",
            message = if (result.isNativeMapSupported) {
                "百度原生地图 EGL 预检通过 (${result.branch}, configs=${result.matchedConfigCount})"
            } else {
                "百度原生地图 EGL 预检不兼容，自动切换 2D 兼容地图 (${result.branch}: ${result.reason})"
            },
            level = if (result.isNativeMapSupported) DiagnosticLevel.INFO else DiagnosticLevel.WARN,
            fields = mapOf(
                "isNativeMapSupported" to result.isNativeMapSupported,
                "branch" to result.branch,
                "reason" to result.reason,
                "matchedConfigCount" to result.matchedConfigCount
            )
        )
        return result
    }

    private fun probeInternal(): BaiduMapEglProbeResult {
        val egl = EGLContext.getEGL() as? EGL10
            ?: return BaiduMapEglProbeResult(false, "init", "egl10_unavailable")
        val display = egl.eglGetDisplay(EGL10.EGL_DEFAULT_DISPLAY)
        if (display == null || display === EGL10.EGL_NO_DISPLAY) {
            return BaiduMapEglProbeResult(false, "init", "egl_no_display")
        }
        val version = IntArray(2)
        if (!egl.eglInitialize(display, version)) {
            return BaiduMapEglProbeResult(false, "init", "egl_initialize_failed")
        }

        // 1. 复刻 EglConfigUtils.isSupportConfig(8, 8, 8, 8, 24, 8, 1, 4) 判断 SDK 实际进入哪条分支
        val isPrimarySupportedBySdkProbe = hasAnyEglConfig(
            egl = egl,
            display = display,
            configSpec = intArrayOf(
                EGL10.EGL_RED_SIZE, 8,
                EGL10.EGL_GREEN_SIZE, 8,
                EGL10.EGL_BLUE_SIZE, 8,
                EGL10.EGL_ALPHA_SIZE, 8,
                EGL10.EGL_DEPTH_SIZE, 24,
                EGL10.EGL_STENCIL_SIZE, 8,
                EGL10.EGL_SAMPLE_BUFFERS, 1,
                EGL10.EGL_SAMPLES, 4,
                EGL10.EGL_NONE
            )
        )

        val branch: String
        val minDepth: Int
        val minStencil: Int
        if (isPrimarySupportedBySdkProbe) {
            branch = "primary_d24_s8_msaa4_es3"
            minDepth = 24
            minStencil = 8
        } else {
            // 对应 SDK 兜底分支 h$n(true)：依然要求 RGBA8888 + Depth 16 + 4x MSAA + GLES 3
            branch = "fallback_d16_s0_msaa4_es3"
            minDepth = 16
            minStencil = 0
        }

        // 2. 复刻 GLRenderControl$ComponentSizeChooser（含 EGL_OPENGL_ES3_BIT_KHR 与精确 RGBA8888 过滤）
        val actualSpec = intArrayOf(
            EGL10.EGL_RED_SIZE, 8,
            EGL10.EGL_GREEN_SIZE, 8,
            EGL10.EGL_BLUE_SIZE, 8,
            EGL10.EGL_ALPHA_SIZE, 8,
            EGL10.EGL_DEPTH_SIZE, minDepth,
            EGL10.EGL_STENCIL_SIZE, minStencil,
            EGL10.EGL_SAMPLE_BUFFERS, 1,
            EGL10.EGL_SAMPLES, 4,
            EGL10.EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT_KHR,
            EGL10.EGL_NONE
        )

        val numConfig = IntArray(1)
        if (!egl.eglChooseConfig(display, actualSpec, null, 0, numConfig)) {
            return BaiduMapEglProbeResult(false, branch, "eglChooseConfig_count_failed")
        }
        val count = numConfig[0]
        if (count <= 0) {
            return BaiduMapEglProbeResult(false, branch, "no_matching_egl_config", 0)
        }

        val configs = arrayOfNulls<EGLConfig>(count)
        if (!egl.eglChooseConfig(display, actualSpec, configs, count, numConfig)) {
            return BaiduMapEglProbeResult(false, branch, "eglChooseConfig_fetch_failed", count)
        }

        val hasExactMatch = configs.any { config ->
            config != null && matchesExactRgba8888Config(
                egl = egl,
                display = display,
                config = config,
                minDepth = minDepth,
                minStencil = minStencil
            )
        }
        return if (hasExactMatch) {
            BaiduMapEglProbeResult(true, branch, "ok", count)
        } else {
            BaiduMapEglProbeResult(false, branch, "no_exact_rgba8888_config", count)
        }
    }

    private fun hasAnyEglConfig(
        egl: EGL10,
        display: EGLDisplay,
        configSpec: IntArray
    ): Boolean {
        val numConfig = IntArray(1)
        val ok = egl.eglChooseConfig(display, configSpec, null, 0, numConfig)
        return ok && numConfig[0] > 0
    }

    private fun matchesExactRgba8888Config(
        egl: EGL10,
        display: EGLDisplay,
        config: EGLConfig,
        minDepth: Int,
        minStencil: Int
    ): Boolean {
        val value = IntArray(1)
        fun attrib(attr: Int): Int =
            if (egl.eglGetConfigAttrib(display, config, attr, value)) value[0] else 0

        val depth = attrib(EGL10.EGL_DEPTH_SIZE)
        val stencil = attrib(EGL10.EGL_STENCIL_SIZE)
        if (depth < minDepth || stencil < minStencil) return false
        return attrib(EGL10.EGL_RED_SIZE) == 8 &&
            attrib(EGL10.EGL_GREEN_SIZE) == 8 &&
            attrib(EGL10.EGL_BLUE_SIZE) == 8 &&
            attrib(EGL10.EGL_ALPHA_SIZE) == 8
    }
}
