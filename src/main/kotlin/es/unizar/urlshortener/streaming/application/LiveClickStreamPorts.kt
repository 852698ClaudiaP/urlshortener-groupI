package es.unizar.urlshortener.streaming.application

import org.jmolecules.architecture.hexagonal.PrimaryPort

// Simple data object sent to live stream listeners when a click arrives.
data class LiveClickMessage(
    val hash: String,
    val timestamp: Long,
    val eventId: String,
    val sourceReplica: String = "local",
)

// Callback function invoked for each matching live click.
fun interface ClickListener {
    fun onClick(message: LiveClickMessage)
}

// Primary port used by the web layer to sign up for live clicks.
// Pass a hash to watch one link, or null to watch all links.
// Calling close() on the returned AutoCloseable unsubscribes the listener.
@PrimaryPort
interface RegisterLiveClickListener {
    fun register(
        hash: String?,
        listener: ClickListener,
    ): AutoCloseable
}

// Primary port used by event listeners (in-process or RabbitMQ) to push a click
// out to all currently connected subscribers.
@PrimaryPort
interface BroadcastLiveClick {
    fun broadcast(message: LiveClickMessage)
}
