package es.unizar.urlshortener.analytics.adapters.persistence

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface JpaUniqueVisitorRepository : JpaRepository<UniqueVisitorEntity, String> {
    @Modifying(flushAutomatically = true)
    @Query(
        """
        insert into UniqueVisitorEntity (visitorKey, hash, visitorToken)
        values (:visitorKey, :hash, :visitorToken)
        on conflict (visitorKey) do update set hash = hash
        """,
    )
    fun upsertVisitor(
        @Param("visitorKey") visitorKey: String,
        @Param("hash") hash: String,
        @Param("visitorToken") visitorToken: String,
    ): Int

    fun countByHash(hash: String): Long
}
