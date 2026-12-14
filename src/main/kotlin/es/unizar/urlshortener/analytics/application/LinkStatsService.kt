package es.unizar.urlshortener.analytics.application

import es.unizar.urlshortener.clicks.ClickLoggedEvent
import es.unizar.urlshortener.links.LinkVisitedAnalyticsEvent
import es.unizar.urlshortener.links.ShortUrlCreatedEvent
import es.unizar.urlshortener.links.ShortUrlExpiredEvent
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.time.Instant

private val log = KotlinLogging.logger {}

@Service
class LinkStatsService(
    private val store: LinkStatsStore,
) : UpdateLinkStats,
    PruneProcessedClickEvents,
    GetLinkStats {
    @Transactional
    override fun onCreated(event: ShortUrlCreatedEvent) {
        store.insertIfAbsent(event.hash)
        log.info { "stats ready for ${event.hash}" }
    }

    @Transactional
    override fun onClick(event: ClickLoggedEvent) {
        store.incrementClicks(event.hash, event.eventId)
    }

    @Transactional
    override fun onExpired(event: ShortUrlExpiredEvent) {
        // if there is no row for the shortUrl, create one
        store.insertIfAbsent(event.hash)
        // also record the expired date in analytics
        store.markExpired(event.hash, event.expiresAt)
    }

    @Transactional
    override fun onVisited(event: LinkVisitedAnalyticsEvent) {
        store.recordVisit(
            hash = event.hash,
            visitorToken = event.visitorToken,
            occurredAt = event.occurredAt,
            eventId = event.eventId,
        )
    }

    @Transactional
    override fun pruneOlderThan(retention: Duration): Int {
        val cutoff = Instant.now().minus(retention)
        val removedProcessed = store.deleteProcessedClicksBefore(cutoff)
        val removedWindow = store.deleteRecentClicksBefore(cutoff)
        log.info { "pruned $removedProcessed processed click ids and $removedWindow window rows older than $retention" }
        return removedProcessed + removedWindow
    }

    @Transactional(readOnly = true)
    override fun findByHash(hash: String): LinkStats? = store.findByHash(hash, RECENT_WINDOW)

    companion object {
        val RECENT_WINDOW: Duration = Duration.ofMinutes(1)
    }
}
