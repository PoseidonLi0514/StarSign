package io.starsign.app.logging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Proxy

class DiagnosticLogUploaderTest {

    @Test
    fun configuredUploader_bypassesSystemHttpProxyWithNoProxy() {
        val uploader = DiagnosticLogUploader(
            endpoint = "https://127.0.0.1:52235/",
            uploadToken = "dummy-test-token",
            certPem = TEST_SELF_SIGNED_CERT_PEM
        )

        assertTrue(uploader.isConfigured)
        assertEquals(Proxy.NO_PROXY, uploader.configuredProxy)
    }

    @Test
    fun missingOrInvalidCert_marksUploaderAsNotConfigured() {
        val missingEndpoint = DiagnosticLogUploader(
            endpoint = "",
            uploadToken = "dummy-test-token",
            certPem = TEST_SELF_SIGNED_CERT_PEM
        )
        assertFalse(missingEndpoint.isConfigured)
        assertNull(missingEndpoint.configuredProxy)

        val invalidCert = DiagnosticLogUploader(
            endpoint = "https://127.0.0.1:52235",
            uploadToken = "dummy-test-token",
            certPem = "not-a-pem-cert"
        )
        assertFalse(invalidCert.isConfigured)
        assertNull(invalidCert.configuredProxy)
    }

    private companion object {
        // 仅用于单测的本地回环自签测试证书（CN=127.0.0.1，不含真实服务端密钥或公网地址）
        private val TEST_SELF_SIGNED_CERT_PEM = """
            -----BEGIN CERTIFICATE-----
            MIIBSzCB8aADAgECAhRSFuvCEk0YFDmL5j1k3mCUIxIP1DAKBggqhkjOPQQDAjAU
            MRIwEAYDVQQDDAkxMjcuMC4wLjEwHhcNMjUwMTAxMDAwMDAwWhcNMzUwMTAxMDAw
            MDAwWjAUMRIwEAYDVQQDDAkxMjcuMC4wLjEwWTATBgcqhkjOPQIBBggqhkjOPQMB
            BwNCAARuwrbMfpGlh7+h1KVoYX2QkAd889mEENuJ52fM5OTYasDhjkx3QKyUcpNP
            BvNVtsCcNRCPpoOVuz4LnGx7neIuoyEwHzAMBgNVHRMBAf8EAjAAMA8GA1UdEQQI
            MAaHBH8AAAEwCgYIKoZIzj0EAwIDSQAwRgIhANgsRe5/wUD0uxqZ92kxf6r9JFWM
            0swUDqvpUO3TV9U/AiEA8ljM7b7/JWezN09QFE723ERQKVmJoVqU5iytauCddeo=
            -----END CERTIFICATE-----
        """.trimIndent()
    }
}
