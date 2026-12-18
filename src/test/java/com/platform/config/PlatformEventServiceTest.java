package com.platform.config;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.platform.config.PlatformEventService.PublishedEvent;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PlatformEventServiceTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner();

    @Test
    void noArgConstructorRecordsEventsInMemoryWithoutKafka() {
        PlatformEventService service = new PlatformEventService();
        assertFalse(service.isKafkaEnabled());

        service.publishEvent("appointment-events", "CREATED", "apt-1", Map.of("status", "CONFIRMED"));

        assertEquals(1, service.getPublishedEvents().size());
        assertTrue(service.hasEvent("appointment-events", "CREATED"));
        assertFalse(service.hasEvent("appointment-events", "CANCELLED"));
        assertFalse(service.hasEvent("other-topic", "CREATED"));

        service.clearEvents();
        assertTrue(service.getPublishedEvents().isEmpty());
    }

    @Test
    @SuppressWarnings("unchecked")
    void publishesSerializedJsonEventViaKafkaTemplate() throws Exception {
        KafkaTemplate<String, String> kafkaTemplate = mock(KafkaTemplate.class);
        SendResult<String, String> sendResult = mock(SendResult.class);
        when(kafkaTemplate.send(anyString(), anyString(), anyString()))
                .thenReturn(CompletableFuture.completedFuture(sendResult));

        PlatformEventService service = new PlatformEventService(kafkaTemplate, null);
        assertTrue(service.isKafkaEnabled());

        Map<String, Object> metadata = Map.of("status", "CONFIRMED", "clientUuid", "client-123");
        service.publishEvent("appointment-events", "CREATED", "apt-42", metadata);

        ArgumentCaptor<String> payloadCaptor = ArgumentCaptor.forClass(String.class);
        verify(kafkaTemplate).send(eq("appointment-events"), eq("apt-42"), payloadCaptor.capture());

        PublishedEvent deserialized = new ObjectMapper().readValue(payloadCaptor.getValue(), PublishedEvent.class);
        assertEquals("appointment-events", deserialized.topic());
        assertEquals("CREATED", deserialized.action());
        assertEquals("apt-42", deserialized.payloadId());
        assertEquals(metadata, deserialized.metadata());
        assertTrue(service.hasEvent("appointment-events", "CREATED"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void handlesAsyncKafkaSendFailureGracefully() {
        KafkaTemplate<String, String> kafkaTemplate = mock(KafkaTemplate.class);
        CompletableFuture<SendResult<String, String>> failedFuture = new CompletableFuture<>();
        failedFuture.completeExceptionally(new RuntimeException("Broker unavailable"));
        when(kafkaTemplate.send(anyString(), anyString(), anyString())).thenReturn(failedFuture);

        PlatformEventService service = new PlatformEventService(kafkaTemplate, new ObjectMapper());

        assertDoesNotThrow(() ->
                service.publishEvent("appointment-events", "CANCELLED", "apt-99", Map.of("status", "CANCELLED")));

        verify(kafkaTemplate).send(eq("appointment-events"), eq("apt-99"), anyString());
        assertTrue(service.hasEvent("appointment-events", "CANCELLED"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void handlesNullFutureFromKafkaTemplateGracefully() {
        KafkaTemplate<String, String> kafkaTemplate = mock(KafkaTemplate.class);
        when(kafkaTemplate.send(anyString(), anyString(), anyString())).thenReturn(null);

        PlatformEventService service = new PlatformEventService(kafkaTemplate, new ObjectMapper());

        assertDoesNotThrow(() ->
                service.publishEvent("appointment-events", "CREATED", "apt-null", Map.of()));
        assertTrue(service.hasEvent("appointment-events", "CREATED"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void handlesSynchronousKafkaExceptionGracefully() {
        KafkaTemplate<String, String> kafkaTemplate = mock(KafkaTemplate.class);
        when(kafkaTemplate.send(anyString(), anyString(), anyString()))
                .thenThrow(new RuntimeException("Metadata timeout"));

        PlatformEventService service = new PlatformEventService(kafkaTemplate, new ObjectMapper());

        assertDoesNotThrow(() ->
                service.publishEvent("appointment-events", "CREATED", "apt-err", Map.of()));
        assertTrue(service.hasEvent("appointment-events", "CREATED"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void handlesJsonSerializationFailureGracefully() throws Exception {
        KafkaTemplate<String, String> kafkaTemplate = mock(KafkaTemplate.class);
        ObjectMapper failingMapper = mock(ObjectMapper.class);
        when(failingMapper.writeValueAsString(org.mockito.ArgumentMatchers.any()))
                .thenThrow(new JsonProcessingException("Serialization failed") {});

        PlatformEventService service = new PlatformEventService(kafkaTemplate, failingMapper);

        assertDoesNotThrow(() ->
                service.publishEvent("appointment-events", "CREATED", "apt-bad-json", Map.of()));

        verify(kafkaTemplate, never()).send(anyString(), anyString(), anyString());
        assertTrue(service.hasEvent("appointment-events", "CREATED"));
    }

    @Test
    void springBootKafkaAutoConfigurationWiresKafkaTemplateIntoPlatformEventService() {
        contextRunner
                .withConfiguration(AutoConfigurations.of(
                        KafkaAutoConfiguration.class,
                        JacksonAutoConfiguration.class
                ))
                .withUserConfiguration(PlatformEventService.class)
                .withPropertyValues("spring.kafka.bootstrap-servers=kafka:29092")
                .run(context -> {
                    PlatformEventService service = context.getBean(PlatformEventService.class);
                    assertTrue(service.isKafkaEnabled());
                });
    }

    @Test
    void platformEventServiceStartsCleanlyWhenKafkaAutoConfigurationIsExcluded() {
        contextRunner
                .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class))
                .withUserConfiguration(PlatformEventService.class)
                .run(context -> {
                    PlatformEventService service = context.getBean(PlatformEventService.class);
                    assertFalse(service.isKafkaEnabled());
                });
    }
}
