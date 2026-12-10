package es.unizar.urlshortener.links.adapters.persistence

import es.unizar.urlshortener.links.application.CSVRowStore
import es.unizar.urlshortener.links.domain.CSVRow
import org.springframework.stereotype.Component
import java.util.Optional

@Component
class JpaCSVRowStore(
    private val repository: JpaCSVRowRepository,
) : CSVRowStore {
    override fun insert(row: CSVRow): CSVRow = repository.save(row.toEntity()).toDomain()

    override fun findById(hash: String): Optional<CSVRow> = repository.findById(hash).map { it.toDomain() }

    override fun update(row: CSVRow): CSVRow = repository.save(row.toEntity()).toDomain()
}
