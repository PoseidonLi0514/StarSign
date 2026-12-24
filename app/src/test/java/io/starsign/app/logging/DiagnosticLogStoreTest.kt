package io.starsign.app.logging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DiagnosticLogStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun appendSealAndCrashSync_persistsAndReadsBack() {
        val store = DiagnosticLogStore(tempFolder.root)
        val event = DiagnosticLogEvent(
            ts = 1798123456789L,
            time = "2026-12-24 23:20:00.000",
            level = "INFO",
            category = "sign",
            subCategory = "sign.location",
            sessionId = "sess_1",
            traceId = "tr_1",
            account = "self:王*明(****5678)",
            message = "位置签到成功"
        )
        store.recordBreadcrumb(event)
        store.appendEvent(event)
        val sealed = store.sealActiveIfNotEmpty()
        assertNotNull(sealed)

        val pendingBatches = store.listPendingBatchFiles()
        assertEquals(1, pendingBatches.size)
        val readBack = store.readBatchEvents(pendingBatches.first())
        assertEquals(1, readBack.size)
        assertEquals("位置签到成功", readBack.first().message)

        val crash = DiagnosticCrashPayload(
            crashId = "crash_unit_1",
            ts = 1798123456800L,
            time = "2026-12-24 23:20:00.011",
            sessionId = "sess_1",
            device = DiagnosticDeviceProfile(installId = "inst123456", model = "TestPhone", sdkInt = 34),
            crashType = "uncaught_exception",
            threadName = "main",
            exceptionSummary = "IllegalStateException: boom",
            stacktrace = "stack...",
            memoryInfo = DiagnosticMemorySnapshot(jvmUsedMb = 20, jvmMaxMb = 256),
            breadcrumbs = store.snapshotBreadcrumbs()
        )
        val crashFile = store.writeCrashSync(crash)
        assertNotNull(crashFile)
        val pendingCrashes = store.listPendingCrashFiles()
        assertEquals(1, pendingCrashes.size)
        val loadedCrash = store.readCrashPayload(pendingCrashes.first())
        assertNotNull(loadedCrash)
        assertEquals("crash_unit_1", loadedCrash!!.crashId)
        assertTrue(loadedCrash.breadcrumbs.single().contains("位置签到成功"))
    }
}
