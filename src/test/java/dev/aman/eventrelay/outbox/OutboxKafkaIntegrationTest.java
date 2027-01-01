package dev.aman.eventrelay.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.aman.eventrelay.domain.EventRepository;
import dev.aman.eventrelay.domain.EventStatus;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest(properties = {
        "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}",
        "relay.outbox.poll-interval-ms=50",
        "relay.outbox.base-backoff-ms=50",
        "relay.outbox.max-backoff-ms=200",
        "relay.outbox.max-attempts=3",
        "spring.datasource.url=jdbc:h2:mem:eventrelay-${random.uuid};DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE"
})
@EmbeddedKafka(partitions = 1, topics = {"events.v1"})
@AutoConfigureMockMvc
class OutboxKafkaIntegrationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    EventRepository repository;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MeterRegistry registry;

    @Autowired
    KafkaTemplate<String, String> kafkaTemplate;

    @BeforeEach
    void cleanDatabase() {
        repository.deleteAll();
        jdbc.update("DELETE FROM processed_events");
    }

    private String createEvent(String key) throws Exception {
        MvcResult result = mvc.perform(post("/api/events")
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"invoice.created\",\"payload\":{\"amount\":42}}"))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asText();
    }

    private int processedCount(String id) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM processed_events WHERE event_id = ?", Integer.class, id);
        return count == null ? 0 : count;
    }

    private double counter(String name) {
        return registry.get(name).counter().count();
    }

    @Test
    void eventIsPublishedAndConsumedExactlyOnce() throws Exception {
        String id = createEvent("key-kafka-0000001");

        await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
                assertThat(repository.findById(id).orElseThrow().getStatus()).isEqualTo(EventStatus.PUBLISHED));
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
                assertThat(processedCount(id)).isEqualTo(1));

        var stored = repository.findById(id).orElseThrow();
        assertThat(stored.getAttempts()).isEqualTo(1);
        assertThat(stored.getPublishedAt()).isNotNull();
        assertThat(stored.getLastError()).isNull();
    }

    @Test
    void duplicateKafkaDeliveryIsProcessedOnlyOnce() throws Exception {
        String id = createEvent("key-kafka-dup-0001");
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
                assertThat(repository.findById(id).orElseThrow().getStatus()).isEqualTo(EventStatus.PUBLISHED));
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
                assertThat(processedCount(id)).isEqualTo(1));
        double duplicatesBefore = counter("relay.events.duplicate");

        kafkaTemplate.send("events.v1", id, "{\"id\":\"" + id + "\"}").get(10, TimeUnit.SECONDS);

        await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
                assertThat(counter("relay.events.duplicate")).isGreaterThan(duplicatesBefore));
        assertThat(processedCount(id)).isEqualTo(1);
    }

    @Test
    void healthReportsDatabaseAndKafkaUp() throws Exception {
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components.db.status").value("UP"))
                .andExpect(jsonPath("$.components.kafka.status").value("UP"));
    }

    @Test
    void prometheusExposesRelayCounters() throws Exception {
        String id = createEvent("key-kafka-prom-001");
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
                assertThat(processedCount(id)).isEqualTo(1));

        mvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andExpect(result -> assertThat(result.getResponse().getContentAsString())
                        .contains("relay_events_accepted_total")
                        .contains("relay_events_published_total")
                        .contains("relay_events_consumed_total"));
    }
}
