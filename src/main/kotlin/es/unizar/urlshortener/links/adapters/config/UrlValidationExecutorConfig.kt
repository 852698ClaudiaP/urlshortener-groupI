package es.unizar.urlshortener.links.adapters.config

import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import java.util.concurrent.ThreadPoolExecutor

/**
 * Bounded executor for URL reachability checks.
 *
 * The pool is deliberately small and bounded: if every worker is busy and the queue is full,
 * the request is rejected with 503 instead of creating unbounded threads or blocking Tomcat.
 */
@Configuration(proxyBeanMethods = false)
class UrlValidationExecutorConfig {
    @Bean(name = ["urlValidationExecutor"])
    fun urlValidationExecutor(
        @Value("\${urlshortener.links.validation.executor.core-size:4}") coreSize: Int,
        @Value("\${urlshortener.links.validation.executor.max-size:8}") maxSize: Int,
        @Value("\${urlshortener.links.validation.executor.queue-capacity:50}") queueCapacity: Int,
    ): ThreadPoolTaskExecutor =
        ThreadPoolTaskExecutor().apply {
            this.corePoolSize = coreSize
            this.maxPoolSize = maxSize
            this.queueCapacity = queueCapacity
            setThreadNamePrefix("url-validation-")
            setRejectedExecutionHandler(ThreadPoolExecutor.AbortPolicy())
            setWaitForTasksToCompleteOnShutdown(true)
            setAwaitTerminationSeconds(5)
            initialize()
        }
}
