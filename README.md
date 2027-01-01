<div align="center">
  <img src="docs/assets/logo.svg" alt="EventRelay — idempotent webhook relay" width="460">

  [![CI](https://github.com/aman-ali07/event-relay/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/aman-ali07/event-relay/actions/workflows/ci.yml)
  [![Java 17](https://img.shields.io/badge/Java-17-2f5bff?style=flat-square)](pom.xml)
  [![Spring Boot 3.3.5](https://img.shields.io/badge/Spring%20Boot-3.3.5-157a53?style=flat-square)](pom.xml)
  [![Apache Kafka](https://img.shields.io/badge/Apache%20Kafka-events.v1-081330?style=flat-square)](#how-it-works)
  [![Tests](https://img.shields.io/badge/tests-20%20passing-157a53?style=flat-square)](#tests)
  [![License MIT](https://img.shields.io/badge/license-MIT-ffb020?style=flat-square)](LICENSE)

  **[Visual walkthrough](https://aman-ali07.github.io/event-relay/)** · [How it works](#how-it-works) · [Quick start](#try-it-in-about-a-minute) · [API](#api)
</div>

## What is EventRelay?

EventRelay is a small **Java 17 / Spring Boot 3** service that takes in webhook-style events and hands them off to **Apache Kafka** without losing them or creating duplicates.

Think of it as a careful hand-off:

- **Accept once** — a request carries an `Idempotency-Key`. Send the same key again and you get the original event back instead of a second one.
- **Store safely** — the event is saved in an `events` outbox row before anything is sent to Kafka.
- **Deliver reliably** — a scheduled publisher sends due events to Kafka. Failed sends retry with exponential backoff.
- **Recover** — after 5 failed attempts the event is marked `DEAD` with its last error and can be replayed manually.
- **Consume once** — the Kafka consumer records each `event_id` in `processed_events`, so duplicate deliveries are counted and skipped.

It is a focused backend exercise in reliability patterns — idempotency, transactional outbox, retries, dead-lettering, deduplication, health checks, and metrics — **not** production infrastructure.

## Why it exists

| Situation | What EventRelay does |
|---|---|
| A client retries the same request | Returns the original event with `200` and `Idempotent-Replayed: true`; first write returns `201` |
| Kafka is briefly unavailable | Keeps the row `PENDING`, retries with capped exponential backoff, then parks it as `DEAD` after 5 attempts |
| An operator wants to retry a dead event | `POST /api/events/{id}/replay` resets a `DEAD` event to `PENDING` (`409` for any other status) |
| Kafka delivers the same message twice | `processed_events` has `event_id` as its primary key, so the duplicate is counted and skipped |
| Someone asks whether the service is healthy | `/actuator/health` checks the database and Kafka; `/actuator/prometheus` exposes counters |

## How it works

![EventRelay architecture: client, API, outbox table, publisher, Kafka, consumer, processed_events, and retry/replay path](docs/assets/architecture.svg)

1. **Accept** — `POST /api/events` validates the body and checks the `Idempotency-Key` (1–128 characters). A new key creates a row and returns `201`; a known key returns the original event with `200` and `Idempotent-Replayed: true`. A unique constraint on the key makes concurrent retries safe.
2. **Store as outbox** — the `events` table is the outbox: status `PENDING` → `PUBLISHED` or `DEAD`, plus attempt count, next retry time, and last error.
3. **Publish** — `OutboxPublisher` runs on a schedule, picks due `PENDING` rows in batches, and publishes them to Kafka topic `events.v1`. Success marks the row `PUBLISHED`.
4. **Retry, dead-letter, replay** — a failed publish records the attempt and schedules the next try with exponential backoff (`1s, 2s, 4s …`, capped by default at 60s, max 5 attempts). Once attempts are exhausted, the row becomes `DEAD`. Only dead events can be replayed.
5. **Consume and deduplicate** — `EventConsumer` listens to `events.v1`. It inserts the event ID into `processed_events`; because `event_id` is the primary key, a redelivered message hits a duplicate key, increments the duplicate counter, and is skipped.

Kafka delivery is **at-least-once**. If the service crashes after sending to Kafka and before marking the row `PUBLISHED`, the event is published again and the consumer drops the duplicate — turning at-least-once delivery into an effectively-once side effect.

## Try it in about a minute

The only requirement is **Docker** (for the Compose stack). The first build takes a few minutes while Maven downloads dependencies.

```bash
git clone https://github.com/aman-ali07/event-relay.git
cd event-relay
docker compose up --build
```

Once the app is up, send an event from a second terminal:

```bash
curl -i -X POST http://localhost:8080/api/events \
  -H 'Content-Type: application/json' \
  -H 'Idempotency-Key: invoice-42-created' \
  -d '{"type":"invoice.created","payload":{"amount":42,"currency":"INR"}}'
```

The first request returns **`201`** with `Idempotent-Replayed: false` and the stored event. It starts as `PENDING` and is picked up by the scheduled publisher on the next tick (about 500 ms by default). Run the same command again: it returns **`200`** with `Idempotent-Replayed: true` and the **same event ID**.

Check health, stored state, and metrics:

```bash
curl http://localhost:8080/actuator/health
curl http://localhost:8080/api/events/<id>
curl http://localhost:8080/actuator/prometheus
```

Replay a dead event:

```bash
curl -X POST http://localhost:8080/api/events/<id>/replay
```

### Run without Compose for the app

```bash
docker compose up -d kafka
KAFKA_BOOTSTRAP_SERVERS=localhost:9092 mvn spring-boot:run
```

Requires Java 17 and Maven on the host. The default profile uses an in-memory H2 database, so state resets when the app restarts. Point `spring.datasource.*` at PostgreSQL and add the PostgreSQL driver to persist across restarts.

## API

| Method | Path | Behaviour |
|---|---|---|
| `POST` | `/api/events` | Create an event, or return the original one when the `Idempotency-Key` was already seen (`201` new, `200` replay) |
| `GET` | `/api/events/{id}` | Fetch a stored event with status, attempts, last error, and timestamps |
| `POST` | `/api/events/{id}/replay` | Reset a `DEAD` event to `PENDING` (`202`); any other status returns `409` |
| `GET` | `/actuator/health` | Database and Kafka health; `503` when either is down |
| `GET` | `/actuator/prometheus` | Prometheus counters for accepted, published, failed, dead-lettered, consumed, duplicate, and invalid events |

Errors use RFC 9457 `application/problem+json`. Validation failures return `400` with an `errors` map.

## Reliability features

- **Idempotent ingestion** — unique `Idempotency-Key`, duplicate-key race fallback, `Idempotent-Replayed` response header.
- **Transactional-outbox pattern** — the event row is stored before publishing; a scheduled publisher sends due rows and records attempts.
- **Retries and dead-letter status** — exponential, capped backoff; `DEAD` status after max attempts with the last error; manual replay back to `PENDING`.
- **Deduplicating consumer** — `processed_events` primary key on `event_id`; invalid Kafka messages are counted, logged, and skipped.
- **Observability** — Spring Boot Actuator health with a custom Kafka `AdminClient.describeCluster` indicator, plus Prometheus counters.
- **Packaging and CI** — multi-stage Dockerfile running as non-root UID `10001`, Docker Compose stack, and GitHub Actions running tests and a Docker build.

## Tests

```bash
mvn -B test
```

**20 JUnit 5 tests, all passing** (verified locally and in CI):

| Suite | Tests | Covers |
|---|---:|---|
| `EventApiIntegrationTest` | 10 | create, idempotent replay, key isolation, header/key/body validation, 404, 409, payload read-back |
| `OutboxKafkaIntegrationTest` | 4 | publish → consume once against an embedded Kafka broker, duplicate delivery dedupe, health UP, Prometheus counters |
| `OutboxRetryIntegrationTest` | 2 | failing publisher retries with backoff then dead-letters; dead event replays and publishes |
| `RetryPolicyTest` | 4 | exponential backoff schedule, cap, exhaustion boundary, invalid config rejection |

The Kafka integration tests (`OutboxKafkaIntegrationTest`, 4 tests) use `@EmbeddedKafka` — no external broker needed. The other integration tests use H2, with a mocked publisher for the retry/replay tests. Flyway owns the schema.

CI (`.github/workflows/ci.yml`) runs `mvn -B verify` and `docker build` on every push and pull request. The Compose stack was also smoke-tested end to end: `/actuator/health` reported `UP` for H2 and Kafka, the same key returned `201` then `200` with `Idempotent-Replayed: true`, a second event reached `PUBLISHED`, and Prometheus counters incremented.

## Design notes and limits

- **Outbox shape** — there is no separate outbox table: the `events` row itself is the outbox row. `EventService.create()` performs a single insert and relies on the unique idempotency key; a duplicate-key race reads and returns the winner. Because there is only one write, there is no database/Kafka dual-write gap.
- **Idempotency key scope** is global per key: the same key always returns the same event, even if the body differs. That is the common webhook-provider contract; hash the body into the key if you need content-sensitive dedupe.
- **Dead-lettering is a `DEAD` status**, not a Kafka dead-letter topic. Manual replay resets the row to `PENDING`.
- **Consumer dedupe** is a single `INSERT` against a primary key, so it is safe under concurrent consumers and redelivery. It records the event ID and does not run business-side side effects; in a real system the insert would share a transaction with the handler.
- **Invalid Kafka messages** are counted (`relay_events_invalid_total`), logged, and skipped. A production deployment should route them to a dead-letter topic instead of dropping them.
- **H2 and single-node Kafka** keep the demo self-contained; PostgreSQL and a replicated cluster are deployment changes, not code changes.
- **No authentication layer** — the service is an internal component; put it behind your gateway/authz.
- **Test scope** — only the 4 `OutboxKafkaIntegrationTest` tests use embedded Kafka; the other integration tests use H2, and the retry/replay tests mock the publisher.

## Project layout

```text
docs/                         Static project website and SVG assets
src/main/java/dev/aman/eventrelay
  api/          REST controller, request/response DTOs, problem-details advice
  config/       RelayProperties (topic, consumer group, outbox knobs)
  consumer/     Kafka listener with processed_events dedupe
  domain/       EventEntity, EventStatus, EventRepository
  health/       Kafka cluster health indicator
  outbox/       KafkaEventPublisher, OutboxPublisher, RetryPolicy
  service/      EventService (create, read, replay)
src/main/resources
  application.yml
  db/migration/V1__init.sql
src/test/java/...            20 JUnit 5 tests
Dockerfile, docker-compose.yml, .github/workflows/ci.yml
```

## License

MIT — see [LICENSE](LICENSE).
