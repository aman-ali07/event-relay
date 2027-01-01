package dev.aman.eventrelay.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.aman.eventrelay.config.RelayProperties;
import dev.aman.eventrelay.domain.EventEntity;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

@Component
public class KafkaEventPublisher {

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final RelayProperties properties;

    public KafkaEventPublisher(
            KafkaTemplate<String, String> kafkaTemplate,
            ObjectMapper objectMapper,
            RelayProperties properties) {
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    public void publish(EventEntity event) throws Exception {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("id", event.getId());
        message.put("type", event.getType());
        message.put("payload", objectMapper.readTree(event.getPayload()));
        message.put("createdAt", event.getCreatedAt().toString());
        String body = objectMapper.writeValueAsString(message);
        kafkaTemplate.send(properties.getTopic(), event.getId(), body).get(5, TimeUnit.SECONDS);
    }
}
