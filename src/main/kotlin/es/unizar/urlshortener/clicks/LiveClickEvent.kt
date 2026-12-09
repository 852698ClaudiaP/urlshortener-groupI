package es.unizar.urlshortener.clicks

import org.springframework.modulith.events.Externalized
import java.time.Instant
import java.util.UUID

/**
 * Event sent out every time a new click is saved.
 * The streaming module listens to it to push live updates to connected users.
 *
 * When the "broker" profile is active, @Externalized tells Spring Modulith
 * to also forward this event to the "live-clicks" fanout exchange in RabbitMQ.
 */
@Externalized("live-clicks::click")
data class LiveClickEvent(
    // Short code of the link that was clicked.
    val hash: String,
    // Exact time when the click happened.
    val occurredAt: Instant = Instant.now(),
    // Unique ID for this click event, used to ignore duplicates.
    val eventId: UUID = UUID.randomUUID(),
    // Name of the app instance (for example app1 or app2) that handled the click.
    val sourceReplica: String = "local",
)
