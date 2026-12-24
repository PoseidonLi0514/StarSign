package io.starsign.app.logging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticLogSanitizerTest {

    @Test
    fun maskDisplayName_masksMiddleCharactersAndTwoCharNames() {
        assertEquals("", DiagnosticLogSanitizer.maskDisplayName(null))
        assertEquals("", DiagnosticLogSanitizer.maskDisplayName("   "))
        assertEquals("王", DiagnosticLogSanitizer.maskDisplayName("王"))
        assertEquals("陈*", DiagnosticLogSanitizer.maskDisplayName("陈明"))
        assertEquals("王*明", DiagnosticLogSanitizer.maskDisplayName("王小明"))
        assertEquals("欧**明", DiagnosticLogSanitizer.maskDisplayName("欧阳小明"))
        assertEquals("A***e", DiagnosticLogSanitizer.maskDisplayName("Alice"))
    }

    @Test
    fun resolveDeviceDisplayLabel_followsAliasThenMaskedAccountThenModel() {
        assertEquals(
            "老王-红米",
            DiagnosticLogSanitizer.resolveDeviceDisplayLabel(
                deviceAlias = " 老王-红米 ",
                rawAccountName = "王小明",
                model = "23013RK75C",
                sdkInt = 34
            )
        )
        assertEquals(
            "王*明",
            DiagnosticLogSanitizer.resolveDeviceDisplayLabel(
                deviceAlias = "",
                rawAccountName = "王小明",
                model = "23013RK75C",
                sdkInt = 34
            )
        )
        assertEquals(
            "陈*",
            DiagnosticLogSanitizer.resolveDeviceDisplayLabel(
                deviceAlias = "   ",
                rawAccountName = "陈明",
                model = "23013RK75C",
                sdkInt = 34
            )
        )
        assertEquals(
            "Redmi_K60_API34",
            DiagnosticLogSanitizer.resolveDeviceDisplayLabel(
                deviceAlias = "",
                rawAccountName = "",
                model = "Redmi K60",
                sdkInt = 34
            )
        )
    }

    @Test
    fun shouldPromptDeviceAlias_stopsAfterThreePromptsOrWhenAliasSet() {
        assertTrue(DiagnosticLogSanitizer.shouldPromptDeviceAlias("", 0))
        assertTrue(DiagnosticLogSanitizer.shouldPromptDeviceAlias("", 1))
        assertTrue(DiagnosticLogSanitizer.shouldPromptDeviceAlias("", 2))
        assertFalse(DiagnosticLogSanitizer.shouldPromptDeviceAlias("", 3))
        assertFalse(DiagnosticLogSanitizer.shouldPromptDeviceAlias("", 5))
        assertFalse(DiagnosticLogSanitizer.shouldPromptDeviceAlias("宿舍1号机", 0))
    }

    @Test
    fun sanitizeUrlAndText_redactsCredentialsAndPhones() {
        val url = "https://passport2.chaoxing.com/fanyalogin?uname=13812345678&password=secret123&activeId=9988"
        val sanitizedUrl = DiagnosticLogSanitizer.sanitizeUrl(url)
        assertFalse(sanitizedUrl.contains("secret123"))
        assertFalse(sanitizedUrl.contains("13812345678"))
        assertTrue(sanitizedUrl.contains("password=<redacted>"))
        assertTrue(sanitizedUrl.contains("uname=****5678"))
        assertTrue(sanitizedUrl.contains("activeId=9988"))

        val rawText = "Cookie: vc3=abcdef12345; _d=99999\nphone=13987654321"
        val sanitizedText = DiagnosticLogSanitizer.sanitizeText(rawText)
        assertFalse(sanitizedText.contains("abcdef12345"))
        assertFalse(sanitizedText.contains("13987654321"))
        assertTrue(sanitizedText.contains("139****4321"))
    }
}
