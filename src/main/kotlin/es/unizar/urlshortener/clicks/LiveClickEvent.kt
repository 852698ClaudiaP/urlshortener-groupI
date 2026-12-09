package es.unizar.urlshortener.clicks

import org.springframework.modulith.events.Externalized
import java.time.Instant
import java.util.UUID

/**
 * Domain event published when a click has been successfully recorded,
 * intended for real-time consumers (such as the streaming module).
 *
 * Externalized via Spring Modulith's transactional outbox to the RabbitMQ
 * fanout exchange `live-clicks` when the `broker` profile is active.
 */
@Externalized("live-clicks::click")
data class LiveClickEvent(
    val hash: String,
    val occurredAt: Instant = Instant.now(),
    val eventId: UUID = UUID.randomUUID(),
    val sourceReplica: String = "local",
)
