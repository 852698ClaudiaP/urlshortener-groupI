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

- **ADR:** [`0009-fail-open-and-fail-close-policy.md`](../adr/0009-fail-open-and-fail-close-policy.md)

### Acceptance criteria

- [ ] An unsafe URL is rejected
- [ ] Repeated safe URL lookup uses the 
- [ ] URL cache can be cleared
- [ ] Google service unavailability still allows creation and redirection
- [ ] non-safe results are not cached

### Scale evidence

- [x] Level 2 - `AsyncLinkCreation` uses `@Async` to run the link-creation use case on Spring's async executor
- [ ] `docker compose --profile load run --rm k6` not run yet - concurrent `POST /api/link` and `GET /{hash}` through the load balancer; without a Google API key this measures the fail-open path, not Google API latency.

### Qualities

Fill **Assessed** with the grade you claim; **How to test** must falsify that number if it failed.

| Quality | Assessed | How to test |
| --- | --- | --- |
| **Correctness** | 0 \| 5 | Acceptance tests for this feature |
| **Scalability** | 0–3.5 | Scale evidence above. Not `ModularityTests`. |
| **Engineering** | 0 \| 0.75 \| 1.5 | Hard gates: AI disclosure + `./gradlew check`. Then ADR + `ModularityTests`: both → **1.5**, one → **0.75**. |

**Indicative total:** _ / 10

### AI disclosure

- **Tools / skills:** ChatGPT, Codex
- **Used for:** explaining the project structure, creating skeleton files and code blocks, debugging, discussing implementation options
- **Human-reviewed:** I reviewed every change made by AI and adjusted code that didn't fit my needs
