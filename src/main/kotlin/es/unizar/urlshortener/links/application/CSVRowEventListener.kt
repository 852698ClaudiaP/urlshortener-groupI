package es.unizar.urlshortener.links.application

import es.unizar.urlshortener.links.CSVRowRequestedEvent
import org.springframework.modulith.events.ApplicationModuleListener
import org.springframework.stereotype.Component

@Component
class CSVRowEventListener(
    private val createShortUrl: CreateShortUrl,
    private val rowStore: CSVRowStore,
) {
    @ApplicationModuleListener
    fun handle(event: CSVRowRequestedEvent) {
        try {
            if (!rowStore.tryMarkProcessing(event.rowHash)) {
                return
            }
            val created = createShortUrl.create(event.url)

            rowStore.markCreated(
                rowHash = event.rowHash,
                shortUrl = created.hash,
            )
        } catch (e: InvalidUrlException) {
            rowStore.markFailed(event.rowHash) // , "Invalid URL"
        } catch (e: UrlNotReachableException) {
            rowStore.markFailed(event.rowHash) // , "URL is not reachable"
        }
    }
}
