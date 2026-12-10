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

@SpringBootTest
@AutoConfigureMockMvc
class AsyncCreateShortUrlTests {
    @Autowired
    lateinit var mockMvc: MockMvc

    @MockitoBean
    lateinit var validator: UrlValidator

    @Test
    fun `request thread is released while validation is still running`() {
        val validationStarted = CountDownLatch(1)
        val releaseValidation = CountDownLatch(1)

        doAnswer {
            validationStarted.countDown()
            releaseValidation.await(5, TimeUnit.SECONDS)
            null
        }.`when`(validator).validate(anyString())

        val pending =
            mockMvc
                .perform(
                    post("/api/link")
                        .contentType(APPLICATION_FORM_URLENCODED)
                        .param("url", "https://example.com/async-test"),
                ).andExpect(request().asyncStarted())
                .andReturn()

        assertTrue(
            validationStarted.await(2, TimeUnit.SECONDS),
            "the validator should be running on the executor",
        )

        // The request already returned to MockMvc and is parked as async, while the validator is blocked.
        releaseValidation.countDown()

        mockMvc
            .perform(asyncDispatch(pending))
            .andExpect(status().isCreated)
    }
}
