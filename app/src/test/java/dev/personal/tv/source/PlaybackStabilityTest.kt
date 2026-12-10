package dev.personal.tv.source

import androidx.media3.common.PlaybackException
import dev.personal.tv.spider.SpiderClient
import dev.personal.tv.ui.screens.PlaySession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackStabilityTest {
    @Test fun localServerMergesRangeHeadersWithoutOverridingQueryParams() {
        val merged = LocalServer.mergeProxyParams(
            query = mapOf("do" to "pan", "url" to "https://cdn.test/a.mp4"),
            headers = mapOf(
                "Range" to "bytes=1048576-2097151",
                "User-Agent" to "ExoPlayer",
                "do" to "evil_override",
            ),
        )
        assertEquals("pan", merged["do"])
        assertEquals("bytes=1048576-2097151", merged["range"])
        assertEquals("ExoPlayer", merged["user-agent"])
        assertEquals("https://cdn.test/a.mp4", merged["url"])
    }

    @Test fun localServerParsesValidContentLengthOnly() {
        assertEquals(123456L, LocalServer.parseContentLength(mapOf("content-length" to " 123456 ")))
        assertEquals(0L, LocalServer.parseContentLength(mapOf("Content-Length" to "0")))
        assertNull(LocalServer.parseContentLength(mapOf("Content-Length" to "-5")))
        assertNull(LocalServer.parseContentLength(mapOf("Content-Length" to "abc")))
        assertNull(LocalServer.parseContentLength(emptyMap()))
    }

    @Test fun playSessionMidPlayRecoveryClassifiesExpiredTransientAndFatalErrors() {
        assertEquals(
            PlaySession.Companion.RecoveryAction.RE_RESOLVE,
            PlaySession.classifyRecovery(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, 403),
        )
        assertEquals(
            PlaySession.Companion.RecoveryAction.RE_RESOLVE,
            PlaySession.classifyRecovery(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, 410),
        )
        assertEquals(
            PlaySession.Companion.RecoveryAction.RETRY_IN_PLACE,
            PlaySession.classifyRecovery(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT, null),
        )
        assertEquals(
            PlaySession.Companion.RecoveryAction.RETRY_IN_PLACE,
            PlaySession.classifyRecovery(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, null),
        )
        assertEquals(
            PlaySession.Companion.RecoveryAction.FAILOVER,
            PlaySession.classifyRecovery(PlaybackException.ERROR_CODE_DECODING_FAILED, null),
        )
    }

    @Test fun spiderClientDeadObjectRetrySkipsSideEffectfulActions() {
        assertTrue(SpiderClient.isRetryableOnDead("play"))
        assertTrue(SpiderClient.isRetryableOnDead("detail"))
        assertTrue(SpiderClient.isRetryableOnDead("search"))
        assertFalse(SpiderClient.isRetryableOnDead("action"))
    }
}
