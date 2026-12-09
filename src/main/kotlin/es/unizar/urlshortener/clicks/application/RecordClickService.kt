package es.unizar.urlshortener.clicks.application

import es.unizar.urlshortener.clicks.ClickLoggedEvent
import es.unizar.urlshortener.clicks.LiveClickEvent
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class RecordClickService(
    private val store: ClickStore,
    private val events: ApplicationEventPublisher,
    // Identifies which app instance handled this click (defaults to "local").
    @Value("\${urlshortener.replica-id:local}")
    private val replicaId: String = "local",
) : RecordClick {
    // Runs inside one database transaction so saving the click and queuing the event
    // either both succeed or both roll back together.
    @Transactional
    override fun record(event: ClickLoggedEvent) {
        // Skip if we already saved a click with this exact eventId.
        if (store.existsByEventId(event.eventId)) return
        // Save the click row in the clicks database table.
        store.save(event.toClick())
        // Publish LiveClickEvent so live stream listeners (and RabbitMQ if enabled) receive it.
        events.publishEvent(
            LiveClickEvent(
                hash = event.hash,
                occurredAt = event.occurredAt,
                eventId = event.eventId,
                sourceReplica = replicaId,
            ),
        )
    }
}

fun ClickLoggedEvent.toClick() = Click(hash = hash, occurredAt = occurredAt, eventId = eventId)
