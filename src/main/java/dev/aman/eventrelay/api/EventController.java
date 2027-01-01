package dev.aman.eventrelay.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.aman.eventrelay.service.EventService;
import jakarta.validation.Valid;
import java.net.URI;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/events")
public class EventController {

    private final EventService service;
    private final ObjectMapper objectMapper;

    public EventController(EventService service, ObjectMapper objectMapper) {
        this.service = service;
        this.objectMapper = objectMapper;
    }

    @PostMapping
    public ResponseEntity<EventResponse> create(
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody EventRequest request) throws Exception {
        String key = idempotencyKey.trim();
        if (key.isEmpty() || key.length() > 128) {
            throw new IllegalArgumentException("Idempotency-Key must be 1-128 characters");
        }
        String payloadJson = objectMapper.writeValueAsString(request.payload());
        EventService.CreateResult result = service.create(key, request.type().trim(), payloadJson);
        HttpStatus status = result.replayed() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status)
                .header("Idempotent-Replayed", Boolean.toString(result.replayed()))
                .location(URI.create("/api/events/" + result.event().getId()))
                .body(toResponse(result.event()));
    }

    @GetMapping("/{id}")
    public EventResponse get(@PathVariable String id) throws Exception {
        return toResponse(service.get(id));
    }

    @PostMapping("/{id}/replay")
    public ResponseEntity<EventResponse> replay(@PathVariable String id) throws Exception {
        EventResponse body = toResponse(service.replay(id));
        return ResponseEntity.accepted().body(body);
    }

    private EventResponse toResponse(dev.aman.eventrelay.domain.EventEntity event) throws Exception {
        JsonNode payload = objectMapper.readTree(event.getPayload());
        return EventResponse.from(event, payload);
    }
}
