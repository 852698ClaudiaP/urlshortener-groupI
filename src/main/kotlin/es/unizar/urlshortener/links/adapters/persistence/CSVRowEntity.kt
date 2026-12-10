package es.unizar.urlshortener.links.adapters.persistence

import es.unizar.urlshortener.links.domain.CSVRow
import es.unizar.urlshortener.links.domain.ShortUrl
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import kotlin.String

@Entity
@Table(name = "csv_row")
class CSVRowEntity(
    @Id
    val hash: String,
    val uploadId: String,
    val url: String,
    val shortUrl: ShortUrl?,
    val status: String,
)

fun CSVRow.toEntity() =
    CSVRowEntity(
        hash = hash,
        uploadId = uploadId,
        url = url,
        shortUrl = shortUrl,
        status = status,
    )

fun CSVRowEntity.toDomain() =
    CSVRow(
        hash = hash,
        uploadId = uploadId,
        url = url,
        shortUrl = shortUrl,
        status = status,
    )
