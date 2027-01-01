package dev.aman.eventrelay.domain;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EventRepository extends JpaRepository<EventEntity, String> {

    Optional<EventEntity> findByIdempotencyKey(String idempotencyKey);

    List<EventEntity> findByStatusAndNextAttemptAtLessThanEqualOrderByCreatedAtAsc(
            EventStatus status, Instant now, Pageable pageable);
}
