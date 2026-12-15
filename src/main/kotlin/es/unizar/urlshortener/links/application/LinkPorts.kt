package es.unizar.urlshortener.links.application

import es.unizar.urlshortener.links.domain.ShortUrl
import org.jmolecules.architecture.hexagonal.PrimaryPort
import org.jmolecules.architecture.hexagonal.SecondaryPort
import java.time.Instant
import java.util.Optional

@SecondaryPort
interface ShortUrlStore {
    fun insert(shortUrl: ShortUrl): ShortUrl

    fun findByHash(hash: String): Optional<ShortUrl>

    fun findExpiredBefore(cutoff: Instant): List<ShortUrl>

    fun deleteByHash(hash: String): Unit
}

@SecondaryPort
interface UrlValidator {
    fun validate(url: String)

    fun isValid(url: String): Boolean = runCatching { validate(url) }.isSuccess
}

@SecondaryPort
fun interface SafeBrowsingUrlChecker {
    fun check(url: String)
}

@SecondaryPort
fun interface ShortCodeSource {
    fun next(): String
}

data class CreatedShortUrl(
    val hash: String,
    val target: String,
)

data class Redirection(
    val target: String,
)

class InvalidUrlException(
    url: String,
) : RuntimeException("[$url] is not a supported URL")

class UrlNotReachableException(
    val url: String,
    val reason: String = "unreachable",
    cause: Throwable? = null,
) : RuntimeException("[$url] is not reachable: $reason", cause)

class LinkNotFoundException(
    hash: String,
) : RuntimeException("[$hash] is not known")

class ShortUrlExpiredException(
    hash: String,
) : RuntimeException("[$hash] is expired")

class UnsafeUrlException(
    val url: String,
) : RuntimeException("[$url] is not safe")

@PrimaryPort
fun interface CreateShortUrl {
    fun create(
        url: String,
        expiresAt: Instant?,
    ): CreatedShortUrl

    fun create(url: String): CreatedShortUrl = create(url, null)
}

@PrimaryPort
fun interface RedirectShortUrl {
    fun redirect(
        hash: String,
        visitorToken: String,
    ): Redirection

    fun redirect(hash: String): Redirection = redirect(hash, "anonymous")
}

@PrimaryPort
fun interface DeleteExpiredShortUrls {
    fun delete(cutoff: Instant)
}

data class RowResult(
    val url: String,
    val shortUrl: String,
    val status: String,
)
