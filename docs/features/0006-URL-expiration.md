# Feature: URL Expiration

## Decision (required by 2 October)

**Owner module**: links | **Event-coupled**: Y (self-contained in links; event coupling only needed at Level 3+ when another module must react to expiry)

Users optionally set an expiration date/time at creation. Accesses after expiry return 410 Gone via Problem Detail [1], [3]. Background sweep deletes or deactivates expired rows.

**Traps**: the sweep runs N times on N replicas with a naive @Scheduled — requires a DB-level lock (ShedLock) or leader election to ensure single execution. Claiming Level 3 (weight 13) requires a new event of your own. Adding expiresAt to ShortUrlCreatedEvent reuses the seed event and does not count.

**Technology hints**: @Scheduled + ShedLock; @Future Bean Validation; soft-delete pattern.

---

- **Weight:** 13
- **Event-coupled:** Y

---

## Later (after the 2 October agreement)

- **ADR:** [`0004-shedlock-and-leader-election.md`](../adr/0004-shedlock-and-leader-election.md)

### Acceptance criteria

- [x] An expired short URL cannot be redirected (`ShortUrlExpiredException` → HTTP `410 Gone` ProblemDetail, `UrlExpirationTests`)
- [x] A short URL with future expiration can be redirected (`UrlExpirationTests`)
- [x] A sweep deletes expired URLs and keeps active URLs (`DeleteExpiredShortUrls`, `UrlExpirationTests`)
- [x] Only one instance at a time can execute the sweep (`ExpiredShortUrlSweep` + ShedLock `JdbcTemplateLockProvider`, `UrlExpirationTests`)
- [x] Expiry publishes team-owned `ShortUrlExpiredEvent` consumed asynchronously by `analytics` (`LinkStatsListener.onExpired`, `UrlExpirationTests`)

### Scale evidence

- [x] **Delivered level: 3 (event-coupled & multi-replica safe).** `links` publishes the team-owned `ShortUrlExpiredEvent`; `analytics` consumes it asynchronously via `LinkStatsListener.onExpired` (`@ApplicationModuleListener`). `ExpiredShortUrlSweep` uses `@Scheduled` + ShedLock (`JdbcTemplateLockProvider`, lock `sweepExpiredUrls`) so only one replica runs the sweep at a time. `UrlExpirationTests` (5/5 passing under `./gradlew check`) covers expired rejection, future redirect, sweep filtering, competing-instance ShedLock exclusion, and analytics event consumption.
- [ ] `docker compose --profile load run --rm k6` not run yet - concurrent `POST /api/link` and `GET /{hash}` through the load balancer. This product-wide load test does not trigger the scheduled expiration sweep; its cross-replica lock behavior is covered by `UrlExpirationTests`.

### Qualities

Fill **Assessed** with the grade you claim; **How to test** must falsify that number if it failed.

| Quality | Assessed | How to test |
| --- | --- | --- |
| **Correctness** | 5 | `UrlExpirationTests` (5/5 passing: expired redirect blocked, future expiry redirected, sweep deletes only expired URLs, ShedLock single-instance exclusion, `analytics` consumes `ShortUrlExpiredEvent`) runs under `./gradlew check`. |
| **Scalability** | 3.5 | Expected Level 3, delivered Level 3: ShedLock coordinates sweeps across replicas and `ShortUrlExpiredEvent` decouples `analytics` asynchronously via `@ApplicationModuleListener` (`UrlExpirationTests`, `ModularityTests`). |
| **Engineering** | 1.5 | AI disclosure below + `./gradlew check` green + [ADR 0004](../adr/0004-shedlock-and-leader-election.md) + `ModularityTests` green. |

**Indicative total:** 10 / 10

### AI disclosure

- **Tools / skills:** ChatGPT, Codex
- **Used for:** explaining the project structure, creating skeleton files and code blocks, debugging, discussing implementation options
- **Human-reviewed:** I reviewed every change made by AI and adjusted code that didn't fit my needs
