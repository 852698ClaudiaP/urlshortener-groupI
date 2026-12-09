package es.unizar.urlshortener.analytics.adapters.persistence

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.Table

@Entity
@Table(
    name = "link_unique_visitor",
    indexes = [Index(name = "idx_unique_visitor_hash", columnList = "hash")],
)
class UniqueVisitorEntity(
    @Id
    var visitorKey: String,
    @Column(nullable = false)
    var hash: String,
    @Column(nullable = false)
    var visitorToken: String,
)
