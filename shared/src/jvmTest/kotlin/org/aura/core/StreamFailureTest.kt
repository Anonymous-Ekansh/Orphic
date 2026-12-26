package org.aura.core

import kotlin.test.*

class StreamFailureTest {
    @Test fun noAutomaticRetryOnRestrictionsAndRateLimits() {
        listOf(400, 401, 403, 404, 410, 416, 429, 451, 503).forEach {
            assertFalse(httpFailure(it).retryOnce)
        }
        assertEquals(StreamFailure.Denied, httpFailure(403))
        assertEquals(StreamFailure.Missing, httpFailure(410))
        assertEquals(StreamFailure.Busy, httpFailure(429))
        assertTrue(httpFailure(502).retryOnce)
    }
}
