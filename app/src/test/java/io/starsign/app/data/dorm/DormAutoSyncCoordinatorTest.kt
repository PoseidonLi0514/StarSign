package io.starsign.app.data.dorm

import androidx.datastore.core.DataStore
import io.starsign.app.datastore.ChaoxingAnalysis
import io.starsign.app.datastore.ChaoxingLoginSession
import io.starsign.app.datastore.ChaoxingSignFakerDataStore
import io.starsign.app.datastore.DormLocalState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class DormAutoSyncCoordinatorTest {

    private class InMemoryDataStore(initial: ChaoxingSignFakerDataStore) :
        DataStore<ChaoxingSignFakerDataStore> {
        private val state = MutableStateFlow(initial)
        override val data: Flow<ChaoxingSignFakerDataStore> = state
        override suspend fun updateData(
            transform: suspend (t: ChaoxingSignFakerDataStore) -> ChaoxingSignFakerDataStore
        ): ChaoxingSignFakerDataStore {
            val next = transform(state.value)
            state.value = next
            return next
        }
    }

    private fun activeStore(
        phone: String = "13800000001",
        ownerPhone: String = phone,
        password: String = "pwd1"
    ): InMemoryDataStore {
        val key = DormCrypto.encodeRoomKey(DormCrypto.generateRoomKey())
        return InMemoryDataStore(
            ChaoxingSignFakerDataStore.newBuilder()
                .setLoginSession(
                    ChaoxingLoginSession.newBuilder()
                        .setPhoneNumber(phone)
                        .setPassword(password)
                        .setName("测试成员")
                        .build()
                )
                .setDormState(
                    DormLocalState.newBuilder()
                        .setDormId("dorm_0123456789abcdef01234567")
                        .setMemberId("mem_1234567890abcdef")
                        .setAuthSecret("secret_value_at_least_16_chars")
                        .setMembershipStatus(DormRules.STATUS_ACTIVE)
                        .setRoomKeyB64(key)
                        .setOwnerPhoneNumber(ownerPhone)
                        .build()
                )
                .build()
        )
    }

    @Test
    fun `throttles pulls with monotonic clock and caches one-shot notice without subscribers`() = runBlocking {
        val fakeClock = AtomicLong(1_000L)
        val pullCount = AtomicInteger(0)
        val gateway = object : DormSyncGateway {
            override val isServerConfigured: Boolean = true
            override suspend fun syncIfChanged(): DormRefreshOutcome {
                val n = pullCount.incrementAndGet()
                return DormRefreshOutcome(
                    isNotModified = false,
                    noticeMessage = "后台通知 #$n"
                )
            }
            override suspend fun uploadSelfAccountIfDirty(): Boolean = false
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val coordinator = DormAutoSyncCoordinator(
                dataStore = activeStore(),
                repository = gateway,
                scope = scope,
                clockMs = { fakeClock.get() }
            )

            // 首次触发立即拉取，且在无订阅者时将一次性 notice 暂存至 pendingNotice
            coordinator.onAppForeground()
            delay(100L)
            assertEquals(1, pullCount.get())
            assertEquals("后台通知 #1", coordinator.consumePendingNotice())
            assertNull(coordinator.consumePendingNotice())

            // 节流窗口内（30 秒内）再次触发应被忽略
            fakeClock.addAndGet(10_000L)
            coordinator.onAppForeground()
            delay(80L)
            assertEquals(1, pullCount.get())

            // 超过节流窗口后可再次拉取
            fakeClock.addAndGet(25_000L)
            coordinator.onAppForeground()
            delay(100L)
            assertEquals(2, pullCount.get())

            // markPullCompletedNow 应刷新节流窗口
            fakeClock.addAndGet(2_000L)
            coordinator.markPullCompletedNow()
            fakeClock.addAndGet(3_000L)
            coordinator.onDormScreenVisible()
            delay(80L)
            assertEquals(2, pullCount.get())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `syncEvents uses DROP_OLDEST so subscriber receives latest outcome`() = runBlocking {
        val fakeClock = AtomicLong(10_000L)
        val pullIndex = AtomicInteger(0)
        val gateway = object : DormSyncGateway {
            override val isServerConfigured: Boolean = true
            override suspend fun syncIfChanged(): DormRefreshOutcome {
                val n = pullIndex.incrementAndGet()
                return DormRefreshOutcome(myMemberId = "mem_$n")
            }
            override suspend fun uploadSelfAccountIfDirty(): Boolean = false
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val coordinator = DormAutoSyncCoordinator(
                dataStore = activeStore(),
                repository = gateway,
                scope = scope,
                clockMs = { fakeClock.get() }
            )

            val received = mutableListOf<String>()
            val collector = launch(Dispatchers.Unconfined) {
                coordinator.syncEvents.collect { received.add(it.myMemberId) }
            }

            coordinator.triggerPull(reason = "t1", isForce = true)
            delay(80L)
            coordinator.triggerPull(reason = "t2", isForce = true)
            delay(80L)

            assertEquals(listOf("mem_1", "mem_2"), received)
            collector.cancel()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `observer debounces local credential changes and blocks upload on account mismatch`() = runBlocking {
        val store = activeStore(phone = "13800000001", ownerPhone = "13800000001", password = "pwd1")
        val uploadCount = AtomicInteger(0)
        val gateway = object : DormSyncGateway {
            override val isServerConfigured: Boolean = true
            override suspend fun syncIfChanged(): DormRefreshOutcome = DormRefreshOutcome(isNotModified = true)
            override suspend fun uploadSelfAccountIfDirty(): Boolean {
                uploadCount.incrementAndGet()
                return true
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val coordinator = DormAutoSyncCoordinator(
                dataStore = store,
                repository = gateway,
                scope = scope
            )
            coordinator.ensureStarted()

            // 短时间内连续两次改密应被 1.5s 防抖合并为 1 次上报
            delay(100L)
            store.updateData { cur ->
                cur.toBuilder().setLoginSession(cur.loginSession.toBuilder().setPassword("pwd2").build()).build()
            }
            delay(200L)
            store.updateData { cur ->
                cur.toBuilder().setLoginSession(cur.loginSession.toBuilder().setPassword("pwd3").build()).build()
            }

            delay(1_900L)
            assertEquals(1, uploadCount.get())

            // 切换到错配主账号后，即使改密也不应触发自动上报
            store.updateData { cur ->
                cur.toBuilder().setLoginSession(
                    cur.loginSession.toBuilder().setPhoneNumber("13999998888").setPassword("pwd4").build()
                ).build()
            }
            delay(1_800L)
            assertEquals(1, uploadCount.get())
            assertTrue(store.data.first().loginSession.phoneNumber == "13999998888")
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `observer debounces local sign stats changes and emits syncEvents`() = runBlocking {
        val store = activeStore()
        val statsUploadCount = AtomicInteger(0)
        val emittedEpochs = mutableListOf<Long>()
        val gateway = object : DormSyncGateway {
            override val isServerConfigured: Boolean = true
            override suspend fun syncIfChanged(): DormRefreshOutcome = DormRefreshOutcome(isNotModified = true)
            override suspend fun uploadSelfAccountIfDirty(): Boolean = false
            override suspend fun uploadSelfStatsIfDirty(): DormRefreshOutcome {
                val n = statsUploadCount.incrementAndGet()
                return DormRefreshOutcome(
                    remoteState = DormMeStateResponse(
                        status = DormRules.STATUS_ACTIVE,
                        dorm = DormSummaryDto(
                            dormId = "dorm_0123456789abcdef01234567",
                            membershipEpoch = n.toLong()
                        )
                    ),
                    isPreserveAccountSyncStatuses = true
                )
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val coordinator = DormAutoSyncCoordinator(
                dataStore = store,
                repository = gateway,
                scope = scope
            )
            val collector = launch {
                coordinator.syncEvents.collect { outcome ->
                    outcome.remoteState?.dorm?.membershipEpoch?.let { emittedEpochs.add(it) }
                }
            }
            coordinator.ensureStarted()

            // 短时间内批量代签连续触发多次统计递增，应被 2 秒防抖合并为 1 次上报
            delay(100L)
            store.updateData { cur ->
                cur.toBuilder().setAnalysis(
                    ChaoxingAnalysis.newBuilder().setLocationSign(2).setOtherUserSign(1).build()
                ).build()
            }
            delay(200L)
            store.updateData { cur ->
                cur.toBuilder().setAnalysis(
                    ChaoxingAnalysis.newBuilder().setLocationSign(4).setOtherUserSign(3).build()
                ).build()
            }

            delay(2_400L)
            assertEquals(1, statsUploadCount.get())
            assertEquals(listOf(1L), emittedEpochs)
            collector.cancel()
        } finally {
            scope.cancel()
        }
    }
}
