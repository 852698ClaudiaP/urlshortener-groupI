# ADR 0008: URL Analytics Read Model and Visitor Privacy

- **Status:** Accepted
- **Date:** 2026-12-06
- **Deciders:** Team / feature card [`0008`](../features/0008-URL-Analytics.md)

## Context

Feature `0008` (Weight 13, Level 3) extends `GET /api/stats/{hash}` with richer per-link metrics: `uniqueVisitors`, `lastClick`, and `recentClickRate`, along with RFC 9457 `ProblemDetail` errors for unknown hashes.

Several constraints shape the design:
1. **Modulith boundaries and read cost:** `analytics` cannot query the `clicks` module or its raw `click` table. Computing aggregates by scanning raw clicks on every `GET /api/stats/{hash}` would also degrade to $O(N)$ under load.
2. **Level 3 event coupling:** Weight 13 requires introducing a new cross-module domain event owned by the team; relying solely on the seed `ClickLoggedEvent` is not enough for Level 3.
3. **GDPR / visitor privacy:** Counting unique visitors by storing raw client IP addresses in the database introduces unnecessary personal-data liability.
4. **Multi-replica consistency:** Behind nginx, `app1` and `app2` share PostgreSQL (and tests run on HSQLDB). Counters and deduplication must survive concurrent requests across replicas, and client IP extraction must honour `X-Forwarded-For`.

## Decision

1. **New domain event (`links` -> `analytics`):**
   - Introduce `es.unizar.urlshortener.links.LinkVisitedAnalyticsEvent(hash, visitorToken, occurredAt, eventId)` in the public root package of `links`.
   - In `LinkController`, extract the client address (`X-Forwarded-For` first hop, falling back to `remoteAddr`) and hash it with SHA-256 into an irreversible `visitorToken` before calling `RedirectShortUrl`. Plain IPs are never persisted or published.
   - `LinkService.redirect` publishes `LinkVisitedAnalyticsEvent` alongside the existing seed `ClickLoggedEvent`.

2. **Asynchronous listener and materialised read model (`analytics`):**
   - `LinkStatsListener` consumes `LinkVisitedAnalyticsEvent` via `@ApplicationModuleListener` and delegates to the `UpdateLinkStats` primary port.
   - Extend `link_stats` (`LinkStatsEntity`) with `uniqueVisitors` and `lastClick`, updated via atomic HQL `insert ... on conflict` upserts (`JpaLinkStatsRepository`) with `processed_click_event` idempotency.
   - Track seen `(hash, visitor_token)` pairs in a dedicated `link_unique_visitor` table using atomic conflict-safe inserts so `uniqueVisitors` only increments the first time a token visits a given hash.
   - Record lightweight timestamps per hash in `link_click_window` to compute `recentClickRate` (clicks per minute over a rolling 60-second window) directly from `analytics`, pruned periodically by `ProcessedClickEventPruner` (`@Scheduled`).

3. **Standardised 404 responses (`AnalyticsController`):**
   - When stats for a hash do not exist, throw `StatsNotFoundException` and map it via `@ExceptionHandler` to an HTTP `404 Not Found` `ProblemDetail` (`title = "Stats Not Found"`).

## Consequences

### Positive
- Reads on `GET /api/stats/{hash}` avoid scanning `clicks` and keep `links` and `analytics` decoupled behind public events.
- Concurrent redirects across `app1` and `app2` update `totalClicks`, `uniqueVisitors`, and `lastClick` safely without lost updates.
- Visitor privacy is preserved because only a one-way SHA-256 digest crosses module boundaries and is stored.
- Works identically on HSQLDB (unit/integration tests) and PostgreSQL (Docker Compose) with zero external services added.

### Negative
- Each redirect triggers an additional background listener write in `analytics` (visitor deduplication and rolling-window row), slightly increasing DB write work.
- `link_unique_visitor` retains hashed `(hash, visitor_token)` pairs per shortened URL rather than using an approximate fixed-memory sketch such as HyperLogLog.

## Alternatives considered

| Option | Why rejected |
| --- | --- |
| Query `clicks` on each `GET /api/stats/{hash}` | Violates Modulith module isolation and scales as $O(N)$ with click volume |
| Reuse only `ClickLoggedEvent` with a new IP field | Mutates a seed event owned by `clicks` and fails the Level 3 requirement for a new team event |
| Store raw client IPs in `analytics` | Unnecessary GDPR risk when a hashed token suffices for deduplication |
| Add Redis (`HyperLogLog`) for unique visitors and rate windows | Requires adding and operating a new Redis container in the shared Compose stack for marginal benefit at this load |

## Evidence (defence)

- [x] Event & publisher in `links` (`LinkVisitedAnalyticsEvent`, `LinkController`, `LinkService`)
- [x] Read model, listener, and RFC 9457 error handling in `analytics`
- [x] Acceptance and concurrency tests in `UrlAnalyticsTests` (7/7 passing)
- [x] `./gradlew check` green (ktlint + detekt + `ModularityTests` + tests + JaCoCo >= 60%)
- [x] Run `docker compose up --build -d` and `docker compose --profile load run --rm k6` with Docker Desktop running
