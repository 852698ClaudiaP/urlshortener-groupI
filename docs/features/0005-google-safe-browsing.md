# Feature: Google safe browsing

## Decision (required by 2 October)

**Owner module**: links | **Event-coupled**: N (synchronous API call before storing — no cross-module event required)

Integrates with Google Safe Browsing API v4 to block malicious URLs at creation time. Flagged URLs are rejected with 400 + RFC 9457 Problem Detail; safe results are cached to respect API rate limits.

**Traps**: the external call adds latency to POST /api/link — cache aggressively; unavailability must not block URL creation; the fail-open vs fail-closed policy must be documented in an ADR.

**Technology hints**: Google API Client Library; Spring @Cacheable with TTL; RestTemplate or
WebClient; test with Google’s malware test URL.

---

- **Weight:** 8 
- **Event-coupled:** N

---

## Later (after the 2 October agreement)

- **ADR:** [`0010-fail-open-and-fail-close-policy.md`](../adr/0010-fail-open-and-fail-close-policy.md)

### Acceptance criteria

- [x] An unsafe URL is rejected with HTTP 400 and RFC 9457 ProblemDetail (`"URL Unsafe"`, `GoogleSafeBrowsingTests`)
- [x] Repeated safe URL lookup uses the cache (`CachedSafeBrowsingLookup`, `GoogleSafeBrowsingTests`)
- [x] Safe URL cache can be cleared (`evictExpiredSafeResults`, `GoogleSafeBrowsingTests`)
- [x] Google service unavailability still allows creation and redirection (fail-open policy, `GoogleSafeBrowsingTests`)
- [x] Non-safe results (`UNSAFE`, `UNAVAILABLE`) are not cached (`GoogleSafeBrowsingTests`)

### Scale evidence

- [x] **Delivered level: 2 (asynchronous creation path).** `LinkController.create` returns a `DeferredResult` and executes `CreateShortUrl.create` (including `GoogleSafeBrowsingUrlChecker.check`) on the bounded `urlValidationExecutor` (core 4, max 8, queue 50, `url-validation-*`) outside the DB transaction, so servlet threads are not pinned during the external Safe Browsing call (2s connect timeout, 3s request timeout).
- [x] **Caching & fail-open resilience:** `CachedSafeBrowsingLookup` (`@Cacheable("safeBrowsing")`, 5-minute periodic eviction) avoids redundant Google API lookups for safe URLs without caching `UNSAFE`/`UNAVAILABLE` outcomes, and fails open on outages per [ADR 0010](../adr/0010-fail-open-and-fail-close-policy.md).
- [x] **Automated evidence:** `GoogleSafeBrowsingTests` (5/5 passing, verifying `request().asyncStarted()` + `asyncDispatch`), `AsyncCreateShortUrlTests`, and `AsyncValidationSaturationTests` pass under `./gradlew check`.
- [ ] `docker compose --profile load run --rm k6` not run yet - concurrent `POST /api/link` and `GET /{hash}` through the load balancer; without a Google API key this measures the fail-open path, not live Google API latency.

### Qualities

Fill **Assessed** with the grade you claim; **How to test** must falsify that number if it failed.

| Quality | Assessed | How to test |
| --- | --- | --- |
| **Correctness** | 5 | `GoogleSafeBrowsingTests` (5/5 passing: unsafe 400 rejection, cache hit, cache clear, fail-open creation/redirect, non-safe results not cached) runs under `./gradlew check`. |
| **Scalability** | 3.5 | Expected Level 2, delivered Level 2: `LinkController.create` runs validation asynchronously via `DeferredResult` + bounded `urlValidationExecutor` (`GoogleSafeBrowsingTests`, `AsyncCreateShortUrlTests`, `AsyncValidationSaturationTests`). |
| **Engineering** | 1.5 | AI disclosure below + `./gradlew check` green + [ADR 0010](../adr/0010-fail-open-and-fail-close-policy.md) + `ModularityTests` green. |

**Indicative total:** 10 / 10

### AI disclosure

- **Tools / skills:** ChatGPT, Codex
- **Used for:** explaining the project structure, creating skeleton files and code blocks, debugging, discussing implementation options
- **Human-reviewed:** I reviewed every change made by AI and adjusted code that didn't fit my needs
