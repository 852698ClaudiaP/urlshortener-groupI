package es.unizar.urlshortener.links

import java.time.Instant

/**
 * Published when the links module removes an expired short URL.
 */
data class ShortUrlExpiredEvent(
    val hash: String,
    val expiresAt: Instant,
)
