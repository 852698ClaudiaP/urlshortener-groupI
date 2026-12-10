package es.unizar.urlshortener.links.application

import es.unizar.urlshortener.links.CSVRowRequestedEvent
import es.unizar.urlshortener.links.CSVUploadedEvent
import es.unizar.urlshortener.links.domain.CSVBatch
import es.unizar.urlshortener.links.domain.CSVRow
import org.springframework.context.ApplicationEventPublisher
import org.springframework.modulith.events.ApplicationModuleListener
import org.springframework.stereotype.Component
import java.time.Instant

@Component
class CSVRowEventListener(
    private val createShortUrl: CreateShortUrl,
    private val rowStore: CSVRowStore,
    private val batchStore: CSVBatchStore,
    private val events: ApplicationEventPublisher,
) {
    @ApplicationModuleListener
    fun handle(event: CSVRowRequestedEvent) {
        val row = rowStore.findById(event.rowHash).orElseThrow()
        val batch = batchStore.findById(event.uploadHash).orElseThrow()
        try {
            createShortUrl.create(event.url)
            successfulRow(row, batch)
        } catch (e: InvalidUrlException) {
            failedRow(row, batch)
        } catch (e: UrlNotReachableException) {
            failedRow(row, batch)
        }
    }

    fun successfulRow(
        row: CSVRow,
        batch: CSVBatch,
    ) {
        row.status = "SUCCESS"
        rowStore.update(row)

        batch.successfulRows++
        checkFinishedBatch(batch)
        batchStore.update(batch)
    }

    fun failedRow(
        row: CSVRow,
        batch: CSVBatch,
    ) {
        row.status = "FAILED"
        rowStore.update(row)

        batch.failedRows++
        checkFinishedBatch(batch)
        batchStore.update(batch)
    }

    fun checkFinishedBatch(batch: CSVBatch) {
        if (batch.successfulRows + batch.failedRows == batch.totalRows) {
            batch.status = "SUCCESS"
            events.publishEvent(
                CSVUploadedEvent(
                    uploadHash = batch.hash,
                    totalRows = batch.totalRows,
                    successfulRows = batch.successfulRows,
                    failedRows = batch.failedRows,
                    occurredAt = Instant.now(),
                ),
            )
        }
    }
}
