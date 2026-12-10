package es.unizar.urlshortener.links.adapters.persistence

import es.unizar.urlshortener.links.application.CSVRowStore
import es.unizar.urlshortener.links.domain.CSVRow
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.util.Optional

@Component
class JpaCSVRowStore(
    private val repository: JpaCSVRowRepository,
) : CSVRowStore {
    override fun insert(batch: CSVRow): CSVRow = repository.save(batch.toEntity()).toDomain()

    override fun findById(hash: String): Optional<CSVRow> = repository.findById(hash).map { it.toDomain() }

    override fun update(batch: CSVRow): CSVRow = repository.save(batch.toEntity()).toDomain()

    @Transactional
    override fun tryMarkProcessing(rowHash: String): Boolean = repository.claimRow(rowHash) == 1

    @Transactional
    override fun markCreated(
        rowHash: String,
        shortUrl: String,
    ): Boolean = repository.completeRow(rowHash, shortUrl) == 1

    @Transactional
    override fun markFailed(rowHash: String): Boolean = repository.failRow(rowHash) == 1
}
