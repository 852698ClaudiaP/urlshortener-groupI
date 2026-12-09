package es.unizar.urlshortener.links.adapters.web

import es.unizar.urlshortener.links.application.InvalidUrlException
import es.unizar.urlshortener.links.application.LinkNotFoundException
import es.unizar.urlshortener.links.application.RedirectShortUrl
import es.unizar.urlshortener.links.application.ShortUrlExpiredException
import es.unizar.urlshortener.links.application.UnsafeUrlException
import es.unizar.urlshortener.links.application.UrlNotReachableException
import jakarta.servlet.http.HttpServletRequest
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.servlet.support.ServletUriComponentsBuilder
import org.springframework.web.util.UriComponentsBuilder
import java.net.URI
import java.security.MessageDigest
import java.time.Instant
import java.util.concurrent.CompletableFuture

data class ShortUrlResponse(
    val url: String,
    val hash: String,
    val expiresAt: Instant?,
)

@RestController
class LinkController(
    private val asyncLinkCreation: AsyncLinkCreation,
    private val redirectShortUrl: RedirectShortUrl,
) {
    @PostMapping(
        "/api/link",
        consumes = [MediaType.APPLICATION_FORM_URLENCODED_VALUE, MediaType.MULTIPART_FORM_DATA_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun create(
        @RequestParam url: String,
        @RequestParam(required = false)
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
        expiresAt: Instant?,
    ): CompletableFuture<ResponseEntity<ShortUrlResponse>> {
        val contextUri = ServletUriComponentsBuilder.fromCurrentContextPath().build().toUri()
        return asyncLinkCreation.create(url, expiresAt).thenApply { created ->
            val location =
                UriComponentsBuilder
                    .fromUri(contextUri)
                    .path("/{hash}")
                    .buildAndExpand(created.hash)
                    .toUri()
            ResponseEntity.created(location).body(
                ShortUrlResponse(url = location.toString(), hash = created.hash, expiresAt = expiresAt),
            )
        }
    }

    @GetMapping("/{hash}")
    fun redirect(
        @PathVariable hash: String,
        request: HttpServletRequest,
    ): ResponseEntity<Void> {
        val visitorToken = extractVisitorToken(request)
        val redirection = redirectShortUrl.redirect(hash, visitorToken)
        val headers = HttpHeaders()
        headers.location = URI.create(redirection.target)
        return ResponseEntity(headers, HttpStatus.TEMPORARY_REDIRECT)
    }

    @ExceptionHandler(InvalidUrlException::class)
    fun invalidUrl(ex: InvalidUrlException): ProblemDetail =
        ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.message ?: "invalid url").apply {
            title = "Invalid URL"
            type = URI.create("https://httpstatuses.com/400")
        }

    @ExceptionHandler(UrlNotReachableException::class)
    fun urlNotReachable(ex: UrlNotReachableException): ProblemDetail =
        ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.message ?: "url unreachable").apply {
            title = "URL Not Reachable"
            type = URI.create("https://httpstatuses.com/400")
            setProperty("targetUrl", ex.url)
            setProperty("reason", ex.reason)
        }

    @ExceptionHandler(LinkNotFoundException::class)
    fun notFound(ex: LinkNotFoundException): ProblemDetail =
        ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.message ?: "not found").apply {
            title = "Link Not Found"
            type = URI.create("https://httpstatuses.com/404")
        }

    @ExceptionHandler(ShortUrlExpiredException::class)
    fun urlExpired(ex: ShortUrlExpiredException): ProblemDetail =
        ProblemDetail.forStatusAndDetail(HttpStatus.GONE, ex.message ?: "url expired").apply {
            title = "URL Expired"
            type = URI.create("https://httpstatuses.com/410")
        }

    @ExceptionHandler(UnsafeUrlException::class)
    fun urlUnsafe(ex: UnsafeUrlException): ProblemDetail =
        ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.message ?: "url unsafe").apply {
            title = "URL Unsafe"
            type = URI.create("https://httpstatuses.com/400")
        }

    private fun extractVisitorToken(request: HttpServletRequest): String {
        val forwardedFor =
            request
                .getHeader("X-Forwarded-For")
                ?.split(",")
                ?.firstOrNull()
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
        val rawIp = forwardedFor ?: request.remoteAddr?.takeIf { it.isNotBlank() } ?: "unknown"
        val digest = MessageDigest.getInstance("SHA-256").digest(rawIp.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
