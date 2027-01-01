package dev.aman.eventrelay.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.aman.eventrelay.domain.EventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest(properties = {
        "relay.outbox.poll-interval-ms=3600000",
        "spring.kafka.listener.auto-startup=false",
        "spring.datasource.url=jdbc:h2:mem:eventrelay-${random.uuid};DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE"
})
@AutoConfigureMockMvc
class EventApiIntegrationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    EventRepository repository;

    @BeforeEach
    void cleanDatabase() {
        repository.deleteAll();
    }

    private MvcResult postEvent(String key, String body) throws Exception {
        var request = post("/api/events")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
        if (key != null) {
            request = request.header("Idempotency-Key", key);
        }
        return mvc.perform(request).andReturn();
    }

    private String validBody() {
        return "{\"type\":\"invoice.created\",\"payload\":{\"amount\":42,\"currency\":\"INR\"}}";
    }

    @Test
    void createReturns201AndPendingEvent() throws Exception {
        mvc.perform(post("/api/events")
                        .header("Idempotency-Key", "key-create-0001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody()))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(header().string("Idempotent-Replayed", "false"))
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.attempts").value(0))
                .andExpect(jsonPath("$.payload.amount").value(42));
    }

    @Test
    void duplicateIdempotencyKeyReturnsExistingEventWith200() throws Exception {
        MvcResult first = postEvent("key-duplicate-0001", validBody());
        assertThat(first.getResponse().getStatus()).isEqualTo(201);
        String firstId = objectMapper.readTree(first.getResponse().getContentAsString()).get("id").asText();

        MvcResult second = postEvent("key-duplicate-0001", validBody());
        assertThat(second.getResponse().getStatus()).isEqualTo(200);
        assertThat(second.getResponse().getHeader("Idempotent-Replayed")).isEqualTo("true");
        String secondId = objectMapper.readTree(second.getResponse().getContentAsString()).get("id").asText();

        assertThat(secondId).isEqualTo(firstId);
        assertThat(repository.count()).isEqualTo(1);
        assertThat(repository.findByIdempotencyKey("key-duplicate-0001")).isPresent();
    }

    @Test
    void differentIdempotencyKeysCreateDifferentEvents() throws Exception {
        MvcResult first = postEvent("key-a-00000001", validBody());
        MvcResult second = postEvent("key-b-00000001", validBody());

        assertThat(first.getResponse().getStatus()).isEqualTo(201);
        assertThat(second.getResponse().getStatus()).isEqualTo(201);
        String firstId = objectMapper.readTree(first.getResponse().getContentAsString()).get("id").asText();
        String secondId = objectMapper.readTree(second.getResponse().getContentAsString()).get("id").asText();
        assertThat(firstId).isNotEqualTo(secondId);
        assertThat(repository.count()).isEqualTo(2);
    }

    @Test
    void missingIdempotencyKeyReturns400() throws Exception {
        MvcResult result = postEvent(null, validBody());
        assertThat(result.getResponse().getStatus()).isEqualTo(400);
    }

    @Test
    void blankIdempotencyKeyReturns400() throws Exception {
        MvcResult result = postEvent("   ", validBody());
        assertThat(result.getResponse().getStatus()).isEqualTo(400);
    }

    @Test
    void oversizedIdempotencyKeyReturns400() throws Exception {
        MvcResult result = postEvent("k".repeat(129), validBody());
        assertThat(result.getResponse().getStatus()).isEqualTo(400);
    }

    @Test
    void invalidBodyReturns400WithFieldErrors() throws Exception {
        mvc.perform(post("/api/events")
                        .header("Idempotency-Key", "key-invalid-0001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"\",\"payload\":null}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.type").isNotEmpty())
                .andExpect(jsonPath("$.errors.payload").isNotEmpty());
    }

    @Test
    void unknownEventReturns404() throws Exception {
        mvc.perform(get("/api/events/does-not-exist"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.title").value("Event not found"));
    }

    @Test
    void getEventReturnsStoredPayload() throws Exception {
        MvcResult created = postEvent("key-get-00000001", validBody());
        JsonNode body = objectMapper.readTree(created.getResponse().getContentAsString());
        String id = body.get("id").asText();

        mvc.perform(get("/api/events/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.type").value("invoice.created"))
                .andExpect(jsonPath("$.payload.currency").value("INR"));
    }

    @Test
    void replayOfNonDeadEventReturns409() throws Exception {
        MvcResult created = postEvent("key-replay-00001", validBody());
        String id = objectMapper.readTree(created.getResponse().getContentAsString()).get("id").asText();

        mvc.perform(post("/api/events/" + id + "/replay"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Event cannot be replayed"));
    }
}
