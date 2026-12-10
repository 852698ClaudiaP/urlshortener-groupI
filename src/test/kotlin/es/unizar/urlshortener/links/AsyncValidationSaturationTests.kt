package es.unizar.urlshortener.links

import es.unizar.urlshortener.links.application.UrlValidator
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.doAnswer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType.APPLICATION_FORM_URLENCODED
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.request
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@SpringBootTest(
    properties = [
        "urlshortener.links.validation.executor.core-size=1",
        "urlshortener.links.validation.executor.max-size=1",
        "urlshortener.links.validation.executor.queue-capacity=0",
    ],
)
@AutoConfigureMockMvc
class AsyncValidationSaturationTests {
    @Autowired
    lateinit var mockMvc: MockMvc

    @MockitoBean
    lateinit var validator: UrlValidator

    @Test
    fun `a saturated executor returns 503 without blocking the first request`() {
        val validationStarted = CountDownLatch(1)
        val releaseValidation = CountDownLatch(1)

        doAnswer {
            validationStarted.countDown()
            releaseValidation.await(5, TimeUnit.SECONDS)
            null
        }.`when`(validator).validate(anyString())

        val first =
            mockMvc
                .perform(createRequest("https://example.com/first"))
                .andExpect(request().asyncStarted())
                .andReturn()
        assertTrue(validationStarted.await(2, TimeUnit.SECONDS), "first validation should be running")

        val second =
            mockMvc
                .perform(createRequest("https://example.com/second"))
                .andExpect(request().asyncStarted())
                .andReturn()

        mockMvc
            .perform(asyncDispatch(second))
            .andExpect(status().isServiceUnavailable)

        releaseValidation.countDown()
        mockMvc
            .perform(asyncDispatch(first))
            .andExpect(status().isCreated)
    }

    private fun createRequest(url: String) =
        post("/api/link")
            .contentType(APPLICATION_FORM_URLENCODED)
            .param("url", url)
}
