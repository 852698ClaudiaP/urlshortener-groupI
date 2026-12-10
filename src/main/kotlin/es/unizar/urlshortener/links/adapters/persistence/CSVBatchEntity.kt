package es.unizar.urlshortener.links.adapters.persistence

import es.unizar.urlshortener.links.domain.CSVBatch
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "csv_batch")
class CSVBatchEntity(
    @Id
    val hash: String,
    val totalRows: kotlin.Int,
    val successfulRows: kotlin.Int,
    val failedRows: kotlin.Int,
    val status: String,
)

fun CSVBatch.toEntity() =
    CSVBatchEntity(
        hash = hash,
        totalRows = totalRows,
        successfulRows = successfulRows,
        failedRows = failedRows,
        status = status,
    )

fun CSVBatchEntity.toDomain() =
    CSVBatch(
        hash = hash,
        totalRows = totalRows,
        successfulRows = successfulRows,
        failedRows = failedRows,
        status = status,
    )
