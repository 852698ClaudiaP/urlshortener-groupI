package es.unizar.urlshortener.links.application

import es.unizar.urlshortener.links.CSVUploadedEvent
import org.apache.commons.csv.CSVFormat
import org.apache.commons.csv.CSVParser
import org.apache.commons.csv.CSVPrinter
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets.UTF_8
import java.util.UUID
import java.util.concurrent.CompletableFuture
import kotlin.String
import kotlin.collections.map
import kotlin.collections.plus
import kotlin.collections.zip
import kotlin.sequences.chunked
import kotlin.sequences.forEach

@Service
class LinkCSVService(
    private val events: ApplicationEventPublisher,
    private val rowProcessor: AsyncCSVRowProcessor,
) {
    private data class ProcessingStats(
        var totalRows: Int = 0,
        var successfulRows: Int = 0,
        var failedRows: Int = 0,
    )

    fun processCsv(input: InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val stats = ProcessingStats()

        processInput(input, output, stats)
        publishCSVUploadedEvent(stats)

        return output.toByteArray()
    }

    private fun processInput(
        input: InputStream,
        output: ByteArrayOutputStream,
        stats: ProcessingStats,
    ) {
        InputStreamReader(input, UTF_8).use { reader ->
            val parser = createParser(reader)

            parser.use {
                val headers = parser.headerNames
                require("url" in headers) {
                    "CSV must contain a 'url' column"
                }
                val inputHeaders =
                    headers.filterNot {
                        it == "shortUrl" || it == "status"
                    }
                val outputHeaders = inputHeaders + listOf("shortUrl", "status")

                OutputStreamWriter(output, UTF_8).use { writer ->
                    val printer = createPrinter(outputHeaders, writer)
                    printer.use {
                        processRecords(parser, inputHeaders, printer, stats)
                    }
                }
            }
        }
    }

    private fun processRecords(
        parser: CSVParser,
        inputHeaders: List<String>,
        printer: CSVPrinter,
        stats: ProcessingStats,
    ) {
        parser
            .asSequence()
            .filter { record -> !record.values().all { it.isBlank() } }
            .chunked(100)
            .forEach { records ->
                // limit of 100 at the same time
                val futures =
                    records.map { record ->
                        rowProcessor.process(record.get("url").trim())
                    }

                CompletableFuture.allOf(*futures.toTypedArray()).join()

                records.zip(futures).forEach { (record, future) ->
                    val result = future.join()
                    val originalValues = inputHeaders.map { record.get(it) }

                    printer.printRecord(
                        originalValues + listOf(result.shortUrl, result.status),
                    )

                    stats.totalRows++
                    if (result.status == "SUCCESS") {
                        stats.successfulRows++
                    } else {
                        stats.failedRows++
                    }
                }
            }
    }

    private fun createParser(reader: InputStreamReader): CSVParser =
        CSVFormat.RFC4180
            .builder()
            .setHeader()
            .setSkipHeaderRecord(true)
            .get()
            .parse(reader)

    private fun createPrinter(
        outputHeaders: List<String>,
        writer: OutputStreamWriter,
    ): CSVPrinter =
        CSVPrinter(
            writer,
            CSVFormat.RFC4180
                .builder()
                .setHeader(*outputHeaders.toTypedArray())
                .get(),
        )

    private fun publishCSVUploadedEvent(stats: ProcessingStats) {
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
