package es.unizar.urlshortener.links.adapters.persistence

import org.springframework.data.jpa.repository.JpaRepository

interface JpaCSVRowRepository : JpaRepository<CSVRowEntity, String>
