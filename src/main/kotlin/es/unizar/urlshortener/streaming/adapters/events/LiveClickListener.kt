package es.unizar.urlshortener.streaming.adapters.events

import es.unizar.urlshortener.clicks.LiveClickEvent
import es.unizar.urlshortener.streaming.application.BroadcastLiveClick
import es.unizar.urlshortener.streaming.application.LiveClickMessage
import org.springframework.context.annotation.Profile
import org.springframework.modulith.events.ApplicationModuleListener
import org.springframework.stereotype.Component

/**
 * In-process listener used when the "broker" profile is OFF (local dev and default tests).
 * It reads LiveClickEvent directly inside the same app instance instead of using RabbitMQ.
 */
@Component
@Profile("!broker")
class LiveClickListener(
    private val broadcastLiveClick: BroadcastLiveClick,
) {
    // Runs automatically after RecordClickService's transaction commits,
    // then forwards the click to all connected SSE listeners in this app.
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
