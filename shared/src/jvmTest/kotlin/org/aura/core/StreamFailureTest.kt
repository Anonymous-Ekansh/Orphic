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
        assertEquals(StreamFailure.Timeout, httpFailure(504))
        assertTrue(httpFailure(502).retryOnce)
    }

    @Test fun providerErrorsAreClassifiedByCause() {
        assertEquals(StreamFailure.Busy, classifyFailure(Exception("Sign in to confirm you're not a bot")))
        assertEquals(StreamFailure.SignIn, classifyFailure(Exception("Please sign in to continue")))
        assertEquals(StreamFailure.Timeout, classifyFailure(Exception("Request timed out")))
        assertEquals(StreamFailure.Missing, classifyFailure(Exception("This video is unavailable")))
        assertEquals(StreamFailure.Busy, classifyFailure(Exception("HTTP 429: Too Many Requests")))
        assertEquals(StreamFailure.Network, classifyFailure(Exception("Unable to resolve host example.com")))
        assertEquals(StreamFailure.Denied, classifyFailure(Exception("Status 403")))
        val wrapped = ProviderFailureException(StreamFailure.NoMatch)
        assertEquals(StreamFailure.NoMatch, classifyFailure(wrapped))
    }
}
