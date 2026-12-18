package com.handfree.app.data

import org.junit.Assert.*
import org.junit.Test

class AppSettingsTest {
    @Test fun `accepts HTTPS provider base URLs`() {
        assertNull(AppSettings.endpointError("https://api.openai.com/v1"))
        assertNull(AppSettings.endpointError("https://gateway.example.com:8443/openai/v1/"))
    }

    @Test fun `rejects endpoints containing credentials query strings or cleartext`() {
        listOf("http://example.com/v1", "https://user:secret@example.com", "https://example.com?key=secret", "https://example.com/#fragment", "not a URL").forEach {
            assertNotNull(it, AppSettings.endpointError(it))
        }
    }

    @Test fun `configuration requires both a key and a model`() {
        assertFalse(AppSettings().configured)
        assertTrue(AppSettings(apiKey = "example").configured)
        assertFalse(AppSettings(apiKey = "example", model = "").configured)
    }
}
