package es.unizar.urlshortener.links.domain

data class CSVBatch(
    val hash: String,
    val totalRows: Int,
    var successfulRows: Int,
    var failedRows: Int,
    var status: String,
)
