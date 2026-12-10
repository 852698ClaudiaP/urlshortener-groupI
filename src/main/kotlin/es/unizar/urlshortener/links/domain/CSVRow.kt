package es.unizar.urlshortener.links.domain

data class CSVRow(
    val hash: String,
    val uploadId: String,
    val url: String,
    val shortUrl: ShortUrl?,
    val status: String,
)
