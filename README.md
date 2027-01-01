# EventRelay

A small Java 17 / Spring Boot 3 service for **idempotent webhook ingestion** with a transactional outbox, a retrying Kafka publisher, and a deduplicating consumer.

Built as a focused backend exercise in the reliability patterns that matter for event-driven integrations: duplicate-event handling, retry backoff, dead-lettering, manual replay, health checks, and metrics.

## What it does

- `POST /api/events` accepts an event with an `Idempotency-Key` header. Repeating the same key returns the original event (`200`, `Idempotent-Replayed: true`) instead of creating a duplicate (`201` on first write).
- Events are stored in an `events` table as a **transactional outbox** (`PENDING` → `PUBLISHED` / `DEAD`). A scheduled publisher sends due events to Kafka and records attempts.
- Failed publishes are retried with **exponential, capped backoff** (`1s, 2s, 4s …` by default, max 5 attempts), then parked as `DEAD` with the last error.
- `POST /api/events/{id}/replay` resets a `DEAD` event to `PENDING` so it can be retried manually. Replay of a non-dead event returns `409`.
- The Kafka consumer records each `event_id` in `processed_events` (primary key). Re-delivery is therefore **idempotent**: the duplicate is counted and skipped. Kafka delivery is at-least-once; the unique key turns it into an effectively-once side effect.
- Actuator exposes `/actuator/health` (DB + Kafka cluster check, HTTP 503 when either is down) and `/actuator/prometheus` with counters for accepted, published, failed, dead-lettered, consumed, duplicate, and invalid events.

## Architecture

```
client
  │  POST /api/events  (Idempotency-Key)
  ▼
EventController ──► EventService ──► H2 (events table, unique idempotency_key)
                                           │
                         OutboxPublisher (scheduled, batch, backoff)
                                           │
                                           ▼
                                Kafka topic: events.v1
                                           │
                                           ▼
                     EventConsumer ──► processed_events (PK event_id; dedupe)
```

The outbox row is written in the same database transaction as the event, so an event cannot be accepted without a durable record to publish. Kafka publishing is at-least-once: if the process dies after a send and before the row is marked `PUBLISHED`, the event is published again and the consumer drops the duplicate.

## API

Create an event (new key → `201`; repeated key → `200` with `Idempotent-Replayed: true`):

```bash
curl -i -X POST http://localhost:8080/api/events \
  -H 'Content-Type: application/json' \
  -H 'Idempotency-Key: invoice-42-created' \
  -d '{"type":"invoice.created","payload":{"amount":42,"currency":"INR"}}'
```

Fetch it, replay a dead-lettered event, inspect operational endpoints:

```bash
curl http://localhost:8080/api/events/<id>
curl -X POST http://localhost:8080/api/events/<id>/replay
curl http://localhost:8080/actuator/health
curl http://localhost:8080/actuator/prometheus
```

| Method | Path | Behaviour |
|---|---|---|
| `POST` | `/api/events` | Create or replay by `Idempotency-Key` (1–128 chars) |
| `GET` | `/api/events/{id}` | Fetch a stored event |
| `POST` | `/api/events/{id}/replay` | Reset a `DEAD` event to `PENDING` (`202`); `409` otherwise |
| `GET` | `/actuator/health` | DB + Kafka health (503 when DOWN) |
| `GET` | `/actuator/prometheus` | Prometheus scrape endpoint |

Errors use RFC 9457 `application/problem+json`. Validation failures return a `400` with an `errors` map.

## Run it

Requires Docker (for the Kafka broker) and Java 17 + Maven, or just Docker Compose:

```bash
docker compose up --build
```

Or run the broker in Docker and the app on the host:

```bash
docker compose up -d kafka
KAFKA_BOOTSTRAP_SERVERS=localhost:9092 mvn spring-boot:run
```

The default profile uses an in-memory H2 database, so state resets on restart. Point `spring.datasource.*` at PostgreSQL and add the PostgreSQL driver to persist across restarts.

## Tests

```bash
mvn -B test
```

**20 JUnit 5 tests, all passing (verified in this repository):**

| Suite | Tests | Covers |
|---|---|---|
| `EventApiIntegrationTest` | 10 | create, idempotent replay, key isolation, header/key/body validation, 404, 409, payload read-back |
| `OutboxKafkaIntegrationTest` | 4 | publish → consume once against an embedded Kafka broker, duplicate delivery dedupe, health UP, Prometheus counters |
| `OutboxRetryIntegrationTest` | 2 | failing publisher retries with backoff then dead-letters; dead event replays and publishes |
| `RetryPolicyTest` | 4 | exponential backoff schedule, cap, exhaustion boundary, invalid config rejection |

The Kafka integration tests (`OutboxKafkaIntegrationTest`, 4 tests) use `@EmbeddedKafka` (no external broker needed); the other integration tests use H2 and, for the retry/replay tests, a mocked publisher. Flyway owns the schema.

The repository was smoke-tested with Docker Compose (`docker compose up --build`): `/actuator/health` reported `UP` for DB and Kafka, `POST /api/events` returned `201` then `200` with `Idempotent-Replayed: true` for the same key, a second event reached `PUBLISHED` and incremented `relay_events_published_total`/`relay_events_consumed_total`, and `/actuator/prometheus` exposed the counters.

## Design notes and limits

- **Idempotency key scope** is global per key: the same key always returns the same event, even if the body differs. That is the common webhook-provider contract; hash the body into the key if you need content-sensitive dedupe.
- **Consumer dedupe** is a single `INSERT` against a primary key, so it is safe under concurrent consumers and redelivery. It intentionally does not do business-side side effects beyond recording the ID; in a real system the insert would share a transaction with the handler.
- **Invalid Kafka messages** are counted (`relay_events_invalid_total`) and logged, then skipped. A production deployment should route them to a dead-letter topic instead of dropping them.
- **H2 and single-node Kafka** keep the demo self-contained; PostgreSQL and a replicated cluster are deployment changes, not code changes.
- No authentication layer: the service is an internal component; put it behind your gateway/authz.

## Project layout

```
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
```

## License

MIT
