package es.unizar.urlshortener.analytics.adapters.persistence

import es.unizar.urlshortener.analytics.application.LinkStats
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "link_stats")
class LinkStatsEntity(
    @Id
    var hash: String,
    var totalClicks: Long = 0,
    var expiresAt: Instant? = null,
    var lastClick: Instant? = null,
)

fun LinkStatsEntity.toDomain(
    uniqueVisitors: Long = 0,
    recentClickRate: Double = 0.0,
) = LinkStats(
    hash = hash,
    totalClicks = totalClicks,
    expiresAt = expiresAt,
    uniqueVisitors = uniqueVisitors,
    lastClick = lastClick,
    recentClickRate = recentClickRate,
)
