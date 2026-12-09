package es.unizar.urlshortener.streaming

import com.jayway.jsonpath.JsonPath.read
import es.unizar.urlshortener.streaming.adapters.web.StreamingController
import es.unizar.urlshortener.streaming.application.BroadcastLiveClick
import es.unizar.urlshortener.streaming.application.LiveClickMessage
import es.unizar.urlshortener.streaming.application.RegisterLiveClickListener
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.request
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@SpringBootTest
@AutoConfigureMockMvc
class LiveClickStreamTests {
    @Autowired
    lateinit var mockMvc: MockMvc

    @Autowired
    lateinit var registerListener: RegisterLiveClickListener

    @Autowired
    lateinit var broadcastLiveClick: BroadcastLiveClick

    @Autowired
    lateinit var streamingController: StreamingController

    @Test
    fun `streaming endpoints return SSE content type, no-buffering headers, and start async`() {
        mockMvc
            .perform(get("/api/streaming/clicks"))
            .andExpect(status().isOk)
            .andExpect(content().contentType(MediaType.TEXT_EVENT_STREAM_VALUE))
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-cache"))
            .andExpect(header().string("X-Accel-Buffering", "no"))
            .andExpect(request().asyncStarted())

        val testHash = "hash-${UUID.randomUUID()}"
        mockMvc
            .perform(get("/api/streaming/clicks/$testHash"))
            .andExpect(status().isOk)
            .andExpect(content().contentType(MediaType.TEXT_EVENT_STREAM_VALUE))
            .andExpect(header().string("X-Accel-Buffering", "no"))
            .andExpect(request().asyncStarted())
    }

    @Test
    fun `redirect publishes LiveClickEvent end-to-end and delivers click to subscribers`() {
        val hash = createShortUrl("https://example.com/live-stream-e2e")
        val received = CopyOnWriteArrayList<LiveClickMessage>()
        val latch = CountDownLatch(2)

        val globalSub =
            registerListener.register(null) { msg ->
                if (msg.hash == hash) {
                    received.add(msg)
                    latch.countDown()
                }
            }
        val hashSub =
            registerListener.register(hash) { msg ->
                received.add(msg)
                latch.countDown()
            }

        try {
            mockMvc.perform(get("/$hash")).andExpect(status().isTemporaryRedirect)
            assertTrue(latch.await(5, TimeUnit.SECONDS), "Subscribers did not receive end-to-end click event")
            assertEquals(2, received.size)
            assertTrue(received.all { it.hash == hash && it.eventId.isNotBlank() && it.sourceReplica.isNotBlank() })
        } finally {
            globalSub.close()
            hashSub.close()
        }
    }

    @Test
    fun `hash-filtered subscriber only receives clicks for its own hash`() {
        val targetHash = "target-${UUID.randomUUID()}"
        val otherHash = "other-${UUID.randomUUID()}"
        val receivedHashes = CopyOnWriteArrayList<String>()
        val latch = CountDownLatch(1)

        val registration =
            registerListener.register(targetHash) { msg ->
                receivedHashes.add(msg.hash)
                latch.countDown()
            }

        try {
            broadcastLiveClick.broadcast(newMessage(otherHash))
            broadcastLiveClick.broadcast(newMessage(targetHash))

            assertTrue(latch.await(3, TimeUnit.SECONDS), "Target subscriber did not receive its click")
            assertEquals(listOf(targetHash), receivedHashes)
        } finally {
            registration.close()
        }
    }

    @Test
    fun `duplicate eventId deliveries are deduplicated`() {
        val targetHash = "dedup-${UUID.randomUUID()}"
        val eventId = UUID.randomUUID().toString()
        val received = CopyOnWriteArrayList<String>()

        val registration = registerListener.register(targetHash) { msg -> received.add(msg.eventId) }
        try {
            val message = LiveClickMessage(hash = targetHash, timestamp = System.currentTimeMillis(), eventId = eventId)
            broadcastLiveClick.broadcast(message)
            broadcastLiveClick.broadcast(message)

            assertEquals(listOf(eventId), received)
        } finally {
            registration.close()
        }
    }

    @Test
    fun `failing subscriber does not block other subscribers and closed subscriber stops receiving`() {
        val targetHash = "isolation-${UUID.randomUUID()}"
        val received = CopyOnWriteArrayList<String>()

        val failingSub = registerListener.register(targetHash) { error("simulated disconnected client") }
        val healthySub = registerListener.register(targetHash) { msg -> received.add(msg.hash) }

        try {
            broadcastLiveClick.broadcast(newMessage(targetHash))
            assertEquals(listOf(targetHash), received)
        } finally {
            failingSub.close()
            healthySub.close()
        }

        broadcastLiveClick.broadcast(newMessage(targetHash))
        assertEquals(1, received.size)
    }

    @Test
    fun `heartbeat cleans up already completed emitters safely`() {
        val emitter = streamingController.streamAllClicks()
        assertNotNull(emitter)
        emitter.complete()
        streamingController.sendHeartbeats()
    }

    private fun createShortUrl(target: String): String {
        val create =
            mockMvc
                .perform(
                    post("/api/link")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("url", target),
                ).andExpect(status().isCreated)
                .andReturn()
        return read(create.response.contentAsString, "$.hash")
    }

    private fun newMessage(hash: String) =
        LiveClickMessage(
            hash = hash,
            timestamp = System.currentTimeMillis(),
            eventId = UUID.randomUUID().toString(),
        )
}
