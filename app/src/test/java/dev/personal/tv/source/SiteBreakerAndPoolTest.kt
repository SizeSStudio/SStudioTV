package dev.personal.tv.source

import dev.personal.tv.link.TvLinkClient
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SiteBreakerAndPoolTest {
    @Before
    fun reset() {
        SiteBreaker.clear()
    }

    @Test
    fun opensAfterTwoConsecutiveTimeoutsAndRecoversAfterCooldown() {
        val t0 = 1_000_000L
        assertFalse(SiteBreaker.isCooling("slow_site", t0))
        // 第一次超时不熔断
        assertFalse(SiteBreaker.recordTimeout("slow_site", t0))
        assertFalse(SiteBreaker.isCooling("slow_site", t0 + 1_000L))
        // 第二次连续超时触发 3 分钟熔断
        assertTrue(SiteBreaker.recordTimeout("slow_site", t0 + 2_000L))
        assertTrue(SiteBreaker.isCooling("slow_site", t0 + 60_000L))
        // 3 分钟冷却到期后自动恢复
        assertFalse(SiteBreaker.isCooling("slow_site", t0 + 2_000L + 3 * 60_000L))
    }

    @Test
    fun successAndClearResetBreakerState() {
        val t0 = 2_000_000L
        SiteBreaker.recordTimeout("site_a", t0)
        SiteBreaker.recordSuccess("site_a")
        // 成功后计数清零，再超时一次不会直接熔断
        assertFalse(SiteBreaker.recordTimeout("site_a", t0 + 100L))
        assertFalse(SiteBreaker.isCooling("site_a", t0 + 200L))

        SiteBreaker.recordTimeout("site_b", t0)
        assertTrue(SiteBreaker.recordTimeout("site_b", t0 + 100L))
        assertTrue(SiteBreaker.isCooling("site_b", t0 + 200L))
        SiteBreaker.clear()
        assertFalse(SiteBreaker.isCooling("site_b", t0 + 200L))
    }

    @Test
    fun isolatesMainSourceAndTvLinkHttpDispatchers() {
        assertNotSame(Net.client.dispatcher, Net.sourceClient.dispatcher)
        assertNotSame(Net.client.dispatcher, TvLinkClient.fastHttp.dispatcher)
        assertNotSame(Net.sourceClient.dispatcher, TvLinkClient.fastHttp.dispatcher)
        assertNotSame(Net.client.connectionPool, TvLinkClient.fastHttp.connectionPool)
    }
}
