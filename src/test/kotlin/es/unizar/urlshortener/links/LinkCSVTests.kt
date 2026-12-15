package es.unizar.urlshortener.links

import es.unizar.urlshortener.links.application.AsyncCSVRowProcessor
import es.unizar.urlshortener.links.application.LinkCSVService
import es.unizar.urlshortener.links.application.RowResult
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.mockito.junit.jupiter.MockitoExtension
import org.springframework.context.ApplicationEventPublisher
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@ExtendWith(MockitoExtension::class)
class LinkCSVTests {
    @Mock
    private lateinit var rowProcessor: AsyncCSVRowProcessor

    @Mock
    private lateinit var events: ApplicationEventPublisher

    private lateinit var service: LinkCSVService

    @BeforeEach
    fun setUp() {
        service =
            LinkCSVService(
                events = events,
                rowProcessor = rowProcessor,
            )
    }

    private fun processorWhen(
        url: String,
        shortUrl: String,
        status: String,
    ) {
        `when`(rowProcessor.process(url))
            .thenReturn(
                CompletableFuture.completedFuture(
                    RowResult(
                        url = url,
                        shortUrl = shortUrl,
                        status = status,
                    ),
                ),
            )
    }

    @Test
    fun `should generate CSV with original data and shortened URLs`() {
        val csvInput =
            """
            name,url
            Google,https://www.google.com
            GitHub,https://github.com
            """.trimIndent()

        processorWhen("https://www.google.com", "abc123", "SUCCESS")
        processorWhen("https://github.com", "def456", "SUCCESS")

        val result =
            service
                .processCsv(
                    csvInput.byteInputStream(),
                ).toString(Charsets.UTF_8)

        val expectedCsv =
            """
            name,url,shortUrl,status
            Google,https://www.google.com,abc123,SUCCESS
            GitHub,https://github.com,def456,SUCCESS
            """.trimIndent()

        assertEquals(
            expectedCsv.trim().replace("\r\n", "\n"),
            result.trim().replace("\r\n", "\n"),
        )
    }

    @Test
    fun `should ignore empty CSV rows`() {
        val csvInput =
            """
            name,url
            Google,https://www.google.com

            GitHub,https://github.com
            """.trimIndent()

        processorWhen("https://www.google.com", "abc123", "SUCCESS")
        processorWhen("https://github.com", "def456", "SUCCESS")

        val result =
            service
                .processCsv(csvInput.byteInputStream())
                .toString(Charsets.UTF_8)

        val expectedCsv =
            """
            name,url,shortUrl,status
            Google,https://www.google.com,abc123,SUCCESS
            GitHub,https://github.com,def456,SUCCESS
            """.trimIndent()

        assertEquals(
            expectedCsv.replace("\r\n", "\n"),
            result.trim().replace("\r\n", "\n"),
        )

        verify(rowProcessor, never()).process("")
    }

    private fun mockPendingProcessing(
        url: String,
        future: CompletableFuture<RowResult>,
        latch: CountDownLatch,
    ) {
        `when`(rowProcessor.process(url)).thenAnswer {
            latch.countDown()
            future
        }
    }

    private fun completeFuture(
        future: CompletableFuture<RowResult>,
        url: String,
        shortUrl: String,
    ) {
        future.complete(
            RowResult(
                url = url,
                shortUrl = shortUrl,
                status = "SUCCESS",
            ),
        )
    }

    private fun csvInput() =
        """
        name,url
        Google,https://www.google.com
        GitHub,https://github.com
        """.trimIndent()

    @Test
    fun `should process multiple CSV rows asynchronously`() {
        val googleFuture = CompletableFuture<RowResult>()
        val githubFuture = CompletableFuture<RowResult>()
        val latch = CountDownLatch(2)

        mockPendingProcessing("https://www.google.com", googleFuture, latch)
        mockPendingProcessing("https://github.com", githubFuture, latch)

        val executor = Executors.newSingleThreadExecutor()

        try {
            val task =
                executor.submit<String> {
                    service.processCsv(csvInput().byteInputStream()).toString(Charsets.UTF_8)
                }

            assertTrue(latch.await(2, TimeUnit.SECONDS))

            completeFuture(googleFuture, "https://www.google.com", "abc123")
            completeFuture(githubFuture, "https://github.com", "def456")

            val result = task.get(2, TimeUnit.SECONDS)

            assertTrue(result.contains("Google,https://www.google.com,abc123,SUCCESS"))
            assertTrue(result.contains("GitHub,https://github.com,def456,SUCCESS"))
        } finally {
            completeFuture(googleFuture, "https://www.google.com", "abc123")
            completeFuture(githubFuture, "https://github.com", "def456")
            executor.shutdownNow()
        }
    }

    @Test
    fun `should generate error status for invalid URL and not break`() {
        val invalidUrl = "not-a-valid-url"

        val csvInput =
            """
            name,url
            Invalid,$invalidUrl
            """.trimIndent()

        processorWhen(invalidUrl, "", "ERROR")

        val result =
            service
                .processCsv(csvInput.byteInputStream())
                .toString(Charsets.UTF_8)

        val expectedCsv =
            """
            name,url,shortUrl,status
            Invalid,$invalidUrl,,ERROR
            """.trimIndent()

        assertEquals(
            expectedCsv.replace("\r\n", "\n"),
            result.trim().replace("\r\n", "\n"),
        )
    }
}
