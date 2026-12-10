# Feature: CSV Upload

## Decision

**Owner module**: links | **Event-coupled**: Y (each row emits ShortUrlCreatedEvent)

Enables batch URL shortening: users upload a CSV of URLs and receive a CSV of shortened URLs.
Each row is processed individually; a single failure does not abort the batch. The response is a CSV with the same columns plus shortUrl and status.

**Traps**: RFC 4180 edge cases [10] (quoted commas, embedded newlines); row-level vs request-level error handling. Claiming Level 3 (weight 13) requires a new event of your own; re-emitting ShortUrlCreatedEvent does not count. For Level 4, rows go through an outbox — blocking the HTTP response on that async work is wrong.

**Technology hints**: Apache Commons CSV or OpenCSV; multipart/form-data; Spring @Async
for Level 2; Modulith outbox for Level 4.

---

- **Weight:** 21
- **Event-coupled:** Y
- **ADR:** [`0007-CSV-upload.md`](../adr/0007-CSV-upload.md)

## Acceptance criteria

- [x] The test checks that the CSV generates another csv with shortened URLs (`LinkCSVTests`)

## Scale evidence

The code doesn't get blocked if any of the URL creation fails.

## Qualities

| Quality | Assessed | How to test |
| --- | --- | --- |
| **Correctness** | 4 | Passes the test (`LinkCSVTests`) |
| **Scalability** | 1 | Scale evidence above. Not `ModularityTests`. |
| **Engineering** | 0.75 | Hard gates: AI disclosure + `./gradlew check`. Then ADR + `ModularityTests`: both → **1.5**, one → **0.75**. |

**Indicative total:** 5.75 / 10

## AI disclosure

- **Tools / skills:** ChatGPT, GitHub Copilot
- **Used for:** Research features like modulith and outboxes and generating CSV processing code and tests.
- **Human-reviewed:** I have revised all of the code to make sure I understand it and it fullfills the requirements
