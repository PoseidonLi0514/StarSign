/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.utilities

import android.content.Context
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import kotlinx.coroutines.flow.first
import org.aquamarine5.brainspark.chaoxingsignfaker.datastore.ChaoxingSignFakerDataStore

/**
 * 纯本地签到次数统计器。
 * 所有统计数据仅读写本地 Proto DataStore，不向任何外部服务器上传或拉取排行榜数据。
 */
object ChaoxingAnalyser {

    data class MutableStateAnalyser(
        val photoSignCount: MutableState<Int> = mutableIntStateOf(0),
        val gestureSignCount: MutableState<Int> = mutableIntStateOf(0),
        val locationSignCount: MutableState<Int> = mutableIntStateOf(0),
        val qrcodeSignCount: MutableState<Int> = mutableIntStateOf(0),
        val clickSignCount: MutableState<Int> = mutableIntStateOf(0),
        val otherUserSignCount: MutableState<Int> = mutableIntStateOf(0),
        val passwordSignCount: MutableState<Int> = mutableIntStateOf(0),
        val isLoaded: MutableState<Boolean> = mutableStateOf(false)
    ) {
        companion object {
            val Saver = listSaver(
                save = { analyser ->
                    listOf(
                        analyser.photoSignCount.value,
                        analyser.gestureSignCount.value,
                        analyser.locationSignCount.value,
                        analyser.qrcodeSignCount.value,
                        analyser.clickSignCount.value,
                        analyser.otherUserSignCount.value,
                        if (analyser.isLoaded.value) 1 else 0,
                        analyser.passwordSignCount.value
                    )
                },
                restore = { values ->
                    MutableStateAnalyser(
                        photoSignCount = mutableIntStateOf(values[0]),
                        gestureSignCount = mutableIntStateOf(values[1]),
                        locationSignCount = mutableIntStateOf(values[2]),
                        qrcodeSignCount = mutableIntStateOf(values[3]),
                        clickSignCount = mutableIntStateOf(values[4]),
                        otherUserSignCount = mutableIntStateOf(values[5]),
                        isLoaded = mutableStateOf(values[6] == 1),
                        passwordSignCount = mutableIntStateOf(values[7])
                    )
                }
            )
        }
    }

    private val mutableAnalyser = MutableStateAnalyser()

    suspend fun onPhotoSignEvent(context: Context, isOtherUser: Boolean = false) {
        context.chaoxingDataStore.updateData { datastore ->
            val nextPhoto = datastore.analysis.photoSign + 1
            val nextOther = datastore.analysis.otherUserSign + if (isOtherUser) 1 else 0
            mutableAnalyser.photoSignCount.value = nextPhoto
            if (isOtherUser) mutableAnalyser.otherUserSignCount.value = nextOther
            datastore.toBuilder()
                .setAnalysis(
                    datastore.analysis.toBuilder()
                        .setPhotoSign(nextPhoto)
                        .setOtherUserSign(nextOther)
                )
                .build()
        }
    }

    suspend fun onLocationSignEvent(context: Context, isOtherUser: Boolean = false) {
        context.chaoxingDataStore.updateData { datastore ->
            val nextLocation = datastore.analysis.locationSign + 1
            val nextOther = datastore.analysis.otherUserSign + if (isOtherUser) 1 else 0
            mutableAnalyser.locationSignCount.value = nextLocation
            if (isOtherUser) mutableAnalyser.otherUserSignCount.value = nextOther
            datastore.toBuilder()
                .setAnalysis(
                    datastore.analysis.toBuilder()
                        .setLocationSign(nextLocation)
                        .setOtherUserSign(nextOther)
                )
                .build()
        }
    }

    suspend fun onQRCodeSignEvent(context: Context, isOtherUser: Boolean = false) {
        context.chaoxingDataStore.updateData { datastore ->
            val nextQrCode = datastore.analysis.qrcodeSign + 1
            val nextOther = datastore.analysis.otherUserSign + if (isOtherUser) 1 else 0
            mutableAnalyser.qrcodeSignCount.value = nextQrCode
            if (isOtherUser) mutableAnalyser.otherUserSignCount.value = nextOther
            datastore.toBuilder()
                .setAnalysis(
                    datastore.analysis.toBuilder()
                        .setQrcodeSign(nextQrCode)
                        .setOtherUserSign(nextOther)
                )
                .build()
        }
    }

    suspend fun onPasswordSignEvent(context: Context, isOtherUser: Boolean = false) {
        context.chaoxingDataStore.updateData { datastore ->
            val nextPassword = datastore.analysis.passwordSign + 1
            val nextOther = datastore.analysis.otherUserSign + if (isOtherUser) 1 else 0
            mutableAnalyser.passwordSignCount.value = nextPassword
            if (isOtherUser) mutableAnalyser.otherUserSignCount.value = nextOther
            datastore.toBuilder()
                .setAnalysis(
                    datastore.analysis.toBuilder()
                        .setPasswordSign(nextPassword)
                        .setOtherUserSign(nextOther)
                )
                .build()
        }
    }

    suspend fun onGestureSignEvent(context: Context, isOtherUser: Boolean = false) {
        context.chaoxingDataStore.updateData { datastore ->
            val nextGesture = datastore.analysis.gestureSign + 1
            val nextOther = datastore.analysis.otherUserSign + if (isOtherUser) 1 else 0
            mutableAnalyser.gestureSignCount.value = nextGesture
            if (isOtherUser) mutableAnalyser.otherUserSignCount.value = nextOther
            datastore.toBuilder()
                .setAnalysis(
                    datastore.analysis.toBuilder()
                        .setGestureSign(nextGesture)
                        .setOtherUserSign(nextOther)
                )
                .build()
        }
    }

    suspend fun onClickSignEvent(context: Context, isOtherUser: Boolean = false) {
        context.chaoxingDataStore.updateData { datastore ->
            val nextClick = datastore.analysis.clickSign + 1
            val nextOther = datastore.analysis.otherUserSign + if (isOtherUser) 1 else 0
            mutableAnalyser.clickSignCount.value = nextClick
            if (isOtherUser) mutableAnalyser.otherUserSignCount.value = nextOther
            datastore.toBuilder()
                .setAnalysis(
                    datastore.analysis.toBuilder()
                        .setClickSign(nextClick)
                        .setOtherUserSign(nextOther)
                )
                .build()
        }
    }

    fun createStateAnalyser(): MutableStateAnalyser {
        return mutableAnalyser
    }

    suspend fun setupStateAnalyser(context: Context): MutableStateAnalyser {
        return setupStateAnalyser(context.chaoxingDataStore.data.first())
    }

    fun setupStateAnalyser(datastore: ChaoxingSignFakerDataStore): MutableStateAnalyser {
        datastore.analysis.apply {
            mutableAnalyser.passwordSignCount.value = passwordSign
            mutableAnalyser.photoSignCount.value = photoSign
            mutableAnalyser.gestureSignCount.value = gestureSign
            mutableAnalyser.locationSignCount.value = locationSign
            mutableAnalyser.qrcodeSignCount.value = qrcodeSign
            mutableAnalyser.clickSignCount.value = clickSign
            mutableAnalyser.otherUserSignCount.value = otherUserSign
            mutableAnalyser.isLoaded.value = true
        }
        return mutableAnalyser
    }
}
