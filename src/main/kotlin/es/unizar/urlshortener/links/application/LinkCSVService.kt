package es.unizar.urlshortener.links.application

import es.unizar.urlshortener.links.CSVRowRequestedEvent
import es.unizar.urlshortener.links.CSVUploadedEvent
import es.unizar.urlshortener.links.domain.CSVBatch
import es.unizar.urlshortener.links.domain.CSVRow
import org.apache.commons.csv.CSVFormat
import org.apache.commons.csv.CSVParser
import org.apache.commons.csv.CSVPrinter
import org.apache.commons.csv.CSVRecord
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets.UTF_8
import java.util.UUID

@Service
class LinkCSVService(
    private val createShortUrl: CreateShortUrl,
    private val events: ApplicationEventPublisher,
    private val codes: CSVCodeSource,
    private val csvStore: CSVBatchStore,
    private val csvRowStore: CSVRowStore,
) {
    private val logger = LoggerFactory.getLogger(LinkCSVService::class.java)

    private data class ProcessingStats(
        var totalRows: Int = 0,
        var successfulRows: Int = 0,
        var failedRows: Int = 0,
    )

    private data class RowResult(
        val shortUrl: String,
        val status: String,
    )

    data class ParsedCSVRow(
        val rowNumber: Int,
        val values: Map<String, String>,
    ) {
        val url: String
            get() = values["url"].orEmpty()
    }

    @Transactional
    fun processCsv(input: InputStream) {
        val uploadHash = codes.next()

        val rows = parseCsv(input)

        csvStore.insert(
            CSVBatch(
                hash = uploadHash,
                totalRows = rows.size,
                successfulRows = 0,
                failedRows = 0,
                status = "PROCESSING",
            ),
        )

        rows.forEach { row ->
            val rowHash = codes.next()

            csvRowStore.insert(
                CSVRow(
                    hash = rowHash,
                    uploadId = uploadHash,
                    url = row.url,
                    shortUrl = null,
                    status = "PENDING",
                ),
            )

            events.publishEvent(
                CSVRowRequestedEvent(
                    uploadHash = uploadHash,
                    rowHash = rowHash,
                    url = row.url,
                ),
            )
        }
    }

    private fun parseCsv(input: InputStream): List<ParsedCSVRow> {
        InputStreamReader(input, UTF_8).use { reader ->

            val format =
                CSVFormat.RFC4180
                    .builder()
                    .setHeader()
                    .setSkipHeaderRecord(true)
                    .get()

            format.parse(reader).use { parser ->

                val headers = parser.headerNames

                require("url" in headers) {
                    "CSV must contain a 'url' column"
                }

                return parser.records.mapIndexed { index, record ->
                    ParsedCSVRow(
                        rowNumber = index + 1,
                        values =
                            headers.associateWith { header ->
                                record.get(header)
                            },
                    )
                }
            }
        }
    }

    private fun createParser(input: InputStream): CSVParser {
        InputStreamReader(input, UTF_8).use { reader ->
            val parser =
                CSVFormat.RFC4180
                    .builder()
                    .setHeader()
                    .setSkipHeaderRecord(true)
                    .get()
                    .parse(reader)

            return parser
        }
    }

    private fun createPrinter(
        output: ByteArrayOutputStream,
        headers: List<String>,
    ): CSVPrinter {
        val outputHeaders = headers + listOf("shortUrl", "status")

        OutputStreamWriter(output, UTF_8).use { writer ->
            val printer =
                CSVPrinter(
                    writer,
                    CSVFormat.RFC4180
                        .builder()
                        .setHeader(*outputHeaders.toTypedArray())
                        .get(),
                )
            return printer
        }
    }

    private fun processRecord(
        record: CSVRecord,
        headers: List<String>,
        printer: CSVPrinter,
        stats: ProcessingStats,
    ) {
        stats.totalRows++

        val originalValues = headers.map { record.get(it) }
        val url = record.get("url").trim()
        val result = createUrl(url, stats)

        printer.printRecord(
            originalValues + listOf(result.shortUrl, result.status),
        )
    }

    private fun createUrl(
        url: String,
        stats: ProcessingStats,
    ): RowResult =
        try {
            val created = createShortUrl.create(url)
            stats.successfulRows++

            RowResult(
                shortUrl = created.hash,
                status = "CREATED",
            )
        } catch (e: InvalidUrlException) {
            handleFailure(stats, e)
        } catch (e: UrlNotReachableException) {
            handleFailure(stats, e)
        }

    private fun handleFailure(
        stats: ProcessingStats,
        exception: Exception,
    ): RowResult {
        stats.failedRows++

        logger.warn("Failed to create short URL", exception)

        return RowResult(
            shortUrl = "",
            status = "ERROR",
        )
    }

    private fun publishEvent(stats: ProcessingStats) {
        events.publishEvent(
            CSVUploadedEvent(
                uploadId = UUID.randomUUID(),
                totalRows = stats.totalRows,
                successfulRows = stats.successfulRows,
                failedRows = stats.failedRows,
            ),
        )
    }
}
