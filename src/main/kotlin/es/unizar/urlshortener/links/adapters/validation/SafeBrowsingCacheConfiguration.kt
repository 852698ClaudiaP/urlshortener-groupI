package es.unizar.urlshortener.links.adapters.validation

import org.springframework.cache.CacheManager
import org.springframework.cache.annotation.Cacheable
import org.springframework.cache.annotation.EnableCaching
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

enum class SafeBrowsingResult {
    SAFE,
    UNSAFE,
    UNAVAILABLE,
}

@Configuration
@EnableCaching
class SafeBrowsingCacheConfiguration

@Component
class CachedSafeBrowsingLookup(
    private val cacheManager: CacheManager,
) {
    // this alone is responsable for caching
    @Cacheable(
        cacheNames = ["safeBrowsing"],
        key = "#url",
        // this line checks whether the result is safe and only caches if it is safe
        unless = "#result != T(es.unizar.urlshortener.links.adapters.validation.SafeBrowsingResult).SAFE",
    )
    fun lookup(
        url: String,
        lookup: (String) -> SafeBrowsingResult,
    ): SafeBrowsingResult = lookup(url)

    @Scheduled(fixedRate = 300_000L, initialDelay = 300_000L) // clear Cache every 5 minutes
    fun evictExpiredSafeResults() {
        cacheManager.getCache("safeBrowsing")?.clear()
    }
}
