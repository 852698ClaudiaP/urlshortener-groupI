package es.unizar.urlshortener.links.adapters.scheduling

import es.unizar.urlshortener.links.application.DeleteExpiredShortUrls
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Instant

@Component
class ExpiredShortUrlSweep(
    private val deleteExpiredShortUrls: DeleteExpiredShortUrls,
) {
    // call everyday at midnight function to delete expired Urls (not async!)
    @Scheduled(cron = "0 0 0 * * *", zone = "Europe/Madrid")
    @SchedulerLock(name = "sweepExpiredUrls")
    fun removeUrls() {
        deleteExpiredShortUrls.delete(Instant.now())
    }
}
