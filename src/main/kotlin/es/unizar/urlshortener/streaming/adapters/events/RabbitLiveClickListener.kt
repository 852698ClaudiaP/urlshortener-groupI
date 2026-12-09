package es.unizar.urlshortener.streaming.adapters.events

import es.unizar.urlshortener.clicks.LiveClickEvent
import es.unizar.urlshortener.streaming.application.BroadcastLiveClick
import es.unizar.urlshortener.streaming.application.LiveClickMessage
import org.slf4j.LoggerFactory
import org.springframework.amqp.core.Message
import org.springframework.amqp.rabbit.annotation.RabbitListener
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import tools.jackson.core.JacksonException
import tools.jackson.databind.ObjectMapper

/**
 * RabbitMQ listener used when the "broker" profile is active.
 * Reads click events from this replica's private queue and pushes them
 * to SSE clients connected to this app instance.
 */
@Component
@Profile("broker")
class RabbitLiveClickListener(
    private val broadcastLiveClick: BroadcastLiveClick,
    private val objectMapper: ObjectMapper,
) {
    private val logger = LoggerFactory.getLogger(RabbitLiveClickListener::class.java)

    // Listens to the queue created in RabbitLiveClickConfiguration for this replica.
    @RabbitListener(queues = ["#{liveClickReplicaQueue.name}"])
    fun onMessage(message: Message) {
        // Parse the JSON message into a LiveClickEvent; ignore bad JSON so the listener stays up.
        val event =
            try {
                objectMapper.readValue(message.body, LiveClickEvent::class.java)
            } catch (ex: JacksonException) {
                logger.warn("Ignoring malformed LiveClickEvent payload from RabbitMQ: {}", ex.message)
                return
            }

        // Send the click to matching SSE subscribers on this replica.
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
