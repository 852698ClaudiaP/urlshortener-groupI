package es.unizar.urlshortener.links

import java.time.Instant
import java.util.UUID

/**
 * Published after a short URL redirect is served, carrying an anonymized [visitorToken]
 * so analytics can track unique visitors, last-click timestamp, and rolling-window rates
 * without storing raw client IP addresses.
 */
data class LinkVisitedAnalyticsEvent(
    val hash: String,
    val visitorToken: String,
    val occurredAt: Instant = Instant.now(),
    val eventId: UUID = UUID.randomUUID(),
)
