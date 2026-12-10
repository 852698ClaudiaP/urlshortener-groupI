package es.unizar.urlshortener.links.adapters.persistence

import es.unizar.urlshortener.links.application.CSVBatchStore
import es.unizar.urlshortener.links.domain.CSVBatch
import org.springframework.stereotype.Component
import java.util.Optional

@Component
class JpaCSVBatchStore(
    private val repository: JpaCSVBatchRepository,
) : CSVBatchStore {
    override fun insert(batch: CSVBatch): CSVBatch = repository.save(batch.toEntity()).toDomain()

    override fun findById(hash: String): Optional<CSVBatch> = repository.findById(hash).map { it.toDomain() }

    override fun update(batch: CSVBatch): CSVBatch = repository.save(batch.toEntity()).toDomain()
}
