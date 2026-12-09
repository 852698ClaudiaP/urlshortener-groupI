package es.unizar.urlshortener

import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.context.annotation.Bean
import org.testcontainers.rabbitmq.RabbitMQContainer

// Starts a temporary RabbitMQ Docker container for integration tests
// and automatically configures Spring Boot to connect to it.
@TestConfiguration(proxyBeanMethods = false)
class RabbitContainer {
    @Bean
    @ServiceConnection
    fun rabbitmq() = RabbitMQContainer("rabbitmq:3.13-management-alpine")
}
