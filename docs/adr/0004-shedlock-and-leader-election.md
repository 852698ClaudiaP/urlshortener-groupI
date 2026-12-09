# ADR 0004: Shedlock and leader election

- **Status:** Accepted
- **Date:** 2026-12-09
- **Deciders:** Niklas Hanisch / feature card [`0006`](../features/0006-URL-expiration.md)

## Context

The URL Expiration feature requires URLs to become inaccessible after an optional expiration date and time by running a background sweep once in a while. This process has to be synchronized, so that only one instance can execute the sweep at a time, because multiple replica could try to run the sweep, which would cause unnecessary work and produce duplicate events.

## Decision

I will use Shedlock with @Scheduled to invoke the method for deleting expired urls after a fixed time interval. This will also publish a new event that will be consumed by analytics. To test this behaviour we create two mock application instances where one already holds a lock. The other instance will try to delete an expired adress but won't succeed since it doesn't hold the lock.

## Consequences

### Positive
All replicas can keep using @Scheduled, while the shared ShedLock store allows at most one replica to run the expiration sweep at a time.

### Negative
Another application can run the sweep directly after the first one finished and returned the lock, which is unnecessary work since most likely no new expired URL will be found.

## Alternatives considered

| Option | Why rejected |
| --- | --- |
| Leader election | There is no other reason to elect one application as the leader. This application would have to do leader-only work, which adds more coordination setup |


## Evidence (defence)

- [x] Code in `es.unizar.urlshortener.links.adapters.scheduling`
- [x] Test or command that proves the decision `./gradlew test`
