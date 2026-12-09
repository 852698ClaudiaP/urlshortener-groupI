package es.unizar.urlshortener.analytics.adapters.persistence

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant
import java.util.UUID

interface JpaClickWindowRepository : JpaRepository<ClickWindowEntity, UUID> {
    @Modifying(flushAutomatically = true)
    @Query("insert into ClickWindowEntity (eventId, hash, occurredAt) values (:eventId, :hash, :occurredAt)")
    fun insert(
        @Param("eventId") eventId: UUID,
        @Param("hash") hash: String,
        @Param("occurredAt") occurredAt: Instant,
    ): Int

    fun countByHashAndOccurredAtGreaterThanEqual(
        hash: String,
        cutoff: Instant,
    ): Long

    @Modifying
    @Query("delete from ClickWindowEntity c where c.occurredAt < :cutoff")
    fun deleteOccurredBefore(
        @Param("cutoff") cutoff: Instant,
    ): Int
}
