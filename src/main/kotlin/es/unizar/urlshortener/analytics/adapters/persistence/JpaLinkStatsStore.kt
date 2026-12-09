package es.unizar.urlshortener.analytics.adapters.persistence

import es.unizar.urlshortener.analytics.application.LinkStats
import es.unizar.urlshortener.analytics.application.LinkStatsStore
import org.springframework.stereotype.Component
import java.time.Duration
import java.time.Instant
import java.util.UUID

@Component
class JpaLinkStatsStore(
    private val repository: JpaLinkStatsRepository,
    private val processed: JpaProcessedClickEventRepository,
    private val uniqueVisitors: JpaUniqueVisitorRepository,
    private val clickWindow: JpaClickWindowRepository,
) : LinkStatsStore {
    override fun findByHash(
        hash: String,
        recentWindow: Duration,
    ): LinkStats? {
        val entity = repository.findById(hash).orElse(null) ?: return null
        val visitors = uniqueVisitors.countByHash(hash)
        val cutoff = Instant.now().minus(recentWindow)
        val recentClicks = clickWindow.countByHashAndOccurredAtGreaterThanEqual(hash, cutoff)
        return entity.toDomain(uniqueVisitors = visitors, recentClickRate = recentClicks.toDouble())
    }

    override fun insertIfAbsent(hash: String) {
        repository.insertIfAbsent(hash)
    }

    override fun markExpired(
        hash: String,
        expiresAt: Instant,
    ) {
        repository.markExpired(hash, expiresAt)
    }

    override fun incrementClicks(
        hash: String,
        eventId: UUID,
    ) {
        if (processed.existsById(eventId)) return
        processed.insert(eventId, Instant.now())
        repository.upsertIncrement(hash)
    }

    override fun recordVisit(
        hash: String,
        visitorToken: String,
        occurredAt: Instant,
        eventId: UUID,
    ) {
        if (processed.existsById(eventId)) return
        processed.insert(eventId, Instant.now())
        repository.upsertLastClick(hash, occurredAt)
        uniqueVisitors.upsertVisitor("$hash:$visitorToken", hash, visitorToken)
        clickWindow.insert(eventId, hash, occurredAt)
    }

    override fun deleteProcessedClicksBefore(cutoff: Instant): Int = processed.deleteProcessedBefore(cutoff)

    override fun deleteRecentClicksBefore(cutoff: Instant): Int = clickWindow.deleteOccurredBefore(cutoff)
}
