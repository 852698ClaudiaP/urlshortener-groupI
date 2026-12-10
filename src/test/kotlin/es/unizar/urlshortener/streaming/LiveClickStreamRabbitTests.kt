package es.unizar.urlshortener.streaming

import com.jayway.jsonpath.JsonPath.read
import es.unizar.urlshortener.RabbitContainer
import es.unizar.urlshortener.clicks.LiveClickEvent
import es.unizar.urlshortener.streaming.adapters.events.RabbitLiveClickConfiguration
import es.unizar.urlshortener.streaming.application.LiveClickMessage
import es.unizar.urlshortener.streaming.application.RegisterLiveClickListener
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.amqp.core.AmqpAdmin
import org.springframework.amqp.core.BindingBuilder
import org.springframework.amqp.core.FanoutExchange
import org.springframework.amqp.core.Message
import org.springframework.amqp.core.Queue
import org.springframework.amqp.rabbit.core.RabbitTemplate
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.request
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.testcontainers.junit.jupiter.Testcontainers
import tools.jackson.databind.ObjectMapper
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Integration tests using a real RabbitMQ container (skipped if Docker is unavailable).
 * Runs this app as "replica-a" with the "broker" profile active to test cross-replica fan-out.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = ["urlshortener.replica-id=replica-a"])
@AutoConfigureMockMvc
@ActiveProfiles("test", "broker")
@Import(RabbitContainer::class)
class LiveClickStreamRabbitTests {
    @Autowired
    lateinit var mockMvc: MockMvc

    @Autowired
    lateinit var registerListener: RegisterLiveClickListener

    @Autowired
    lateinit var amqpAdmin: AmqpAdmin

    @Autowired
    lateinit var rabbitTemplate: RabbitTemplate

    @Autowired
    lateinit var liveClicksExchange: FanoutExchange

    @Autowired
    lateinit var objectMapper: ObjectMapper

    // Simulates a second replica ("replica-b") bound to the same exchange, triggers one click,
    // and checks that both replica-a and replica-b receive the event from RabbitMQ.
    @Test
    fun `redirect fans out LiveClickEvent through RabbitMQ to multiple independent replicas`() {
        // Create an extra queue to represent a second app replica listening to the same exchange.
        val replicaBQueue = Queue("live-clicks.replica-b.${UUID.randomUUID()}", false, false, true)
        amqpAdmin.declareQueue(replicaBQueue)
        amqpAdmin.declareBinding(BindingBuilder.bind(replicaBQueue).to(liveClicksExchange))

        val hash = createShortUrl("https://example.com/rabbit-fanout")
        val replicaAMessage = AtomicReference<LiveClickMessage>()
        val replicaALatch = CountDownLatch(1)
        val subscription =
            registerListener.register(hash) { msg ->
                replicaAMessage.set(msg)
                replicaALatch.countDown()
            }

        try {
            mockMvc.perform(get("/$hash")).andExpect(status().isTemporaryRedirect)

            assertTrue(replicaALatch.await(10, TimeUnit.SECONDS), "Replica A did not receive click from RabbitMQ")
            val deliveredToA = replicaAMessage.get()
            assertEquals(hash, deliveredToA.hash)
            assertEquals("replica-a", deliveredToA.sourceReplica)

            val rawForB = receiveMatchingEvent(replicaBQueue.name, hash)
            assertNotNull(rawForB, "Replica B queue did not receive fan-out click from RabbitMQ")
            assertEquals(deliveredToA.eventId, rawForB!!.eventId.toString())
            assertEquals("replica-a", rawForB.sourceReplica)
        } finally {
            subscription.close()
            amqpAdmin.deleteQueue(replicaBQueue.name)
        }
    }

    // Sends broken JSON to the exchange and checks that real clicks still work afterward.
    @Test
    fun `malformed message on broker exchange is ignored without disrupting subsequent clicks`() {
        rabbitTemplate.send(RabbitLiveClickConfiguration.EXCHANGE_NAME, "", Message("not-valid-json".toByteArray()))

        val hash = createShortUrl("https://example.com/rabbit-resilience")
        val latch = CountDownLatch(1)
        val subscription = registerListener.register(hash) { latch.countDown() }

        try {
            mockMvc.perform(get("/$hash")).andExpect(status().isTemporaryRedirect)
            assertTrue(latch.await(10, TimeUnit.SECONDS), "Listener stopped processing after malformed broker message")
        } finally {
            subscription.close()
        }
    }

    // Helper: creates a short URL via POST /api/link and returns its hash.
    private fun createShortUrl(target: String): String {
        val pending =
            mockMvc
                .perform(
                    post("/api/link")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("url", target),
                ).andExpect(request().asyncStarted())
                .andReturn()
        val result =
            mockMvc
                .perform(asyncDispatch(pending))
                .andExpect(status().isCreated)
                .andReturn()
        return read(result.response.contentAsString, "$.hash")
    }

    // Helper: polls the test queue for up to 10s until a LiveClickEvent for expectedHash arrives.
    private fun receiveMatchingEvent(
        queueName: String,
        expectedHash: String,
    ): LiveClickEvent? {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (System.nanoTime() < deadline) {
            val raw = rabbitTemplate.receive(queueName, 1000) ?: continue
            val event = runCatching { objectMapper.readValue(raw.body, LiveClickEvent::class.java) }.getOrNull()
            if (event?.hash == expectedHash) {
                return event
            }
        }
        return null
    }
}
