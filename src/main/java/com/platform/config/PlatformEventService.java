package com.platform.config;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;

@Service
public class PlatformEventService {

    private static final Logger log = LoggerFactory.getLogger(PlatformEventService.class);

    public record PublishedEvent(String topic, String action, String payloadId, Map<String, Object> metadata) {}

    private final List<PublishedEvent> publishedEvents = new CopyOnWriteArrayList<>();
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;

    public PlatformEventService() {
        this(null, null);
    }

    @Autowired
    public PlatformEventService(
            @Autowired(required = false) KafkaTemplate<String, String> kafkaTemplate,
            @Autowired(required = false) ObjectMapper objectMapper
    ) {
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = Objects.requireNonNullElseGet(objectMapper, JsonMapper::new);
    }

    public boolean isKafkaEnabled() {
        return kafkaTemplate != null;
    }

    public void publishEvent(String topic, String action, String payloadId, Map<String, Object> metadata) {
        PublishedEvent event = new PublishedEvent(topic, action, payloadId, metadata);
        publishedEvents.add(event);

        if (kafkaTemplate != null) {
            try {
                String payload = objectMapper.writeValueAsString(event);
                CompletableFuture<SendResult<String, String>> future = kafkaTemplate.send(topic, payloadId, payload);
                if (future != null) {
                    future.whenComplete((result, ex) -> {
                        if (ex != null) {
                            log.warn("Failed to publish Kafka event to topic={} action={} payloadId={}",
                                    topic, action, payloadId, ex);
                        }
                    });
                }
            } catch (Exception ex) {
                log.warn("Failed to publish Kafka event to topic={} action={} payloadId={}",
                        topic, action, payloadId, ex);
            }
        }
    }

    public List<PublishedEvent> getPublishedEvents() {
        return List.copyOf(publishedEvents);
    }

    public boolean hasEvent(String topic, String action) {
        return publishedEvents.stream()
                .anyMatch(e -> topic.equals(e.topic()) && action.equals(e.action()));
    }

    public void clearEvents() {
        publishedEvents.clear();
    }
}
