# ADR 0006: URL Accessibility Validation

- **Status:** Accepted
- **Date:** 2026-11-05
- **Amended:** 2026-12-10 — creation path moved to Level 2 (`DeferredResult` + bounded executor)
- **Deciders:** Alejandro Vives Ruiz / Feature [`0009`](../features/0009-URL-Accessibility-Validation.md)

## Context

Feature `0009` requires that the application validates whether a target URL is accessible and returns an acceptable HTTP status code before storing it and generating a short code.

This introduces several architectural and operational challenges:
1. **Creation path latency**: An external network round-trip during link creation can cause threads to hang if the target host is slow or unresponsive. A strict timeout is mandatory to bound that wait. The delivered design is **Level 2**: the controller returns a `DeferredResult` and the probe runs on a bounded executor, so the servlet thread is released while the target is checked. The client still waits for the final `201`/`400`; this is not a pending/state-machine flow.
2. **Server idiosyncrasies (HEAD vs. GET)**: While `HEAD` is the most efficient method (avoids downloading the body), some web servers or CDNs return `405 Method Not Allowed` or drop `HEAD` requests. A resilient fallback to `GET` is required.
3. **Redirect loops and broken redirects**: Treating redirects (3xx) blindly as success can lead to shortening broken endpoints. The validator must follow redirects up to a bounded limit.
4. **Standardised error reporting**: The course baseline requires RFC 9457 Problem Details for all error responses instead of custom JSON structures.

## Decision

We will implement URL accessibility validation inside the `links` module with the following architecture:

1. **Secondary Port & Adapter**:
   - Introduce an `UrlAccessibilityValidator` contract in `links.application` (or integrate it into the `UrlValidator` port).
   - Implement `HttpUrlAccessibilityValidator` in `links.adapters.validation` using `java.net.http.HttpClient` (Java 25 LTS built-in, avoiding extra heavy dependencies) configured with:
     - Strict connect timeout (2000 ms).
     - Strict request timeout (3000 ms).
     - Redirect policy: `HttpClient.Redirect.NORMAL` (follows up to a maximum number of hops).
2. **Validation Strategy**:
   - First, execute fast local syntax validation via Apache Commons (`CommonsUrlValidator`).
   - Next, issue a lightweight `HEAD` request.
   - If the remote server responds with `405 Method Not Allowed` or `501 Not Implemented`, automatically retry with a `GET` request.
   - Consider acceptable status codes: `2xx` (Success) and `3xx` (Redirection).
   - Reject with `UrlNotReachableException` on `4xx`, `5xx`, DNS failures, or timeouts.
3. **RFC 9457 Problem Details**:
   - Register exception handlers in `LinkController` (or `@ControllerAdvice`) that return Spring's native `ProblemDetail` with status `400 Bad Request`, `title = "URL Not Reachable"`, and informative `detail` and custom properties (`targetUrl`, `cause`).
4. **Asynchronous creation path (Level 2)**:
   - `LinkController.create` returns `DeferredResult<ResponseEntity<ShortUrlResponse>>` with a 15 s ceiling.
   - The validation runs on a named, bounded `ThreadPoolTaskExecutor` (`urlValidationExecutor`: core 4, max 8, queue 50). Saturation is rejected immediately with `503`; a `DeferredResult` timeout returns `504`.
   - Validation happens **before** any transaction. A `TransactionTemplate` wraps only the `INSERT short_url` plus `ShortUrlCreatedEvent`, so a slow target never holds a database connection.
   - The servlet thread is freed during the probe; the HTTP client still waits for the final `201`/`400`.

## Consequences

### Positive
- Prevents dead or unreachable URLs from entering the database.
- Adheres strictly to RFC 9457 Problem Details (Technologies slice baseline).
- Bounded timeouts and a bounded executor protect the web server under load.
- The servlet thread is released while the remote URL is probed (`DeferredResult`), so slow targets do not pin Tomcat workers.
- Validation runs before the transaction, so a slow target never holds a database connection.
- Resilient against servers rejecting `HEAD` requests.

### Negative
- Link creation latency still includes the outbound HTTP request; the client waits for the final response.
- External network availability may influence creation of external URLs in integration environments (handled via mocked validators and a test-profile allowlist; production validates every host).
- The executor adds operational knobs (core/max/queue/timeout); when saturated, the API returns `503` instead of queueing forever.
- A true pending/state-machine flow (return `202` and validate in the background) would be Level 3 and is not implemented.

## Alternatives considered

| Option | Why rejected |
| --- | --- |
| Synchronous `HttpURLConnection` without timeouts | Can hang indefinitely if the remote server stalls, risking thread starvation. |
| Spring WebClient (Project Reactor) | The seed project is built on standard Spring MVC (`spring-boot-starter-webmvc`). Pulling in WebFlux solely for one validation check adds unnecessary dependency overhead. |
| Only check syntax (`CommonsUrlValidator`) | Does not satisfy Feature 0009 requirements (does not check real target accessibility). |

## Evidence (defence)

- [x] Validator implementation in `es.unizar.urlshortener.links.adapters.validation`
- [x] RFC 9457 error handler in `es.unizar.urlshortener.links.adapters.web.LinkController`
- [x] Bounded async executor in `es.unizar.urlshortener.links.adapters.config.UrlValidationExecutorConfig`
- [x] `DeferredResult` creation path with `503` on saturation and `504` on timeout
- [x] Unit & integration tests in `es.unizar.urlshortener.links.UrlAccessibilityValidationTests`
- [x] Async evidence in `es.unizar.urlshortener.links.AsyncCreateShortUrlTests`
- [x] Trusted-host allowlist is test-profile only; production validates `example.com` (`UrlAccessibilityValidationTests`)
- [x] Automated verification: `./gradlew check` (ktlint + detekt + tests + JaCoCo coverage >= 60%)
