package es.unizar.urlshortener.links.domain

data class CSVBatch(
    val hash: String,
    val totalRows: kotlin.Int,
    val successfulRows: kotlin.Int,
    val failedRows: kotlin.Int,
    val status: String,
)
