package es.unizar.urlshortener.links.application

import es.unizar.urlshortener.links.ShortUrlExpiredEvent
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Service
class DeleteExpiredShortUrlsService(
    private val store: ShortUrlStore,
    private val events: ApplicationEventPublisher,
) : DeleteExpiredShortUrls {
    @Transactional
    override fun delete(cutoff: Instant) {
        // find expired short urls
        val expired = store.findExpiredBefore(cutoff)
        expired.forEach { shortUrl ->
            val expiresAt = shortUrl.expiresAt ?: return@forEach
            // publish new ShortUrlExpiredEvent that will be consumed by analytics!
            events.publishEvent(ShortUrlExpiredEvent(hash = shortUrl.hash, expiresAt = expiresAt))
            store.deleteByHash(shortUrl.hash)
        }
    }
}
