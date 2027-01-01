package dev.aman.eventrelay.api;

import com.fasterxml.jackson.databind.JsonNode;
import dev.aman.eventrelay.domain.EventEntity;
import java.time.Instant;

public record EventResponse(
        String id,
        String idempotencyKey,
        String type,
        JsonNode payload,
        String status,
        int attempts,
        Instant nextAttemptAt,
        String lastError,
        Instant createdAt,
        Instant publishedAt) {

    public static EventResponse from(EventEntity event, JsonNode payload) {
        return new EventResponse(
                event.getId(),
                event.getIdempotencyKey(),
                event.getType(),
                payload,
                event.getStatus().name(),
                event.getAttempts(),
                event.getNextAttemptAt(),
                event.getLastError(),
                event.getCreatedAt(),
                event.getPublishedAt());
    }
}
