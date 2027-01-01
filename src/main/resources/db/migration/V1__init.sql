CREATE TABLE events (
  id VARCHAR(36) PRIMARY KEY,
  idempotency_key VARCHAR(128) NOT NULL UNIQUE,
  type VARCHAR(100) NOT NULL,
  payload CLOB NOT NULL,
  status VARCHAR(16) NOT NULL,
  attempts INT NOT NULL DEFAULT 0,
  next_attempt_at TIMESTAMP WITH TIME ZONE NOT NULL,
  last_error VARCHAR(500),
  created_at TIMESTAMP WITH TIME ZONE NOT NULL,
  published_at TIMESTAMP WITH TIME ZONE
);

CREATE INDEX idx_events_outbox ON events (status, next_attempt_at);

CREATE TABLE processed_events (
  event_id VARCHAR(36) PRIMARY KEY,
  processed_at TIMESTAMP WITH TIME ZONE NOT NULL
);
