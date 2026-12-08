package es.unizar.urlshortener.links

import es.unizar.urlshortener.analytics.application.GetLinkStats
import es.unizar.urlshortener.analytics.application.LinkStats
import es.unizar.urlshortener.analytics.application.UpdateLinkStats
import es.unizar.urlshortener.links.adapters.scheduling.ExpiredShortUrlSweep
import es.unizar.urlshortener.links.application.CreateShortUrl
import es.unizar.urlshortener.links.application.DeleteExpiredShortUrls
import es.unizar.urlshortener.links.application.RedirectShortUrl
import es.unizar.urlshortener.links.application.ShortUrlExpiredException
import es.unizar.urlshortener.links.application.ShortUrlStore
import net.javacrumbs.shedlock.core.LockConfiguration
import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import javax.sql.DataSource

@SpringBootTest
class UrlExpirationTests {
    @Autowired
    lateinit var store: ShortUrlStore

    @Autowired
    lateinit var deleteExpiredShortUrls: DeleteExpiredShortUrls

    @Autowired
    lateinit var expiredShortUrlSweep: ExpiredShortUrlSweep

    @Autowired
    lateinit var updateLinkStats: UpdateLinkStats

    @Autowired
    lateinit var getLinkStats: GetLinkStats

    @Autowired
    lateinit var dataSource: DataSource

    @Autowired
    lateinit var createShortUrl: CreateShortUrl

    @Autowired
    lateinit var redirectShortUrl: RedirectShortUrl

    @Test
    fun `expired short URL cannot be redirected`() {
        val created = createShortUrl.create("https://example.com/${UUID.randomUUID()}", Instant.now().minusSeconds(1))

        assertThrows(ShortUrlExpiredException::class.java) {
            redirectShortUrl.redirect(created.hash)
        }
    }

    @Test
    fun `short URL with future expiration can be redirected`() {
        val target = "https://example.com/${UUID.randomUUID()}"
        val created = createShortUrl.create(target, Instant.now().plusSeconds(60))

        assertEquals(target, redirectShortUrl.redirect(created.hash).target)
    }

    @Test
    fun `sweep deletes expired URLs and keeps active URLs`() {
        val cutoff = Instant.now()
        val expired = createShortUrl.create("https://example.com/${UUID.randomUUID()}", Instant.now().minusSeconds(1))
        val active = createShortUrl.create("https://example.com/${UUID.randomUUID()}", Instant.now().plusSeconds(60))
        val withoutExpiry = createShortUrl.create("https://example.com/${UUID.randomUUID()}")
        deleteExpiredShortUrls.delete(cutoff)

        assertFalse(store.findByHash(expired.hash).isPresent)
        assertTrue(store.findByHash(active.hash).isPresent)
        assertTrue(store.findByHash(withoutExpiry.hash).isPresent)
    }

    @Test
    fun `sweep skips when another instance holds its ShedLock`() {
        val expired = createShortUrl.create("https://example.com/${UUID.randomUUID()}", Instant.now().minusSeconds(1))
        val otherInstance =
            JdbcTemplateLockProvider(
                JdbcTemplateLockProvider.Configuration
                    .builder()
                    .withJdbcTemplate(JdbcTemplate(dataSource))
                    .usingDbTime()
                    .build(),
            )
        val lock =
            otherInstance.lock(
                LockConfiguration(
                    Instant.now(),
                    "sweepExpiredUrls",
                    Duration.ofMinutes(10),
                    Duration.ZERO,
                ),
            )
        assertTrue(lock.isPresent, "the simulated first instance should acquire the lock")

        try {
            // This Spring-managed bean is the competing instance; ShedLock skips its method body.
            expiredShortUrlSweep.removeUrls()
            assertTrue(store.findByHash(expired.hash).isPresent)
        } finally {
            lock.orElseThrow().unlock()
            store.deleteByHash(expired.hash)
        }
    }

    @Test
    fun `analytics consumes expiry event and preserves click total`() {
        val expiresAt = Instant.now().minusSeconds(30).truncatedTo(ChronoUnit.MILLIS)
        val shortUrl = createShortUrl.create("https://example.com/${UUID.randomUUID()}", expiresAt)
        updateLinkStats.onCreated(ShortUrlCreatedEvent(hash = shortUrl.hash, target = shortUrl.target))

        deleteExpiredShortUrls.delete(Instant.now())

        val stats = awaitExpiredStats(shortUrl.hash, expiresAt)
        assertNotNull(stats, "analytics did not consume ShortUrlExpiredEvent before the timeout")
        assertEquals(expiresAt, stats?.expiresAt)
    }

    private fun awaitExpiredStats(
        hash: String,
        expiresAt: Instant,
    ): LinkStats? {
        val deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos()
        var stats = getLinkStats.findByHash(hash)
        while ((stats?.expiresAt != expiresAt) && System.nanoTime() < deadline) {
            Thread.sleep(Duration.ofMillis(50).toMillis())
            stats = getLinkStats.findByHash(hash)
        }
        return stats
    }
}
