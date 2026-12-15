package es.unizar.urlshortener.links.application

import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Async
import org.springframework.stereotype.Service
import java.util.concurrent.CompletableFuture

@Service
class AsyncCSVRowProcessor(
    private val createShortUrl: CreateShortUrl,
) {
    val logger = LoggerFactory.getLogger("AsyncCSVRowProcessor")

    @Async("csvRowExecutor")
    fun process(url: String): CompletableFuture<RowResult> {
        val result = createUrl(url)

        return CompletableFuture.completedFuture(result)
    }

    private fun createUrl(url: String): RowResult {
        try {
            val shortUrl = createShortUrl.create(url)
            return successfulRow(url, shortUrl.target)
        } catch (e: InvalidUrlException) {
            logger.warn("Invalid URL: {}", url, e)
        } catch (e: UrlNotReachableException) {
            logger.warn("URL is not reachable: {}", url, e)
        } catch (e: UnsafeUrlException) {
            logger.warn("Unsafe URL: {}", url, e)
        }
        return failedRow(url)
    }

    private fun successfulRow(
        url: String,
        shortUrl: String,
    ): RowResult = RowResult(url = url, shortUrl = shortUrl, status = "SUCCESS")

    private fun failedRow(url: String): RowResult = RowResult(url = url, shortUrl = "", status = "ERROR")
}
