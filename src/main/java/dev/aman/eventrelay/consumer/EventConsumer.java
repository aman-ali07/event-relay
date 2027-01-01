package dev.aman.eventrelay.consumer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class EventConsumer {

    private static final Logger log = LoggerFactory.getLogger(EventConsumer.class);

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final Counter consumed;
    private final Counter duplicate;
    private final Counter invalid;

    public EventConsumer(
            JdbcTemplate jdbc,
            ObjectMapper objectMapper,
            Clock clock,
            MeterRegistry registry) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.consumed = Counter.builder("relay.events.consumed").register(registry);
        this.duplicate = Counter.builder("relay.events.duplicate").register(registry);
        this.invalid = Counter.builder("relay.events.invalid").register(registry);
    }

    @KafkaListener(topics = "${relay.topic:events.v1}", groupId = "${relay.consumer-group:event-relay-consumer}")
    public void onMessage(String message) {
        String eventId;
        try {
            JsonNode node = objectMapper.readTree(message);
            eventId = node.path("id").asText("");
        } catch (Exception ex) {
            invalid.increment();
            log.warn("Discarding malformed event message: {}", ex.getMessage());
            return;
        }
        if (eventId.isBlank()) {
            invalid.increment();
            log.warn("Discarding event message without id");
            return;
        }
        try {
            jdbc.update(
                    "INSERT INTO processed_events (event_id, processed_at) VALUES (?, ?)",
                    eventId,
                    Timestamp.from(clock.instant()));
            consumed.increment();
            log.debug("Processed event {}", eventId);
        } catch (DuplicateKeyException alreadyProcessed) {
            duplicate.increment();
            log.debug("Skipped duplicate delivery of event {}", eventId);
        }
    }
}
