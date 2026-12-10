package es.unizar.urlshortener.links.adapters.persistence

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface JpaCSVRowRepository : JpaRepository<CSVRowEntity, String> {
    @Modifying
    @Query(
        """
        UPDATE CSVRowEntity r
        SET r.status = 'PROCESSING'
        WHERE r.hash = :rowHash
        AND r.status = 'PENDING'
    """,
    )
    fun claimRow(
        @Param("rowHash") rowHash: String,
    ): Int

    @Modifying
    @Query(
        """
        UPDATE CSVRowEntity r
        SET r.status = 'PROCESSED',
            r.shortUrl = :shortUrl
        WHERE r.hash = :rowHash AND r.status = 'PROCESSING'
    """,
    )
    fun completeRow(
        @Param("rowHash") rowHash: String,
        @Param("shortUrl") shortUrl: String,
    ): Int

    @Modifying
    @Query(
        """
        UPDATE CSVRowEntity r
        SET r.status = 'FAILED'
        WHERE r.hash = :rowHash AND r.status = 'PROCESSING'
    """,
    )
    fun failRow(
        @Param("rowHash") rowHash: String,
    ): Int
}
