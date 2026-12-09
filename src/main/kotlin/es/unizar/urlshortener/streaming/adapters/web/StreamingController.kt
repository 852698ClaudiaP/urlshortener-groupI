package es.unizar.urlshortener.streaming.adapters.web

import es.unizar.urlshortener.streaming.application.LiveClickMessage
import es.unizar.urlshortener.streaming.application.RegisterLiveClickListener
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

@RestController
@RequestMapping("/api/streaming")
class StreamingController(
    private val registerListener: RegisterLiveClickListener,
    @Value("\${urlshortener.replica-id:local}")
    private val replicaId: String = "local",
    @Value("\${urlshortener.streaming.timeout-ms:60000}")
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
) {
    private val logger = LoggerFactory.getLogger(StreamingController::class.java)
    private val activeConnections = CopyOnWriteArrayList<ActiveConnection>()

    @GetMapping("/clicks", produces = [MediaType.TEXT_EVENT_STREAM_VALUE])
    fun streamAllClicks(response: HttpServletResponse? = null): SseEmitter {
        configureStreamingHeaders(response)
        return createEmitter(null)
    }

    @GetMapping("/clicks/{hash}", produces = [MediaType.TEXT_EVENT_STREAM_VALUE])
    fun streamClicksForHash(
        @PathVariable hash: String,
        response: HttpServletResponse? = null,
    ): SseEmitter {
        configureStreamingHeaders(response)
        return createEmitter(hash)
    }

    @Scheduled(fixedDelayString = "\${urlshortener.streaming.heartbeat-ms:15000}")
    fun sendHeartbeats() {
        for (connection in activeConnections) {
            try {
                connection.emitter.send(SseEmitter.event().comment("keepalive"))
            } catch (ex: IOException) {
                logger.debug("Closing disconnected SSE client during heartbeat: {}", ex.message)
                connection.close(completeEmitter = true)
            } catch (ex: IllegalStateException) {
                logger.debug("Removing already-closed SSE emitter during heartbeat: {}", ex.message)
                connection.close(completeEmitter = false)
            }
        }
    }

    private fun configureStreamingHeaders(response: HttpServletResponse?) {
        response?.setHeader(HttpHeaders.CACHE_CONTROL, "no-cache")
        response?.setHeader("X-Accel-Buffering", "no")
    }

    private fun createEmitter(hash: String?): SseEmitter {
        val emitter = SseEmitter(timeoutMs)
        lateinit var connection: ActiveConnection
        val registration =
            registerListener.register(hash) { message ->
                deliverClick(connection, message)
            }
        connection = ActiveConnection(emitter, registration, activeConnections)
        activeConnections.add(connection)
        attachLifecycleHooks(connection)
        sendInitialEvent(connection, hash)
        return emitter
    }

    private fun deliverClick(
        connection: ActiveConnection,
        message: LiveClickMessage,
    ) {
        try {
            val payload =
                mapOf(
                    "hash" to message.hash,
                    "timestamp" to message.timestamp,
                    "eventId" to message.eventId,
                    "sourceReplica" to message.sourceReplica,
                    "servedBy" to replicaId,
                )
            connection.emitter.send(
                SseEmitter
                    .event()
                    .id(message.eventId)
                    .name("click")
                    .data(payload),
            )
        } catch (ex: IOException) {
            logger.debug("SSE client disconnected: {}", ex.message)
            connection.close(completeEmitter = true)
        } catch (ex: IllegalStateException) {
            logger.debug("SSE emitter already closed: {}", ex.message)
            connection.close(completeEmitter = false)
        }
    }

    private fun attachLifecycleHooks(connection: ActiveConnection) {
        connection.emitter.onCompletion { connection.close(completeEmitter = false) }
        connection.emitter.onTimeout { connection.close(completeEmitter = true) }
        connection.emitter.onError { connection.close(completeEmitter = false) }
    }

    private fun sendInitialEvent(
        connection: ActiveConnection,
        hash: String?,
    ) {
        try {
            connection.emitter.send(
                SseEmitter
                    .event()
                    .name("connected")
                    .data(
                        mapOf(
                            "status" to "connected",
                            "filter" to (hash ?: "*"),
                            "replica" to replicaId,
                        ),
                    ),
            )
        } catch (ex: IOException) {
            logger.debug("Failed to send initial SSE event: {}", ex.message)
            connection.close(completeEmitter = true)
        }
    }

    private class ActiveConnection(
        val emitter: SseEmitter,
        private val registration: AutoCloseable,
        private val registry: CopyOnWriteArrayList<ActiveConnection>,
    ) {
        private val closed = AtomicBoolean(false)

        fun close(completeEmitter: Boolean) {
            if (!closed.compareAndSet(false, true)) return
            registry.remove(this)
            registration.close()
            if (completeEmitter) {
                runCatching { emitter.complete() }
            }
        }
    }

    private companion object {
        const val DEFAULT_TIMEOUT_MS = 60_000L
    }
}
