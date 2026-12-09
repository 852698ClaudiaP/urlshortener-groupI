# Feature: Live Click Stream (SSE / WebSocket)
## Decision
**Owner module**: new streaming + ADR | **Event-coupled**: Y

A client connected to replica A receives click events originating from replica B in real time. Requires fan-out via an external broker — in-process events are invisible across JVMs.

**Traps**: Spring's SseEmitter is per-JVM; without a broker, a client on replica A never sees events from replica B; backpressure handling when clients disconnect.

**Technology hints**: SseEmitter or Spring WebFlux Flux<ServerSentEvent>; broker consumer -> push to all connected emitters; --profile broker.

---

* Weight: 21
* Event-coupled: Y

---

## Later (after the 2 October agreement)

- **ADR:** [docs/adr/0005-live-click-stream-poc.md](../adr/0005-live-click-stream-poc.md) (PoC) and [docs/adr/0009-live-click-stream-level4-broker.md](../adr/0009-live-click-stream-level4-broker.md) (Level-4 RabbitMQ fan-out)

### Acceptance criteria

- [x] **AC1: SSE endpoints and streaming headers:** `GET /api/streaming/clicks` and `GET /api/streaming/clicks/{hash}` respond `200 OK` with `Content-Type: text/event-stream`, `Cache-Control: no-cache`, `X-Accel-Buffering: no`, start async streaming, and immediately emit an initial `connected` event identifying the serving replica.
- [x] **AC2: End-to-end live click delivery:** After creating a short URL (`POST /api/link`) and triggering a redirect (`GET /{hash}`), `clicks` records the click and publishes the team-owned `LiveClickEvent`, and `streaming` pushes the click event (`hash`, `timestamp`, `eventId`, `sourceReplica`, `servedBy`) to both global and matching hash subscribers.
- [x] **AC3: Per-hash filtering:** A client subscribed to `GET /api/streaming/clicks/{hash}` receives click events exclusively for `{hash}` and ignores clicks for other hashes.
- [x] **AC4: Cross-replica fan-out via external broker (Level 4):** Under the `broker` profile (`--profile broker`), `LiveClickEvent` is externalized via Spring Modulith's transactional outbox to the RabbitMQ `FanoutExchange("live-clicks")`; each replica consumes from its own exclusive auto-delete queue (`live-clicks.<replicaId>.<uuid>`) so clicks handled by `app2` are pushed live to SSE clients connected to `app1` (and vice versa).
- [x] **AC5: Idempotency and backpressure/disconnect safety:** Duplicate `eventId` deliveries from at-least-once broker redelivery are deduplicated; failing/disconnected subscribers are isolated and cleaned up immediately (including via periodic `: keepalive` heartbeats) without interrupting other subscribers.
- [x] **AC6: Reverse-proxy streaming behind Nginx:** `docker/nginx.conf` disables proxy buffering and extends `proxy_read_timeout` on `/api/streaming/` so SSE events arrive immediately without 10-second disconnects.

### Scale evidence

- **Delivered level: 4 (parallel · module-isolated · durable via external broker).**
- **Transactional outbox + RabbitMQ fan-out:** `clicks.LiveClickEvent` is annotated with `@Externalized("live-clicks::click")` and persisted in PostgreSQL's `event_publication` outbox inside `RecordClickService`'s transaction before publication to RabbitMQ via `spring-modulith-events-amqp`. Each replica declares its own exclusive auto-delete queue bound to `FanoutExchange("live-clicks")` (`RabbitLiveClickConfiguration` / `RabbitLiveClickListener`).
- **Automated RabbitMQ Testcontainers fan-out proof:** `./gradlew test --tests "es.unizar.urlshortener.streaming.LiveClickStreamRabbitTests"` spins up `rabbitmq:3.13-management-alpine` and proves that a single HTTP redirect on `replica-a` externalizes `LiveClickEvent` through RabbitMQ to both `replica-a`'s live stream subscriber and an independent `replica-b` queue, plus survives malformed broker payloads.
- **Automated end-to-end & resilience suite:** `./gradlew test --tests "es.unizar.urlshortener.streaming.LiveClickStreamTests"` verifies AC1–AC3, AC5 (real redirect → `LiveClickEvent` → SSE subscriber, hash filtering, `eventId` deduplication, failing-subscriber isolation, heartbeat cleanup).
- **Live 2-replica Docker Compose proof:** Running `./scripts/verify-live-stream.sh` against `SPRING_PROFILES_ACTIVE=docker,broker docker compose --profile broker up --build -d` connects an SSE client through Nginx LB (`http://localhost:8080/api/streaming/clicks/{hash}`), triggers redirects across both `app1` and `app2`, and verifies real-time delivery where `sourceReplica != servedBy`.
- **Quality gates:** `./gradlew check` green (`ktlint`, `detekt`, `ModularityTests`, `HexagonalArchitectureTests`, unit/integration/Testcontainers tests, JaCoCo ≥ 60%).

### Qualities

Fill **Assessed** with the grade you claim; **How to test** must falsify that number if it failed.

| Quality | Assessed | How to test |
| --- | --- | --- |
| **Correctness** | 5 | `LiveClickStreamTests` (AC1–AC3, AC5) and `LiveClickStreamRabbitTests` (AC4) pass under `./gradlew check`. |
| **Scalability** | 3.5 | Expected Level 4, delivered Level 4 (`(4−1)/(4−1)×3.5 = 3.5`): `LiveClickStreamRabbitTests` + live 2-replica cross-replica verification via `./scripts/verify-live-stream.sh` on `--profile broker`. |
| **Engineering** | 1.5 | AI disclosure below + `./gradlew check` green + [ADR 0005](../adr/0005-live-click-stream-poc.md) & [ADR 0009](../adr/0009-live-click-stream-level4-broker.md) + `ModularityTests` green. |

**Indicative total:** 10 / 10

### AI disclosure

- **Tools / skills:** Antigravity (Gemini).
- **Used for:** Auditing the PoC against the Level-4 evaluation rubric, designing the Spring Modulith AMQP outbox + RabbitMQ `FanoutExchange` per-replica queue topology, hardening `StreamingController` / `LiveClickStreamService` / `docker/nginx.conf`, writing `LiveClickStreamTests`, `LiveClickStreamRabbitTests`, `scripts/verify-live-stream.sh`, and drafting ADR 0009 and this card's `## Later` section.
- **Human-reviewed:** Architecture choices (`--profile broker` with in-process fallback, isolated feature branch), all modified Kotlin/YAML/Nginx/Docker files, Testcontainers RabbitMQ execution, live 2-replica Compose verification, and `./gradlew check` results reviewed and verified locally by Angelo Lorenzo Di Candia.
