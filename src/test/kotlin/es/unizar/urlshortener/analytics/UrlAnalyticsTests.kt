package es.unizar.urlshortener.analytics

import com.jayway.jsonpath.JsonPath.read
import es.unizar.urlshortener.analytics.application.GetLinkStats
import es.unizar.urlshortener.analytics.application.UpdateLinkStats
import es.unizar.urlshortener.links.LinkVisitedAnalyticsEvent
import es.unizar.urlshortener.links.ShortUrlCreatedEvent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType.APPLICATION_FORM_URLENCODED
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.request
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@AutoConfigureMockMvc
class UrlAnalyticsTests {
    @Autowired
    lateinit var mockMvc: MockMvc

    @Autowired
    lateinit var updateLinkStats: UpdateLinkStats

    @Autowired
    lateinit var getLinkStats: GetLinkStats

    @Test
    fun `AC1 - initial stats for newly created short URL have zero metrics`() {
        val hash = createShortLink("https://example.com/analytics-ac1")

        awaitStats(hash) { body -> read<Int>(body, "$.totalClicks") == 0 }

        mockMvc
            .perform(get("/api/stats/$hash"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.hash").value(hash))
            .andExpect(jsonPath("$.totalClicks").value(0))
            .andExpect(jsonPath("$.uniqueVisitors").value(0))
            .andExpect(jsonPath("$.lastClick").isEmpty)
            .andExpect(jsonPath("$.recentClickRate").value(0.0))
    }

    @Test
    fun `AC2 - redirect updates totalClicks, uniqueVisitors, lastClick, and recentClickRate`() {
        val hash = createShortLink("https://example.com/analytics-ac2")

        mockMvc
            .perform(get("/$hash").header("X-Forwarded-For", "203.0.113.10"))
            .andExpect(status().isTemporaryRedirect)

        val body =
            awaitStats(hash) { json ->
                read<Int>(json, "$.totalClicks") == 1 && read<Int>(json, "$.uniqueVisitors") == 1
            }

        val lastClick = read<String?>(body, "$.lastClick")
        assertNotNull(lastClick)
        Instant.parse(lastClick)
        assertEquals(1.0, read<Double>(body, "$.recentClickRate"))
    }

    @Test
    fun `AC3 - same visitor deduplicates while different visitors increment uniqueVisitors`() {
        val hash = createShortLink("https://example.com/analytics-ac3")

        repeat(3) {
            mockMvc
                .perform(get("/$hash").header("X-Forwarded-For", "198.51.100.10"))
                .andExpect(status().isTemporaryRedirect)
        }

        val afterSame =
            awaitStats(hash) { json ->
                read<Int>(json, "$.totalClicks") == 3 && read<Int>(json, "$.uniqueVisitors") == 1
            }
        assertEquals(1, read<Int>(afterSame, "$.uniqueVisitors"))

        mockMvc
            .perform(get("/$hash").header("X-Forwarded-For", "198.51.100.25"))
            .andExpect(status().isTemporaryRedirect)

        val afterSecond =
            awaitStats(hash) { json ->
                read<Int>(json, "$.totalClicks") == 4 && read<Int>(json, "$.uniqueVisitors") == 2
            }
        assertEquals(2, read<Int>(afterSecond, "$.uniqueVisitors"))
    }

    @Test
    fun `AC4 - rolling window counts recent visits and excludes stale timestamps`() {
        val hash = "window-${UUID.randomUUID()}"
        updateLinkStats.onCreated(ShortUrlCreatedEvent(hash = hash, target = "https://example.com/window"))

        val stale = Instant.now().minusSeconds(300)
        val fresh = Instant.now()
        updateLinkStats.onVisited(LinkVisitedAnalyticsEvent(hash = hash, visitorToken = "v1", occurredAt = stale))
        updateLinkStats.onVisited(LinkVisitedAnalyticsEvent(hash = hash, visitorToken = "v2", occurredAt = fresh))

        val stats = getLinkStats.findByHash(hash)
        assertNotNull(stats)
        assertEquals(2L, stats?.uniqueVisitors)
        assertEquals(1.0, stats?.recentClickRate)
        assertTrue(stats?.lastClick?.isAfter(stale) == true)
    }

    @Test
    fun `AC5 - unknown hash returns 404 ProblemDetail RFC 9457`() {
        mockMvc
            .perform(get("/api/stats/missing-${UUID.randomUUID()}"))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.status").value(404))
            .andExpect(jsonPath("$.title").value("Stats Not Found"))
            .andExpect(jsonPath("$.type").value("https://httpstatuses.com/404"))
            .andExpect(jsonPath("$.detail").isString)
    }

    @Test
    fun `redelivered visit event is counted once`() {
        val hash = "idem-${UUID.randomUUID()}"
        val event = LinkVisitedAnalyticsEvent(hash = hash, visitorToken = "token-1")
        repeat(3) { updateLinkStats.onVisited(event) }

        val stats = getLinkStats.findByHash(hash)
        assertEquals(1L, stats?.uniqueVisitors)
        assertEquals(1.0, stats?.recentClickRate)
    }

    @Test
    fun `concurrent visits from same visitor keep uniqueVisitors deduplicated`() {
        val hash = "concurrent-${UUID.randomUUID()}"
        val tasks = 12
        val pool = Executors.newFixedThreadPool(tasks)
        val start = CountDownLatch(1)
        val futures =
            (0 until tasks).map {
                pool.submit {
                    start.await()
                    updateLinkStats.onVisited(LinkVisitedAnalyticsEvent(hash = hash, visitorToken = "same-token"))
                }
            }
        start.countDown()
        futures.forEach { it.get(TIMEOUT_SECONDS, TimeUnit.SECONDS) }
        pool.shutdown()

        val stats = getLinkStats.findByHash(hash)
        assertEquals(1L, stats?.uniqueVisitors)
        assertEquals(tasks.toDouble(), stats?.recentClickRate)
    }

    private fun createShortLink(target: String): String {
        val asyncCreate =
            mockMvc
                .perform(
                    post("/api/link")
                        .contentType(APPLICATION_FORM_URLENCODED)
                        .param("url", target),
                ).andExpect(request().asyncStarted())
                .andReturn()
        val create =
            mockMvc
                .perform(asyncDispatch(asyncCreate))
                .andExpect(status().isCreated)
                .andReturn()
        return read(create.response.contentAsString, "$.hash")
    }

    private fun awaitStats(
        hash: String,
        predicate: (String) -> Boolean,
    ): String {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS)
        var lastBody = ""
        while (System.nanoTime() < deadline) {
            val result = mockMvc.perform(get("/api/stats/$hash")).andReturn()
            if (result.response.status == 200) {
                lastBody = result.response.contentAsString
                if (predicate(lastBody)) {
                    return lastBody
                }
            }
            Thread.sleep(POLL_MS)
        }
        throw AssertionError("Stats for [$hash] did not satisfy condition within timeout. Last body: $lastBody")
    }

    private companion object {
        const val TIMEOUT_SECONDS = 5L
        const val POLL_MS = 100L
    }
}
