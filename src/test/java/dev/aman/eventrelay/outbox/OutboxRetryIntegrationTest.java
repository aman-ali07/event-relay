package dev.aman.eventrelay.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

import dev.aman.eventrelay.domain.EventEntity;
import dev.aman.eventrelay.domain.EventRepository;
import dev.aman.eventrelay.domain.EventStatus;
import dev.aman.eventrelay.service.EventService;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;

@SpringBootTest(properties = {
        "relay.outbox.poll-interval-ms=50",
        "relay.outbox.base-backoff-ms=50",
        "relay.outbox.max-backoff-ms=200",
        "relay.outbox.max-attempts=3",
        "spring.kafka.listener.auto-startup=false",
        "spring.datasource.url=jdbc:h2:mem:eventrelay-${random.uuid};DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE"
})
class OutboxRetryIntegrationTest {

    @MockBean
    KafkaEventPublisher publisher;

    @Autowired
    EventService service;

    @Autowired
    EventRepository repository;

    @BeforeEach
    void cleanDatabase() {
        Mockito.reset(publisher);
        repository.deleteAll();
    }

    @Test
    void failingPublishRetriesWithBackoffThenDeadLetters() throws Exception {
        doThrow(new RuntimeException("broker down")).when(publisher).publish(any());

        EventEntity created = service.create("key-retry-00000001", "invoice.created", "{\"amount\":1}").event();

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(repository.findById(created.getId()).orElseThrow().getStatus()).isEqualTo(EventStatus.DEAD));

        EventEntity dead = repository.findById(created.getId()).orElseThrow();
        assertThat(dead.getAttempts()).isEqualTo(3);
        assertThat(dead.getLastError()).contains("broker down");
        assertThat(dead.getPublishedAt()).isNull();
    }

    @Test
    void deadEventCanBeReplayedAndPublished() throws Exception {
        doThrow(new RuntimeException("broker down")).when(publisher).publish(any());
        EventEntity created = service.create("key-retry-00000002", "invoice.created", "{\"amount\":1}").event();
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(repository.findById(created.getId()).orElseThrow().getStatus()).isEqualTo(EventStatus.DEAD));

        Mockito.reset(publisher);
        EventEntity replayed = service.replay(created.getId());
        assertThat(replayed.getStatus()).isEqualTo(EventStatus.PENDING);
        assertThat(replayed.getAttempts()).isZero();
        assertThat(replayed.getLastError()).isNull();

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            EventEntity published = repository.findById(created.getId()).orElseThrow();
            assertThat(published.getStatus()).isEqualTo(EventStatus.PUBLISHED);
            assertThat(published.getAttempts()).isEqualTo(1);
            assertThat(published.getPublishedAt()).isNotNull();
        });
    }
}
