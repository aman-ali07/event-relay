package dev.aman.eventrelay.service;

import dev.aman.eventrelay.domain.EventEntity;
import dev.aman.eventrelay.domain.EventRepository;
import dev.aman.eventrelay.domain.EventStatus;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class EventService {

    private final EventRepository repository;
    private final Clock clock;
    private final Counter accepted;

    public EventService(EventRepository repository, Clock clock, MeterRegistry registry) {
        this.repository = repository;
        this.clock = clock;
        this.accepted = Counter.builder("relay.events.accepted")
                .description("Events accepted by the API, including idempotent replays")
                .register(registry);
    }

    /**
     * Not transactional on purpose: a unique-key race rolls back only the failed insert,
     * then the winner's row is read in a fresh transaction and returned as a replay.
     */
    public CreateResult create(String idempotencyKey, String type, String payloadJson) {
        var existing = repository.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            accepted.increment();
            return new CreateResult(existing.get(), true);
        }
        var event = new EventEntity(UUID.randomUUID().toString(), idempotencyKey, type, payloadJson, clock.instant());
        try {
            repository.saveAndFlush(event);
            accepted.increment();
            return new CreateResult(event, false);
        } catch (DataIntegrityViolationException race) {
            var winner = repository.findByIdempotencyKey(idempotencyKey).orElseThrow(() -> race);
            accepted.increment();
            return new CreateResult(winner, true);
        }
    }

    public EventEntity get(String id) {
        return repository.findById(id)
                .orElseThrow(() -> new EventNotFoundException(id));
    }

    @Transactional
    public EventEntity replay(String id) {
        var event = repository.findById(id).orElseThrow(() -> new EventNotFoundException(id));
        if (event.getStatus() != EventStatus.DEAD) {
            throw new ReplayConflictException(id, event.getStatus());
        }
        event.resetForReplay(clock.instant());
        return repository.save(event);
    }

    public record CreateResult(EventEntity event, boolean replayed) {
    }

    public static class EventNotFoundException extends RuntimeException {

        public EventNotFoundException(String id) {
            super("Event not found: " + id);
        }
    }

    public static class ReplayConflictException extends RuntimeException {

        public ReplayConflictException(String id, EventStatus status) {
            super("Event " + id + " is " + status + "; only DEAD events can be replayed");
        }
    }
}
