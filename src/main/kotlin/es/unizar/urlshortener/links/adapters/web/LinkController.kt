package es.unizar.urlshortener.links.adapters.web

import es.unizar.urlshortener.links.application.CreateShortUrl
import es.unizar.urlshortener.links.application.CreatedShortUrl
import es.unizar.urlshortener.links.application.InvalidUrlException
import es.unizar.urlshortener.links.application.LinkNotFoundException
import es.unizar.urlshortener.links.application.RedirectShortUrl
import es.unizar.urlshortener.links.application.ShortUrlExpiredException
import es.unizar.urlshortener.links.application.UnsafeUrlException
import es.unizar.urlshortener.links.application.UrlNotReachableException
import jakarta.servlet.http.HttpServletRequest
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.beans.factory.annotation.Value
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
import org.springframework.web.context.request.async.DeferredResult
import org.springframework.web.servlet.support.ServletUriComponentsBuilder
import java.net.URI
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data class ShortUrlResponse(
    val url: String,
    val hash: String,
    val expiresAt: Instant?,
)

@RestController
class LinkController(
    private val createShortUrl: CreateShortUrl,
    private val redirectShortUrl: RedirectShortUrl,
    @Qualifier("urlValidationExecutor") private val validationExecutor: Executor,
    @Value("\${urlshortener.links.validation.async-timeout-ms:15000}") private val asyncTimeoutMs: Long,
    @Value("\${urlshortener.links.visitor-token-secret}") private val visitorTokenSecret: String,
) {
    init {
        require(visitorTokenSecret.isNotBlank()) {
            "urlshortener.links.visitor-token-secret must not be blank"
        }
    }

    @PostMapping(
        "/api/link",
        consumes = [MediaType.APPLICATION_FORM_URLENCODED_VALUE, MediaType.MULTIPART_FORM_DATA_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun create(
        @RequestParam url: String,
        @RequestParam(required = false)
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
        expiresAt: Instant?,    //optional request parameter for urlExpiration
    ): DeferredResult<ResponseEntity<ShortUrlResponse>> {
        val deferred = DeferredResult<ResponseEntity<ShortUrlResponse>>(asyncTimeoutMs)
        deferred.onTimeout {
            deferred.setErrorResult(
                problemResponse(
                    HttpStatus.GATEWAY_TIMEOUT,
                    "Validation Timeout",
                    "URL validation did not finish in time",
                ),
            )
        }
        submitValidation(deferred, url, expiresAt)
        return deferred
    }

    private fun submitValidation(
        deferred: DeferredResult<ResponseEntity<ShortUrlResponse>>,
        url: String,
        expiresAt: Instant?,
    ) {
        val locationBase =
            ServletUriComponentsBuilder
                .fromCurrentContextPath()
                .path("/")
                .build()
                .toUri()
        try {
            CompletableFuture
                .supplyAsync({ createShortUrl.create(url, expiresAt) }, validationExecutor)
                .whenComplete { created, error ->
                    if (error != null) {
                        deferred.setErrorResult(failureResult(unwrap(error)))
                    } else if (created != null) {
                        deferred.setResult(createdResponse(locationBase, created, expiresAt))
                    }
                }
        } catch (ex: RejectedExecutionException) {
            deferred.setErrorResult(
                problemResponse(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Validation Busy",
                    "URL validation queue is full: ${ex.message}",
                ),
            )
        }
    }

    private fun createdResponse(
        locationBase: URI,
        created: CreatedShortUrl,
        expiresAt: Instant?,
    ): ResponseEntity<ShortUrlResponse> {
        val location = locationBase.resolve(created.hash)
        return ResponseEntity.created(location).body(
            ShortUrlResponse(
                url = location.toString(),
                hash = created.hash,
                expiresAt = expiresAt,
            ),
        )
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

    private fun failureResult(error: Throwable): Any =
        when (val cause = unwrap(error)) {
            is InvalidUrlException -> ResponseEntity.status(HttpStatus.BAD_REQUEST).body(invalidUrl(cause))
            is UrlNotReachableException -> ResponseEntity.status(HttpStatus.BAD_REQUEST).body(urlNotReachable(cause))
            is UnsafeUrlException -> ResponseEntity.status(HttpStatus.BAD_REQUEST).body(urlUnsafe(cause))
            is RejectedExecutionException ->
                problemResponse(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Validation Busy",
                    "URL validation queue is full; retry later",
                )
            else -> cause
        }

    private fun unwrap(error: Throwable): Throwable =
        (error as? CompletionException)?.cause
            ?: (error as? ExecutionException)?.cause
            ?: error

    private fun problemResponse(
        status: HttpStatus,
        title: String,
        detail: String,
    ): ResponseEntity<ProblemDetail> =
        ResponseEntity.status(status).body(
            ProblemDetail.forStatusAndDetail(status, detail).apply {
                this.title = title
                type = URI.create("https://httpstatuses.com/${status.value()}")
            },
        )

    private fun extractVisitorToken(request: HttpServletRequest): String {
        val forwardedFor =
            request
                .getHeader("X-Forwarded-For")
                ?.split(",")
                ?.firstOrNull()
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
        val rawIp = forwardedFor ?: request.remoteAddr?.takeIf { it.isNotBlank() } ?: "unknown"

        val mac = Mac.getInstance("HmacSHA256")
        mac.init(
            SecretKeySpec(
                visitorTokenSecret.toByteArray(Charsets.UTF_8),
                "HmacSHA256",
            ),
        )
        val digest = mac.doFinal(rawIp.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
