package es.unizar.urlshortener.links

import java.time.Instant
import java.util.UUID

/**
 * Published after all the rows from a CSV are persisted.
 */
data class CSVUploadedEvent(
    val uploadId: UUID,
    val totalRows: Int,
    val successfulRows: Int,
    val failedRows: Int,
    val occurredAt: Instant = Instant.now(),
)
