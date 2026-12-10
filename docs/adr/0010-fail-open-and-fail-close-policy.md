# ADR 0010: fail-open and fail-close policy

- **Status:** Accepted
- **Date:** 2026-12-09
- **Deciders:** Niklas Hanisch / feature card [`0005`](../features/0005-google-safe-browsing.md)

## Context

We use google safe browsing to check whether a URL is considered safe. The question is now: What happens, when the google service is unavailable and a check is not possible. With a fail-open policy, we would accept every url as long as the service is unavailable, while with a fail-close policy we would not allow url creation.

## Decision

We used fail-open policy because unavailability must not block URL creation.

## Consequences

### Positive
The external factor of the google service is not a factor whether our URL shortener can be used, which results in a higher uptime.

### Negative
Created short URLs can be unsafe, when the google service is unavailable.


## Alternatives considered

| Option | Why rejected |
| --- | --- |
| fail-close policy | Unavailability would block URL creation completely |


## Evidence (defence)

- [x] Code in `es.unizar.urlshortener.links.adapters.validation`
- [x] Test or command that proves the decision `./gradlew test`
