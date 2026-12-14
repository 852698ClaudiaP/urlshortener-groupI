package es.unizar.urlshortener.links.application

import es.unizar.urlshortener.clicks.ClickLoggedEvent
import es.unizar.urlshortener.links.LinkVisitedAnalyticsEvent
import es.unizar.urlshortener.links.ShortUrlCreatedEvent
import es.unizar.urlshortener.links.domain.ShortUrl
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

@Service
class LinkService(
    private val store: ShortUrlStore,
    private val validator: UrlValidator,
    private val safeBrowsingChecker: SafeBrowsingUrlChecker,
    private val codes: ShortCodeSource,
    private val events: ApplicationEventPublisher,
    private val transactions: TransactionTemplate,
) : CreateShortUrl,
    RedirectShortUrl {
    override fun create(
        url: String,
        expiresAt: Instant?,
    ): CreatedShortUrl {
        val trimmed = url.trim()
        require(trimmed.isNotEmpty()) { "url must not be blank" }
        // Network I/O happens before any database transaction is opened.
        validator.validate(trimmed) // 0009
        safeBrowsingChecker.check(trimmed) // call google safe browsing to check for unsafe urls
        return transactions.execute { persist(trimmed, expiresAt) }
    }

    private fun persist(
        target: String,
        expiresAt: Instant?,
    ): CreatedShortUrl {
        val stored = store.insert(ShortUrl(hash = codes.next(), target = target, expiresAt = expiresAt))
        events.publishEvent(ShortUrlCreatedEvent(hash = stored.hash, target = stored.target))
        return CreatedShortUrl(hash = stored.hash, target = stored.target)
    }

    @Transactional
    override fun redirect(
        hash: String,
        visitorToken: String,
    ): Redirection {
        val shortUrl = store.findByHash(hash).orElseThrow { LinkNotFoundException(hash) }
        val now = Instant.now()
        if (shortUrl.expiresAt != null && !shortUrl.expiresAt.isAfter(now)) {
            throw ShortUrlExpiredException(hash)
        }
        events.publishEvent(ClickLoggedEvent(hash = hash, occurredAt = now))
        events.publishEvent(
            LinkVisitedAnalyticsEvent(
                hash = hash,
                visitorToken = visitorToken,
                occurredAt = now,
            ),
        )
        return Redirection(target = shortUrl.target)
    }
}
