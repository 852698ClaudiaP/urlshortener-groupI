package es.unizar.urlshortener.analytics.application

import es.unizar.urlshortener.clicks.ClickLoggedEvent
import es.unizar.urlshortener.links.LinkVisitedAnalyticsEvent
import es.unizar.urlshortener.links.ShortUrlCreatedEvent
import es.unizar.urlshortener.links.ShortUrlExpiredEvent
import org.jmolecules.architecture.hexagonal.PrimaryPort
import org.jmolecules.architecture.hexagonal.SecondaryPort
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** Per-hash click aggregates materialised for fast reads (one summary row per short URL). */
data class LinkStats(
    val hash: String,
    val totalClicks: Long,
    val expiresAt: Instant? = null,
    val uniqueVisitors: Long = 0,
    val lastClick: Instant? = null,
    val recentClickRate: Double = 0.0,
)

class StatsNotFoundException(
    hash: String,
) : RuntimeException("Stats not found for [$hash]")

@SecondaryPort
interface LinkStatsStore {
    fun findByHash(
        hash: String,
        recentWindow: Duration,
    ): LinkStats?

    fun insertIfAbsent(hash: String)

    fun markExpired(
        hash: String,
        expiresAt: Instant,
    )

    fun incrementClicks(
        hash: String,
        eventId: UUID,
    )

    fun recordVisit(
        hash: String,
        visitorToken: String,
        occurredAt: Instant,
        eventId: UUID,
    )

    fun deleteProcessedClicksBefore(cutoff: Instant): Int

    fun deleteRecentClicksBefore(cutoff: Instant): Int
}

@PrimaryPort
interface UpdateLinkStats {
    fun onCreated(event: ShortUrlCreatedEvent)

    fun onClick(event: ClickLoggedEvent)

    fun onExpired(event: ShortUrlExpiredEvent)

    fun onVisited(event: LinkVisitedAnalyticsEvent)
}

@PrimaryPort
fun interface PruneProcessedClickEvents {
    /** Forgets processed click ids and old window rows older than [retention]; returns total removed. */
    fun pruneOlderThan(retention: Duration): Int
}

@PrimaryPort
fun interface GetLinkStats {
    fun findByHash(hash: String): LinkStats?
}
