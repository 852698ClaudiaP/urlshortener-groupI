package es.unizar.urlshortener.analytics.adapters.persistence

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface JpaLinkStatsRepository : JpaRepository<LinkStatsEntity, String> {
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update LinkStatsEntity s set s.expiresAt = :expiresAt where s.hash = :hash")
    fun markExpired(
        @Param("hash") hash: String,
        @Param("expiresAt") expiresAt: Instant,
    ): Int

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
        """
        insert into LinkStatsEntity (hash, totalClicks) values (:hash, 1)
        on conflict (hash) do update set totalClicks = totalClicks + 1
        """,
    )
    fun upsertIncrement(
        @Param("hash") hash: String,
    ): Int

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
        """
        insert into LinkStatsEntity (hash, totalClicks) values (:hash, 0)
        on conflict (hash) do update set totalClicks = totalClicks
        """,
    )
    fun insertIfAbsent(
        @Param("hash") hash: String,
    ): Int

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
        """
        insert into LinkStatsEntity (hash, totalClicks, lastClick) values (:hash, 0, :occurredAt)
        on conflict (hash) do update set lastClick =
            case
                when lastClick is null or lastClick < :occurredAt then :occurredAt
                else lastClick
            end
        """,
    )
    fun upsertLastClick(
        @Param("hash") hash: String,
        @Param("occurredAt") occurredAt: Instant,
    ): Int
}
