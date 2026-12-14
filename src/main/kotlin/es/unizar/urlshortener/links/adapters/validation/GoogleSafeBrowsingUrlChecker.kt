package es.unizar.urlshortener.links.adapters.validation

import es.unizar.urlshortener.links.application.SafeBrowsingUrlChecker
import es.unizar.urlshortener.links.application.UnsafeUrlException
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration

@Component
class GoogleSafeBrowsingUrlChecker(
    @Value("\${google.safe-browsing.api-key:}") private val apiKey: String,
    private val objectMapper: ObjectMapper,
    private val cachedLookup: CachedSafeBrowsingLookup,
) : SafeBrowsingUrlChecker {
    private val logger = LoggerFactory.getLogger(GoogleSafeBrowsingUrlChecker::class.java)

    private val httpClient =
        HttpClient
            .newBuilder()
            .connectTimeout(Duration.ofSeconds(2))
            .build()

    override fun check(url: String) { // main google safe browsing function, expects SAFE, UNSAFE or UNAVAILABLE
        when (lookup(url)) {
            SafeBrowsingResult.SAFE -> Unit
            SafeBrowsingResult.UNSAFE -> throw UnsafeUrlException(url)
            SafeBrowsingResult.UNAVAILABLE -> Unit
        }
    }

    private fun lookup(url: String): SafeBrowsingResult =
        // api-key has to be configured to use the google service, see README
        // if it has not been configured google safe browsing will basically not be used, and the redirect just passed on
        if (apiKey.isBlank()) {
            SafeBrowsingResult.UNAVAILABLE
        } else {
            // go to class that handles caching: SAFE urls will be cached to avoid calling the POST to google every time
            // lambda will be executed in CachedSafeBrowsingLookup only if no cache hit
            cachedLookup.lookup(url) { lookupUrl -> urlReturnedUnsafe(lookupUrl) }
        }

    private fun urlReturnedUnsafe(url: String): SafeBrowsingResult =
        try {
            executePostRequest(url)
            // just check if google is UNAVAILABLE
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            logger.warn("Google Safe Browsing request was interrupted; allowing URL creation", e)
            SafeBrowsingResult.UNAVAILABLE
        } catch (e: java.io.IOException) {
            logger.warn("Google Safe Browsing request failed; allowing URL creation", e)
            SafeBrowsingResult.UNAVAILABLE
        } catch (e: tools.jackson.core.JacksonException) {
            logger.warn("Google Safe Browsing response could not be read; allowing URL creation", e)
            SafeBrowsingResult.UNAVAILABLE
        }

    private fun executePostRequest(url: String): SafeBrowsingResult {
        // request to google service
        val response = httpClient.send(constructPostRequest(url), HttpResponse.BodyHandlers.ofString())

        if (response.statusCode() != 200) { // Google Safe Browsing request failed but still allowing URL creation
            return SafeBrowsingResult.UNAVAILABLE
        }

        val matches = objectMapper.readTree(response.body()).path("matches")
        return if (matches.isArray && matches.size() > 0) SafeBrowsingResult.UNSAFE else SafeBrowsingResult.SAFE
    }

    private fun constructPostRequest(url: String): HttpRequest {
        val requestBody =
            mapOf<String, Any>(
                "client" to mapOf("clientId" to "urlShortener", "clientVersion" to "1.0.0"),
                "threatInfo" to
                    mapOf<String, Any>(
                        "threatTypes" to listOf("MALWARE", "SOCIAL_ENGINEERING", "UNWANTED_SOFTWARE"),
                        "platformTypes" to listOf("ANY_PLATFORM"),
                        "threatEntryTypes" to listOf("URL"),
                        "threatEntries" to listOf(mapOf("url" to url)),
                    ),
            )
        val requestUri =
            URI.create(
                "https://safebrowsing.googleapis.com/v4/threatMatches:find?key=${URLEncoder.encode(
                    apiKey,
                    StandardCharsets.UTF_8,
                )}",
            )
        val request =
            HttpRequest
                .newBuilder(requestUri)
                .timeout(Duration.ofSeconds(3))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(requestBody)))
                .build()
        return request
    }
}
