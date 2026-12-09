package es.unizar.urlshortener.streaming.application

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList

// Core streaming service: keeps track of active listeners and sends each click
// to the right ones while skipping duplicate events.
@Service
class LiveClickStreamService :
    RegisterLiveClickListener,
    BroadcastLiveClick {
    private val logger = LoggerFactory.getLogger(LiveClickStreamService::class.java)

    // Listeners that want to see clicks for every short URL.
    private val globalListeners = CopyOnWriteArrayList<ClickListener>()

    // Listeners grouped by short URL hash (one list per watched hash).
    private val hashListeners = ConcurrentHashMap<String, CopyOnWriteArrayList<ClickListener>>()

    // Fast lookup set + FIFO queue to remember recent event IDs and avoid duplicates.
    private val seenEventIds = ConcurrentHashMap.newKeySet<String>()
    private val seenEventOrder = ConcurrentLinkedQueue<String>()

    // Adds a listener and returns a handle that removes it when closed.
    override fun register(
        hash: String?,
        listener: ClickListener,
    ): AutoCloseable {
        // No hash means subscribe to all clicks.
        if (hash == null) {
            globalListeners.add(listener)
            return AutoCloseable { globalListeners.remove(listener) }
        }
        // Subscribe only to clicks for this specific hash, and delete the map key when empty.
        val list = hashListeners.computeIfAbsent(hash) { CopyOnWriteArrayList() }
        list.add(listener)
        return AutoCloseable {
            list.remove(listener)
            if (list.isEmpty()) {
                hashListeners.remove(hash, list)
            }
        }
    }

    // Sends a click message to all global listeners and any listeners for that hash.
    override fun broadcast(message: LiveClickMessage) {
        // Ignore the event if we already sent it recently (for example on broker redelivery).
        if (!recordEventId(message.eventId)) {
            logger.debug("Skipping duplicate live click event {}", message.eventId)
            return
        }
        deliverTo(globalListeners, message)
        hashListeners[message.hash]?.let { deliverTo(it, message) }
    }

    // Records an eventId and drops the oldest ones past 4096 so memory stays bounded.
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

    // Calls each listener safely: if one fails (e.g. closed client), the others still get it.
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
        // Max number of recent event IDs kept in memory for duplicate detection.
        const val MAX_RECENT_EVENTS = 4096
    }
}
