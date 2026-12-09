package es.unizar.urlshortener.streaming.adapters.events

import org.springframework.amqp.core.Binding
import org.springframework.amqp.core.BindingBuilder
import org.springframework.amqp.core.FanoutExchange
import org.springframework.amqp.core.Queue
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import java.util.UUID

/**
 * Sets up RabbitMQ for multi-replica live streaming (only active under the "broker" profile).
 * Each app instance gets its own private queue bound to a shared fanout exchange,
 * so clicks from any replica reach SSE clients on every replica.
 */
@Configuration(proxyBeanMethods = false)
@Profile("broker")
class RabbitLiveClickConfiguration(
    @Value("\${urlshortener.replica-id:local}")
    private val replicaId: String,
) {
    // Fanout exchange copies every click message to every bound queue (all replicas).
    @Bean
    fun liveClicksExchange(): FanoutExchange = FanoutExchange(EXCHANGE_NAME, true, false)

    // Private, temporary queue for this replica only (auto-deleted when the replica stops).
    @Bean
    fun liveClickReplicaQueue(): Queue = Queue("$EXCHANGE_NAME.$replicaId.${UUID.randomUUID()}", false, true, true)

    // Connects this replica's queue to the shared fanout exchange.
    @Bean
    fun liveClickReplicaBinding(
        liveClickReplicaQueue: Queue,
        liveClicksExchange: FanoutExchange,
    ): Binding = BindingBuilder.bind(liveClickReplicaQueue).to(liveClicksExchange)

    companion object {
        const val EXCHANGE_NAME = "live-clicks"
    }
}
