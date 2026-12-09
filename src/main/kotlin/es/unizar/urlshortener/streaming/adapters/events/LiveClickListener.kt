package es.unizar.urlshortener.streaming.adapters.events

import es.unizar.urlshortener.clicks.LiveClickEvent
import es.unizar.urlshortener.streaming.application.BroadcastLiveClick
import es.unizar.urlshortener.streaming.application.LiveClickMessage
import org.springframework.context.annotation.Profile
import org.springframework.modulith.events.ApplicationModuleListener
import org.springframework.stereotype.Component

/**
 * In-process fallback listener active when the external `broker` profile is disabled
 * (local development, unit/integration tests, and single-profile Compose runs).
 */
@Component
@Profile("!broker")
class LiveClickListener(
    private val broadcastLiveClick: BroadcastLiveClick,
) {
    @ApplicationModuleListener
    fun on(event: LiveClickEvent) {
        broadcastLiveClick.broadcast(
            LiveClickMessage(
                hash = event.hash,
                timestamp = event.occurredAt.toEpochMilli(),
                eventId = event.eventId.toString(),
                sourceReplica = event.sourceReplica,
            ),
        )
    }
}
