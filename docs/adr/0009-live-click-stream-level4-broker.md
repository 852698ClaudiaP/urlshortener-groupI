# ADR 0009: Level-4 Cross-Replica Live Click Fan-Out via RabbitMQ

- **Status:** Accepted
- **Date:** 2026-12-09
- **Deciders:** Team / feature card [`0007-Live-Click-Stream-(SSE-WebSocket).md`](../features/0007-Live-Click-Stream-(SSE-WebSocket).md)

## Context

Feature `0007` (**Live Click Stream**, Weight 21, ExpectedLevel 4) requires a client connected via SSE to replica A (`app1`) to receive click events generated on replica B (`app2`) in real time.

The PoC documented in [ADR 0005](0005-live-click-stream-poc.md) established the `streaming` Modulith module, the new `clicks.LiveClickEvent` domain event, and `SseEmitter` delivery inside a single JVM (`@ApplicationModuleListener`). However, Spring's `SseEmitter` registry is per-JVM and in-process Modulith events do not cross container boundaries. Furthermore, the seed `docker/nginx.conf` had buffering enabled and a 10-second `proxy_read_timeout`, which buffers and prematurely drops SSE streams behind the load balancer.

Constraints:
1. **Level-4 durability & cross-replica fan-out:** Click events must survive transient broker interruptions via a transactional outbox and reach **every** active replica (broadcast/fan-out, not competing-consumer round-robin).
2. **Closed Modulith & Hexagonal boundaries:** `streaming` may only import `clicks`'s public base-package event (`LiveClickEvent`) and must keep `ModularityTests.ensureHexagonal(SEMI_STRICT)` green.
3. **Zero regressions on default dev / CI / default Compose:** `./gradlew check` (without RabbitMQ) and default `docker compose up --build` must keep working cleanly with in-process fallback, while activating `--profile broker` switches seamlessly to RabbitMQ.

## Decision

1. **Transactional Outbox Externalization (`clicks`):**
   - Add `spring-boot-starter-amqp` and `spring-modulith-events-amqp`.
   - Annotate `es.unizar.urlshortener.clicks.LiveClickEvent` with `@Externalized("live-clicks::click")` and include `sourceReplica` (configured from `REPLICA_ID` / `HOSTNAME`).
   - Spring Modulith persists each event publication in PostgreSQL (`event_publication`) inside `RecordClickService`'s `@Transactional` boundary and externalizes it to RabbitMQ when `spring.modulith.events.externalization.enabled=true` (active under the `broker` profile).

2. **Per-Replica Fan-Out Topology (`streaming.adapters.events`):**
   - `RabbitLiveClickConfiguration` (`@Profile("broker")`) declares a durable `FanoutExchange("live-clicks")` and a per-replica exclusive auto-delete queue (`live-clicks.<replicaId>.<uuid>`) bound to that exchange.
   - `RabbitLiveClickListener` (`@Profile("broker")`, `@RabbitListener`) consumes JSON payloads from the replica's queue, deserializes `LiveClickEvent`, and invokes the `BroadcastLiveClick` primary port. Malformed payloads are logged and discarded without crashing the listener.
   - `LiveClickListener` (`@Profile("!broker")`) remains the in-process `@ApplicationModuleListener` fallback for local dev, unit tests, and non-broker runs.

3. **SSE Hardening & Nginx Reverse Proxy Configuration:**
   - Add a dedicated `location /api/streaming/` block in `docker/nginx.conf` with `proxy_http_version 1.1`, `proxy_set_header Connection ""`, `proxy_buffering off`, `proxy_cache off`, and `proxy_read_timeout 3600s`.
   - In `StreamingController`, set `Cache-Control: no-cache` and `X-Accel-Buffering: no`, include SSE `id` (`eventId`), `sourceReplica`, and `servedBy` in every `click` frame, send periodic `: keepalive` heartbeats, and release subscriptions atomically on `IOException`/`IllegalStateException`/completion/timeout.
   - In `LiveClickStreamService`, isolate failing subscribers per delivery and deduplicate recent `eventId`s (bounded LRU-style window of 4096 IDs) to guarantee idempotent SSE delivery under at-least-once broker semantics.

4. **Compose Activation:**
   - Update `Dockerfile` to use `ENV SPRING_PROFILES_ACTIVE=docker` (overridable via `docker-compose.yml`) and pass `REPLICA_ID` (`app1`/`app2`) and `RABBIT_*` variables in `docker-compose.yml`.
   - Start Level-4 broker mode with: `SPRING_PROFILES_ACTIVE=docker,broker docker compose --profile broker up --build`.

## Consequences

### Positive
- True Level-4 architecture: parallel, module-isolated, and durable via Modulith JDBC outbox + RabbitMQ fanout exchange.
- Every replica receives every click regardless of which replica handled `GET /{hash}` behind Nginx.
- Transparent demo payload (`sourceReplica` vs `servedBy`) makes cross-replica fan-out directly verifiable on the spot at the defence.
- Default `./gradlew check` and plain `docker compose up --build` continue passing without requiring RabbitMQ.

### Negative
- Enabling `broker` mode adds a RabbitMQ container (`--profile broker`) and requires passing `SPRING_PROFILES_ACTIVE=docker,broker`.
- Clients that disconnect while no clicks occur rely on the 15-second SSE heartbeat to detect closed sockets.

## Alternatives considered

| Option | Why rejected |
| --- | --- |
| Shared single RabbitMQ queue across replicas | Competing consumers round-robin messages; only one replica would receive each click, so clients on the other replica would miss events |
| Redis Pub/Sub instead of RabbitMQ | Not part of the seed `--profile broker` stack and lacks durable outbox integration out of the box with `spring-modulith-events-amqp` |
| Direct `RabbitTemplate.convertAndSend` inside `RecordClickService` | Bypasses Spring Modulith's transactional outbox (`event_publication`), losing durability if the broker is temporarily unavailable |
| Always start RabbitMQ in default `docker compose up` | Modifies the shared baseline Compose stack for all teammates; keeping `--profile broker` honors the seed contract and isolates risk |

## Evidence (defence)

- [x] Externalized event & publisher: `src/main/kotlin/es/unizar/urlshortener/clicks/LiveClickEvent.kt`, `RecordClickService.kt`
- [x] Broker topology & adapters: `RabbitLiveClickConfiguration.kt`, `RabbitLiveClickListener.kt`, `LiveClickListener.kt`, `StreamingController.kt`, `LiveClickStreamService.kt`
- [x] Reverse proxy SSE config: `docker/nginx.conf`, `docker-compose.yml`, `Dockerfile`, `src/main/resources/application.yaml`
- [x] End-to-end & unit tests: `./gradlew test --tests "es.unizar.urlshortener.streaming.LiveClickStreamTests"`
- [x] Real RabbitMQ Testcontainers fan-out test: `./gradlew test --tests "es.unizar.urlshortener.streaming.LiveClickStreamRabbitTests"`
- [x] Full quality gates: `./gradlew check`
- [x] Live 2-replica cross-replica verification script: `./scripts/verify-live-stream.sh` against `SPRING_PROFILES_ACTIVE=docker,broker docker compose --profile broker up --build -d`
- [x] Modulith docs (`build/spring-modulith-docs/components.puml`) verifying `streaming -> clicks` without cycles
