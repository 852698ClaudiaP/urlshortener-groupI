package es.unizar.urlshortener.links

/**
 * Published after a short URL from a CSV is requested.
 */
data class CSVRowRequestedEvent(
    val uploadHash: String,
    val rowHash: String,
    val url: String,
)
