package es.unizar.urlshortener.streaming.application

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList

@Service
class LiveClickStreamService :
    RegisterLiveClickListener,
    BroadcastLiveClick {
    private val logger = LoggerFactory.getLogger(LiveClickStreamService::class.java)
    private val globalListeners = CopyOnWriteArrayList<ClickListener>()
    private val hashListeners = ConcurrentHashMap<String, CopyOnWriteArrayList<ClickListener>>()
    private val seenEventIds = ConcurrentHashMap.newKeySet<String>()
    private val seenEventOrder = ConcurrentLinkedQueue<String>()

    override fun register(
        hash: String?,
        listener: ClickListener,
    ): AutoCloseable {
        if (hash == null) {
            globalListeners.add(listener)
            return AutoCloseable { globalListeners.remove(listener) }
        }
        val list = hashListeners.computeIfAbsent(hash) { CopyOnWriteArrayList() }
        list.add(listener)
        return AutoCloseable {
            list.remove(listener)
            if (list.isEmpty()) {
                hashListeners.remove(hash, list)
            }
        }
    }

    override fun broadcast(message: LiveClickMessage) {
        if (!recordEventId(message.eventId)) {
            logger.debug("Skipping duplicate live click event {}", message.eventId)
            return
        }
        deliverTo(globalListeners, message)
        hashListeners[message.hash]?.let { deliverTo(it, message) }
    }

    private fun recordEventId(eventId: String): Boolean {
        if (!seenEventIds.add(eventId)) {
            return false
        }
        seenEventOrder.add(eventId)
        while (seenEventOrder.size > MAX_RECENT_EVENTS) {
            val oldest = seenEventOrder.poll() ?: break
            seenEventIds.remove(oldest)
        }
        return true
    }

    private fun deliverTo(
        listeners: List<ClickListener>,
        message: LiveClickMessage,
    ) {
        for (listener in listeners) {
            runCatching { listener.onClick(message) }
                .onFailure { ex -> logger.debug("Live click subscriber failed: {}", ex.message) }
        }
    }

    private companion object {
        const val MAX_RECENT_EVENTS = 4096
    }
}
