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
 * Declares the Level-4 RabbitMQ fan-out topology for live click streaming.
 *
 * Each application replica binds its own exclusive auto-delete queue to the
 * durable `live-clicks` fanout exchange so clicks recorded on replica A are
 * pushed in real time to SSE clients connected to replica B.
 */
@Configuration(proxyBeanMethods = false)
@Profile("broker")
class RabbitLiveClickConfiguration(
    @Value("\${urlshortener.replica-id:local}")
    private val replicaId: String,
) {
    @Bean
    fun liveClicksExchange(): FanoutExchange = FanoutExchange(EXCHANGE_NAME, true, false)

    @Bean
    fun liveClickReplicaQueue(): Queue = Queue("$EXCHANGE_NAME.$replicaId.${UUID.randomUUID()}", false, true, true)

    @Bean
    fun liveClickReplicaBinding(
        liveClickReplicaQueue: Queue,
        liveClicksExchange: FanoutExchange,
    ): Binding = BindingBuilder.bind(liveClickReplicaQueue).to(liveClicksExchange)

    companion object {
        const val EXCHANGE_NAME = "live-clicks"
    }
}
