package es.unizar.urlshortener.links.domain

data class CSVRow(
    val hash: String,
    val uploadHash: String,
    val url: String,
    val shortUrlHash: String,
    var status: String,
)
