package es.unizar.urlshortener.links

import com.jayway.jsonpath.JsonPath.read
import es.unizar.urlshortener.links.adapters.validation.CachedSafeBrowsingLookup
import es.unizar.urlshortener.links.adapters.validation.GoogleSafeBrowsingUrlChecker
import es.unizar.urlshortener.links.adapters.validation.SafeBrowsingResult
import es.unizar.urlshortener.links.application.UrlValidator
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType.APPLICATION_FORM_URLENCODED
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.util.ReflectionTestUtils
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.request
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.io.IOException
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse

@SpringBootTest(properties = ["google.safe-browsing.api-key=test-api-key"])
@AutoConfigureMockMvc
class GoogleSafeBrowsingTests {
    @Autowired
    lateinit var mockMvc: MockMvc

    @Autowired
    lateinit var cachedSafeBrowsingLookup: CachedSafeBrowsingLookup

    @Autowired
    lateinit var googleSafeBrowsingUrlChecker: GoogleSafeBrowsingUrlChecker

    @MockitoBean
    lateinit var urlValidator: UrlValidator

    @BeforeEach
    fun clearSafeBrowsingCache() { // clears the cache of safe urls
        cachedSafeBrowsingLookup.evictExpiredSafeResults()
    }

    @Test
    fun `Google malware test URL is rejected with 400`() {
        mockGoogleResponse()

        val asyncResult =
            mockMvc
                .perform(
                    post("/api/link")
                        .contentType(APPLICATION_FORM_URLENCODED)
                        .param("url", "http://testsafebrowsing.appspot.com/s/malware.html"),
                ).andExpect(request().asyncStarted())
                .andReturn()

        mockMvc
            .perform(asyncDispatch(asyncResult))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.status").value(400))
            .andExpect(jsonPath("$.title").value("URL Unsafe"))
    }

    @Test
    fun `repeated safe URL lookup uses the cache`() {
        var calls = 0
        val url = "https://example.com"

        repeat(2) {
            val result =
                cachedSafeBrowsingLookup.lookup(url) { lookupUrl ->
                    assertEquals(url, lookupUrl)
                    calls++
                    SafeBrowsingResult.SAFE
                }
            assertEquals(SafeBrowsingResult.SAFE, result)
        }

        assertEquals(1, calls) // verifies that caching only happens once
    }

    @Test
    fun `safe URL cache can be cleared`() {
        var calls = 0
        val url = "https://example.com"
        val lookup = {
            calls++
            SafeBrowsingResult.SAFE
        }

        cachedSafeBrowsingLookup.lookup(url) { lookup() }
        cachedSafeBrowsingLookup.evictExpiredSafeResults()
        cachedSafeBrowsingLookup.lookup(url) { lookup() }

        assertEquals(2, calls) // check if same url was cached twice since the url got deleted in between
    }

    @Test
    fun `Google unavailability still allows creation and redirection`() {
        mockGoogleUnavailable()
        val asyncResult =
            mockMvc
                .perform(
                    post("/api/link")
                        .contentType(APPLICATION_FORM_URLENCODED)
                        .param("url", "https://example.com"),
                ).andExpect(request().asyncStarted())
                .andReturn()
        val createResult =
            mockMvc
                .perform(asyncDispatch(asyncResult))
                .andExpect(status().isCreated)
                .andReturn()
        val hash = read<String>(createResult.response.contentAsString, "$.hash")

        mockMvc
            .perform(get("/$hash"))
            .andExpect(status().isTemporaryRedirect)
            .andExpect(header().string("Location", "https://example.com"))
    }

    @Test
    fun `non-safe results are not cached`() {
        var calls = 0
        val results = listOf(SafeBrowsingResult.UNSAFE, SafeBrowsingResult.UNAVAILABLE)

        results.forEachIndexed { index, result ->
            val url = "https://example.com/$index"
            repeat(2) {
                val actual =
                    cachedSafeBrowsingLookup.lookup(url) {
                        calls++
                        result
                    }
                assertEquals(result, actual)
            }
        }

        assertEquals(4, calls)
    }

    private fun mockGoogleResponse() {
        val client = mock(HttpClient::class.java)

        @Suppress("UNCHECKED_CAST")
        val response = mock(HttpResponse::class.java) as HttpResponse<String>
        `when`(response.statusCode()).thenReturn(200)
        `when`(response.body()).thenReturn("""{"matches":[{}]}""")
        `when`(client.send(any(HttpRequest::class.java), any<HttpResponse.BodyHandler<String>>()))
            .thenReturn(response)
        ReflectionTestUtils.setField(googleSafeBrowsingUrlChecker, "httpClient", client)
    }

    private fun mockGoogleUnavailable() {
        val client = mock(HttpClient::class.java)
        `when`(client.send(any(HttpRequest::class.java), any<HttpResponse.BodyHandler<String>>()))
            .thenThrow(IOException("Google Safe Browsing unavailable"))
        ReflectionTestUtils.setField(googleSafeBrowsingUrlChecker, "httpClient", client)
    }
}
