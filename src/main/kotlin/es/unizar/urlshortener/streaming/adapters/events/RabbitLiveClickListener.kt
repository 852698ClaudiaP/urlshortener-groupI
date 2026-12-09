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
 * Broker-backed primary event adapter active under the `broker` profile.
 * Consumes externalized [LiveClickEvent] JSON payloads from this replica's
 * fan-out queue and broadcasts them to locally connected SSE subscribers.
 */
@Component
@Profile("broker")
class RabbitLiveClickListener(
    private val broadcastLiveClick: BroadcastLiveClick,
    private val objectMapper: ObjectMapper,
) {
    private val logger = LoggerFactory.getLogger(RabbitLiveClickListener::class.java)

    @RabbitListener(queues = ["#{liveClickReplicaQueue.name}"])
    fun onMessage(message: Message) {
        val event =
            try {
                objectMapper.readValue(message.body, LiveClickEvent::class.java)
            } catch (ex: JacksonException) {
                logger.warn("Ignoring malformed LiveClickEvent payload from RabbitMQ: {}", ex.message)
                return
            }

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
