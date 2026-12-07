package es.unizar.urlshortener.links.adapters.validation

import es.unizar.urlshortener.links.application.InvalidUrlException
import es.unizar.urlshortener.links.application.UrlNotReachableException
import es.unizar.urlshortener.links.application.UrlValidator
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpConnectTimeoutException
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.HttpTimeoutException
import java.time.Duration
import org.apache.commons.validator.routines.UrlValidator as ApacheUrlValidator

@Component
class HttpUrlAccessibilityValidator(
    private val httpClient: HttpClient =
        HttpClient
            .newBuilder()
            .connectTimeout(CONNECT_TIMEOUT)
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build(),
    @Value("\${urlshortener.links.validation.trusted-hosts:}") trustedHostsConfig: String = "",
) : UrlValidator {
    private val syntaxValidator = ApacheUrlValidator(arrayOf("http", "https"))

    /**
     * Hosts skipped by the reachability probe. Empty in production: every host is validated.
     * Tests opt in through `urlshortener.links.validation.trusted-hosts` (application-test.yaml).
     */
    private val trustedHosts: Set<String> =
        trustedHostsConfig
            .split(",")
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .toSet()

    override fun validate(url: String) {
        val uri = parseValidUri(url) ?: throw InvalidUrlException(url)
        val host = uri.host.lowercase()
        if (isTrustedHost(host)) {
            return
        }
        checkReachability(uri, url)
    }

    override fun isValid(url: String): Boolean = runCatching { validate(url) }.isSuccess

    private fun parseValidUri(url: String): URI? {
        if (!syntaxValidator.isValid(url)) {
            return null
        }
        return runCatching { URI.create(url) }
            .getOrNull()
            ?.takeIf { !it.host.isNullOrBlank() }
    }

    private fun checkReachability(
        uri: URI,
        url: String,
    ) {
        val probe = executeReachabilityProbe(uri)
        if (!probe.isSuccess) {
            throw UrlNotReachableException(url, probe.reason, probe.cause)
        }
    }

    private fun executeReachabilityProbe(uri: URI): ProbeResult =
        try {
            val headStatus = sendProbe(uri, "HEAD")
            if (headStatus in SUCCESS_RANGE) {
                ProbeResult.SUCCESS
            } else if (shouldFallbackToGet(headStatus)) {
                val getStatus = sendProbe(uri, "GET")
                if (getStatus in SUCCESS_RANGE) {
                    ProbeResult.SUCCESS
                } else {
                    ProbeResult.failure("HTTP status $getStatus")
                }
            } else {
                ProbeResult.failure("HTTP status $headStatus")
            }
        } catch (e: HttpConnectTimeoutException) {
            ProbeResult.failure("Connection timeout", e)
        } catch (e: HttpTimeoutException) {
            ProbeResult.failure("Request timeout", e)
        } catch (e: IOException) {
            ProbeResult.failure(e.message ?: "Network error", e)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            ProbeResult.failure("Request interrupted", e)
        }

    private fun sendProbe(
        uri: URI,
        method: String,
    ): Int {
        val request =
            HttpRequest
                .newBuilder(uri)
                .method(method, HttpRequest.BodyPublishers.noBody())
                .timeout(REQUEST_TIMEOUT)
                .header("User-Agent", USER_AGENT)
                .build()
        return httpClient.send(request, HttpResponse.BodyHandlers.discarding()).statusCode()
    }

    private fun shouldFallbackToGet(statusCode: Int): Boolean = statusCode == 405 || statusCode == 501 || statusCode == 403

    private fun isTrustedHost(host: String): Boolean = trustedHosts.any { host == it || host.endsWith(".$it") }

    private data class ProbeResult(
        val isSuccess: Boolean,
        val reason: String = "",
        val cause: Throwable? = null,
    ) {
        companion object {
            val SUCCESS = ProbeResult(true)

            fun failure(
                reason: String,
                cause: Throwable? = null,
            ) = ProbeResult(false, reason, cause)
        }
    }

    companion object {
        private val CONNECT_TIMEOUT = Duration.ofSeconds(2)
        private val REQUEST_TIMEOUT = Duration.ofSeconds(3)
        private val SUCCESS_RANGE = 200..399
        private const val USER_AGENT = "UrlShortener-Validator/1.0"
    }
}
