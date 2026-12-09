package es.unizar.urlshortener.analytics.adapters.web

import es.unizar.urlshortener.analytics.application.GetLinkStats
import es.unizar.urlshortener.analytics.application.LinkStats
import es.unizar.urlshortener.analytics.application.StatsNotFoundException
import org.springframework.http.HttpStatus
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.http.ResponseEntity.ok
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController
import java.net.URI
import java.time.Instant

data class LinkStatsResponse(
    val hash: String,
    val totalClicks: Long,
    val expiresAt: Instant?,
    val uniqueVisitors: Long,
    val lastClick: Instant?,
    val recentClickRate: Double,
)

@RestController
class AnalyticsController(
    private val getLinkStats: GetLinkStats,
) {
    @GetMapping("/api/stats/{hash}")
    fun stats(
        @PathVariable hash: String,
    ): ResponseEntity<LinkStatsResponse> {
        val stats = getLinkStats.findByHash(hash) ?: throw StatsNotFoundException(hash)
        return ok(stats.toResponse())
    }

    @ExceptionHandler(StatsNotFoundException::class)
    fun statsNotFound(ex: StatsNotFoundException): ProblemDetail =
        ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.message ?: "stats not found").apply {
            title = "Stats Not Found"
            type = URI.create("https://httpstatuses.com/404")
        }
}

private fun LinkStats.toResponse() =
    LinkStatsResponse(
        hash = hash,
        totalClicks = totalClicks,
        expiresAt = expiresAt,
        uniqueVisitors = uniqueVisitors,
        lastClick = lastClick,
        recentClickRate = recentClickRate,
    )
