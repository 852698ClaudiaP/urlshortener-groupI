package es.unizar.urlshortener.streaming.application

import org.jmolecules.architecture.hexagonal.PrimaryPort

data class LiveClickMessage(
    val hash: String,
    val timestamp: Long,
    val eventId: String,
    val sourceReplica: String = "local",
)

fun interface ClickListener {
    fun onClick(message: LiveClickMessage)
}

@PrimaryPort
interface RegisterLiveClickListener {
    fun register(
        hash: String?,
        listener: ClickListener,
    ): AutoCloseable
}

@PrimaryPort
interface BroadcastLiveClick {
    fun broadcast(message: LiveClickMessage)
}
