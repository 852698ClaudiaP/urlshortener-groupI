# Feature: URL Analytics

## Decision (required by 2 October)

**Owner module**: analytics | **Event-coupled**:  Y (ClickLoggedEvent)

Extends the seed GET /api/stats/{hash} endpoint with per-URL richer aggregates: unique
visitors, click rate per time window, and last-click timestamp. The event type ClickLoggedEvent
lives in clicks. links publishes it from LinkService on redirect, and analytics consumes it to
keep its own read model. The read model is what the stats endpoint serves. Scope is always scoped
to a single hash — not system-wide

**Traps**: computing totals on every request is O(N) — materialise a read model; mixing Micrometer
metrics with business analytics blurs module boundaries; unique visitor counting with plain IP
storage is a GDPR liability [11].

**Technology hints**: @ApplicationModuleListener on ClickLoggedEvent; @Scheduled timebucket roll-up; optional HyperLogLog [12] via Redis for unique counts.


---

- **Weight:** 13
- **Event-coupled:** Y

---

## Later (after the 2 October agreement)

- **ADR:** [docs/adr/0008-url-analytics.md](../adr/0008-url-analytics.md)

### Acceptance criteria

- [x] **AC1: Initial stats for newly created short URL**: `GET /api/stats/{hash}` for an existing short URL with no redirects responds `200 OK`, and the JSON body contains `"totalClicks": 0`, `"uniqueVisitors": 0`, `"lastClick": null`, and `"recentClickRate": 0.0`.
- [x] **AC2: Updated stats after redirect**: After a redirect `GET /{hash}` is performed, `GET /api/stats/{hash}` responds `200 OK`, and the JSON body contains `"totalClicks": 1`, `"uniqueVisitors": 1`, and a valid ISO-8601 `"lastClick"` timestamp.
- [x] **AC3: Unique visitor deduplication**: When multiple redirects `GET /{hash}` occur from the same client IP or visitor token, `GET /api/stats/{hash}` responds `200 OK` with `"totalClicks"` incremented accordingly while `"uniqueVisitors"` remains `1`.
- [x] **AC4: Time-window click rate**: `GET /api/stats/{hash}` responds `200 OK` including a time-window aggregation metric (such as click count or rate over the last rolling window) updated by the analytics read model.
- [x] **AC5: Non-existent hash (Error case)**: `GET /api/stats/{hash}` with an unknown or non-existent hash responds `404 Not Found` with an RFC 9457 `ProblemDetail` body containing `status: 404` and `title: "Stats Not Found"`.

### Scale evidence

- **Level 3 event-coupled architecture:** `links` publishes `LinkVisitedAnalyticsEvent` (new team-owned domain event) and `analytics` consumes it asynchronously via `@ApplicationModuleListener`, keeping redirect latency independent of analytics writes (`ModularityTests` green).
- **Materialised read model & atomic concurrency:** `GET /api/stats/{hash}` reads `link_stats`, indexed `link_unique_visitor`, and 60s rolling-window counts in `link_click_window` without scanning the `clicks` module. Concurrent and redelivered events are verified in `UrlAnalyticsTests` (7/7 passing, including 12-thread visitor deduplication and idempotency) and `LinkStatsConcurrencyTests` (4/4 passing).
- **Bounded storage & privacy:** Client IPs (`X-Forwarded-For` / `remoteAddr`) are hashed with SHA-256 before leaving `links`, and `ProcessedClickEventPruner` (`@Scheduled`) prunes both `processed_click_event` and `link_click_window` (`ProcessedClickEventPruneTests` 2/2 passing).
- **Quality gate:** `./gradlew check` passes (`ktlint`, `detekt`, tests, `ModularityTests`, `HexagonalArchitectureTests`, and JaCoCo coverage above 60%).

### Qualities

Fill **Assessed** with the grade you claim; **How to test** must falsify that number if it failed.

| Quality | Assessed | How to test |
| --- | --- | --- |
| **Correctness** | 5 | `UrlAnalyticsTests` (AC1–AC5, idempotency, concurrency) and `LinkFlowTests` pass under `./gradlew check`. |
| **Scalability** | 3.5 | Level 3 async `@ApplicationModuleListener` + atomic upserts (`UrlAnalyticsTests`, `LinkStatsConcurrencyTests`, `ProcessedClickEventPruneTests`). |
| **Engineering** | 1.5 | AI disclosure below + `./gradlew check` green + [ADR 0008](../adr/0008-url-analytics.md) + `ModularityTests` green. |

**Indicative total:** 10 / 10

### AI disclosure

- **Tools / skills:** Antigravity (Gemini).
- **Used for:** Explaining Spring Modulith/hexagonal module flows, drafting ADR 0008, implementing `LinkVisitedAnalyticsEvent` and the `analytics` read-model extensions, and writing `UrlAnalyticsTests`.
- **Human-reviewed:** Architecture, file-by-file changes, privacy approach (SHA-256), and `./gradlew check` execution reviewed and verified locally by Alejandro Vives Ruiz.
