package es.unizar.urlshortener.analytics.adapters.persistence

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID

@Entity
@Table(
    name = "link_click_window",
    indexes = [Index(name = "idx_click_window_hash_occurred", columnList = "hash, occurredAt")],
)
class ClickWindowEntity(
    @Id
    var eventId: UUID,
    @Column(nullable = false)
    var hash: String,
    @Column(nullable = false)
    var occurredAt: Instant,
)
