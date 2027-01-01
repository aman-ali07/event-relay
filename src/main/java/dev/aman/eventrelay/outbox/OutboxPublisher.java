package dev.aman.eventrelay.outbox;

import dev.aman.eventrelay.config.RelayProperties;
import dev.aman.eventrelay.domain.EventEntity;
import dev.aman.eventrelay.domain.EventRepository;
import dev.aman.eventrelay.domain.EventStatus;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class OutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);

    private final EventRepository repository;
    private final KafkaEventPublisher publisher;
    private final RelayProperties properties;
    private final RetryPolicy retryPolicy;
    private final Clock clock;
    private final Counter published;
    private final Counter failed;
    private final Counter dead;

    public OutboxPublisher(
            EventRepository repository,
            KafkaEventPublisher publisher,
            RelayProperties properties,
            Clock clock,
            MeterRegistry registry) {
        this.repository = repository;
        this.publisher = publisher;
        this.properties = properties;
        this.retryPolicy = RetryPolicy.from(properties.getOutbox());
        this.clock = clock;
        this.published = Counter.builder("relay.events.published").register(registry);
        this.failed = Counter.builder("relay.events.publish_failed").register(registry);
        this.dead = Counter.builder("relay.events.dead_lettered").register(registry);
    }

    @Scheduled(fixedDelayString = "${relay.outbox.poll-interval-ms:500}")
    public void publishDueEvents() {
        Instant now = clock.instant();
        List<EventEntity> due = repository.findByStatusAndNextAttemptAtLessThanEqualOrderByCreatedAtAsc(
                EventStatus.PENDING, now, PageRequest.of(0, properties.getOutbox().getBatchSize()));
        for (EventEntity event : due) {
            publishOne(event, now);
        }
    }

    /**
     * Kafka is at-least-once: a crash after send and before the DB update can republish,
     * which is safe because the consumer deduplicates on event id.
     */
    void publishOne(EventEntity event, Instant now) {
        try {
            publisher.publish(event);
            event.markPublished(now);
            repository.save(event);
            published.increment();
        } catch (Exception ex) {
            int attempts = event.getAttempts() + 1;
            String error = ex.getClass().getSimpleName() + ": " + ex.getMessage();
            if (retryPolicy.exhausted(attempts)) {
                event.markDead(attempts, error);
                dead.increment();
                log.warn("Dead-lettered event {} after {} attempts: {}", event.getId(), attempts, error);
            } else {
                event.recordFailure(attempts, now.plusMillis(retryPolicy.delayMs(attempts)), error);
                log.info("Publish failed for event {} (attempt {}); retrying in {} ms",
                        event.getId(), attempts, retryPolicy.delayMs(attempts));
            }
            repository.save(event);
            failed.increment();
        }
    }
}
