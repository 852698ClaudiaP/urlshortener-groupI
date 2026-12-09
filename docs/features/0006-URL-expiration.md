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

- **ADR:** [`0004-shedlock-and-leader-election.md`](../adr/0004-shedlock-and-leader-election.md)

### Acceptance criteria

- [ ] An expired short URL cannot be redirected
- [ ] A short URL with future expiration can be redirected
- [ ] A sweep deletes expired URLs and keeps active URLs
- [ ] Only one instance at a time can execute the sweep

### Scale evidence

- [x] Level 3 - links publishes the team-owned `ShortUrlExpiredEvent`; analytics consumes it asynchronously through `LinkStatsListener.onExpired` and `@ApplicationModuleListener`. `UrlExpirationTests` covers the sweep, ShedLock with another instance holding the lock, and analytics event consumption.
- [ ] `docker compose --profile load run --rm k6` not run yet - concurrent `POST /api/link` and `GET /{hash}` through the load balancer. This product-wide load test does not trigger the scheduled expiration sweep; its cross-replica lock behavior is covered by `UrlExpirationTests`.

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
