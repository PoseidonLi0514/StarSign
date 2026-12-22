package org.aquamarine5.brainspark.chaoxingsignfaker.api

import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Response
import org.aquamarine5.brainspark.chaoxingsignfaker.utilities.SignRouteDebugLogger
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

fun HttpUrl.toOriginSignHost(): HttpUrl =
    if (host == ChaoxingSignRoute.HOST_DATA_XXT)
        newBuilder().host(ChaoxingSignRoute.HOST_ORIGIN).build()
    else this

class ChaoxingSignRoute(
    private val ownerLabel: String = "unknown",
    private val poolId: String = "unknown"
) : Interceptor {
    companion object {
        const val HOST_ORIGIN = "mobilelearn.chaoxing.com"
        const val HOST_DATA_XXT = "data-xxt.aichaoxing.com"

        private fun isPreSendConnectionFailure(ioe: IOException): Boolean =
            ioe is UnknownHostException ||
                ioe is ConnectException ||
                ioe is NoRouteToHostException ||
                ioe is SSLException
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val originalHost = request.url.host
        if (originalHost != HOST_ORIGIN && originalHost != HOST_DATA_XXT) {
            return chain.proceed(request)
        }

        val reqId = SignRouteDebugLogger.nextRequestId()
        val path = request.url.encodedPath
        val queryKeys = request.url.queryParameterNames.joinToString(",")
        val directRequest = request.newBuilder()
            .url(request.url.toOriginSignHost())
            .removeHeader("Host")
            .build()
        val fallbackRequest = request.newBuilder()
            .url(directRequest.url.newBuilder().host(HOST_DATA_XXT).build())
            .header("Host", HOST_ORIGIN)
            .build()

        SignRouteDebugLogger.log(
            "ROUTE_REQ",
            "id=$reqId owner=$ownerLabel pool=$poolId method=${request.method} " +
                "origHost=$originalHost path=$path queryKeys=[$queryKeys] strategy=direct_first"
        )

        val directStartNs = System.nanoTime()
        val directResult = runCatching { chain.proceed(directRequest) }
        val directElapsedMs = (System.nanoTime() - directStartNs) / 1_000_000L
        val directFailure = directResult.exceptionOrNull()
        if (directFailure == null) {
            val response = directResult.getOrThrow()
            SignRouteDebugLogger.log(
                "ROUTE_DIRECT_OK",
                "id=$reqId owner=$ownerLabel pool=$poolId target=$HOST_ORIGIN path=$path " +
                    "code=${response.code} protocol=${response.protocol} elapsedMs=$directElapsedMs"
            )
            return response
        }

        val isCanceled = chain.call().isCanceled()
        val isIoFailure = directFailure is IOException
        val isPreSendFailure = isIoFailure && isPreSendConnectionFailure(directFailure)
        val isShouldFallback = isIoFailure && !isCanceled
        SignRouteDebugLogger.log(
            "ROUTE_DIRECT_FAIL",
            "id=$reqId owner=$ownerLabel pool=$poolId target=$HOST_ORIGIN path=$path " +
                "elapsedMs=$directElapsedMs isCanceled=$isCanceled isPreSend=$isPreSendFailure " +
                "willFallback=$isShouldFallback err=${directFailure.javaClass.simpleName}:${directFailure.message}"
        )
        if (!isShouldFallback) {
            throw directFailure
        }

        val fallbackStartNs = System.nanoTime()
        val fallbackResult = runCatching { chain.proceed(fallbackRequest) }
        val fallbackElapsedMs = (System.nanoTime() - fallbackStartNs) / 1_000_000L
        val fallbackFailure = fallbackResult.exceptionOrNull()
        if (fallbackFailure != null) {
            SignRouteDebugLogger.log(
                "ROUTE_FALLBACK_FAIL",
                "id=$reqId owner=$ownerLabel pool=$poolId target=$HOST_DATA_XXT hostHeader=$HOST_ORIGIN " +
                    "path=$path elapsedMs=$fallbackElapsedMs err=${fallbackFailure.javaClass.simpleName}:${fallbackFailure.message}"
            )
            throw fallbackFailure
        }

        val fallbackResponse = fallbackResult.getOrThrow()
        SignRouteDebugLogger.log(
            "ROUTE_FALLBACK_OK",
            "id=$reqId owner=$ownerLabel pool=$poolId target=$HOST_DATA_XXT hostHeader=$HOST_ORIGIN " +
                "path=$path code=${fallbackResponse.code} protocol=${fallbackResponse.protocol} elapsedMs=$fallbackElapsedMs"
        )
        return fallbackResponse
    }
}
