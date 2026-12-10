# Feature: URL Accessibility Validation

## Decision (required by 2 October)

**Owner module**: links | **Event-coupled**:  N (asynchronous HTTP validation during creation — no
event consumed)

Validates that a target URL returns an acceptable HTTP status code before storing the hash.
Errors use RFC 9457 ProblemDetail [3].

**Traps**: servers that reject HEAD (fall back to GET); treating redirects as success; per-replica
timeout configuration drifting; making synchronous validation a redirect-path bottleneck. The
creation path is now asynchronous (Level 2) with a bounded executor; a pending/state-machine
flow would be Level 3.

**Technology hints**: Java 25 `HttpClient`; `DeferredResult` + bounded executor; @ControllerAdvice +
Spring Boot ProblemDetail; Bean Validation @URL.

---

- **Weight:** 8
- **Event-coupled:** N

---

## Later (after the 2 October agreement)

- **ADR:** [docs/adr/0006-url-accessibility-validation.md](../adr/0006-url-accessibility-validation.md)

### Acceptance criteria

- [x] **AC1: Accessible URL (2xx / 3xx)**: When issuing POST /api/link with a target URL that responds with an HTTP status code in the 2xx or 3xx range, the short link is created successfully returning HTTP 201 Created with the expected JSON payload and Location header.
- [x] **AC2: Unreachable / dead URL (4xx / 5xx)**: If the target URL returns a client or server error code (4xx or 5xx), link creation is rejected with HTTP 400 Bad Request and an RFC 9457 ProblemDetail body stating that the target URL is not reachable.
- [x] **AC3: Non-existent host or connection timeout**: If the domain cannot be resolved via DNS or the connection exceeds the configured timeout (2 seconds), the request is rejected with HTTP 400 Bad Request and an RFC 9457 ProblemDetail body.
- [x] **AC4: HEAD to GET fallback**: If the remote server rejects the HEAD method with 405 Method Not Allowed, the validator automatically performs a fallback GET request to verify reachability.
- [x] **AC5: Invalid URL syntax**: If the provided URL is malformed or lacks an http/https scheme, it is immediately rejected with HTTP 400 Bad Request and an RFC 9457 ProblemDetail body before any network request is issued.

### Scale evidence

- **Delivered level: 2 (asynchronous creation path).** `LinkController.create` returns a `DeferredResult` and submits the probe to the bounded `urlValidationExecutor`, so the servlet thread is released while the remote URL is being checked. The client still waits for the final `201`/`400`; the level-2 claim is about not pinning a container thread during the external round-trip.
- **Bounded executor:** core 4, max 8, queue 50, named `url-validation-*`. When the queue is full the task is rejected immediately and the API returns `503 Service Unavailable`; it never creates unbounded threads.
- **Validation outside the transaction:** syntax and reachability run before any database transaction. `TransactionTemplate` wraps only the `INSERT short_url` plus `ShortUrlCreatedEvent`, so a slow target does not hold a database connection.
- **Bounded latency:** connect timeout of 2000 ms and request timeout of 3000 ms; the `DeferredResult` has a 15 s ceiling and returns `504 Gateway Timeout` if the probe does not finish.
- **Resilient fallback:** automatic fallback to `GET` on HTTP 405/501/403; `2xx`/`3xx` are accepted.
- **Test isolation without weakening production:** the trusted-host allowlist lives only in the test profile (`application-test.yaml`); production validates every host (`UrlAccessibilityValidationTests`).
- **Async evidence:** `AsyncCreateShortUrlTests` blocks a mocked validator, asserts that MockMvc has already started async processing, and only then releases the probe; the dispatched request returns `201`.

### Qualities

Assessed against the **delivered** level: ExpectedLevel 2 (weight 8), ImplementedLevel 2 (asynchronous).

| Quality | Assessed | How to test |
| --- | --- | --- |
| **Correctness** | 5 | `UrlAccessibilityValidationTests` covers AC1–AC5 (2xx/3xx, 4xx/5xx, timeouts, HEAD→GET, syntax); `AsyncCreateShortUrlTests` proves the async path; all run in `./gradlew check`. |
| **Scalability** | 3.5 | Expected Level 2, delivered Level 2: `(2−1)/(2−1)×3.5 = 3.5`. The probe runs on a bounded executor behind `DeferredResult`; the servlet thread is free during the external check. |
| **Engineering** | 1.5 | AI disclosure below + `./gradlew check` green + [ADR 0006](../adr/0006-url-accessibility-validation.md) + `ModularityTests` green. |

**Indicative total:** 10 / 10

### AI disclosure

- **Tools / skills:** Antigravity (Gemini).                                                                                                                
- **Used for:** Brainstorming edge cases for acceptance criteria, scaffolding `HttpUrlAccessibilityValidator.kt` with Java 25 HttpClient, drafting ADR 0006, configuring test mocks, and reviewing the async `DeferredResult`/executor refactor.                                                                                                                          
- **Human-reviewed:** Code, architecture, Detekt/ktlint compliance, and test suite reviewed and executed locally by Alejandro Vives Ruiz.
