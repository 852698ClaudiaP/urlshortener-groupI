package es.unizar.urlshortener.links.adapters.persistence

import es.unizar.urlshortener.links.domain.CSVRow
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import kotlin.String

@Entity
@Table(name = "csv_row")
class CSVRowEntity(
    @Id
    val hash: String,
    val uploadHash: String,
    val url: String,
    val shortUrlHash: String,
    val status: String,
)

fun CSVRow.toEntity() =
    CSVRowEntity(
        hash = hash,
        uploadHash = uploadHash,
        url = url,
        shortUrlHash = shortUrlHash,
        status = status,
    )

fun CSVRowEntity.toDomain() =
    CSVRow(
        hash = hash,
        uploadHash = uploadHash,
        url = url,
        shortUrlHash = shortUrlHash,
        status = status,
    )
