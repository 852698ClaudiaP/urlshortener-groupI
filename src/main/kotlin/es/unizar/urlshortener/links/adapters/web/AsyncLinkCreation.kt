package es.unizar.urlshortener.links.adapters.web

import es.unizar.urlshortener.links.application.CreateShortUrl
import es.unizar.urlshortener.links.application.CreatedShortUrl
import org.springframework.scheduling.annotation.Async
import org.springframework.stereotype.Component
import java.time.Instant
import java.util.concurrent.CompletableFuture

@Component
class AsyncLinkCreation(
    private val createShortUrl: CreateShortUrl,
) {
    @Async
    fun create(
        url: String,
        expiresAt: Instant?,
    ): CompletableFuture<CreatedShortUrl> =
        CompletableFuture.completedFuture(
            createShortUrl.create(url, expiresAt),
        )
}
