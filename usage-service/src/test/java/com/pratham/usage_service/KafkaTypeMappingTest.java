package com.pratham.usage_service;

import com.pratham.kafka.event.AlertingEvent;
import com.pratham.kafka.event.EnergyUsageEvent;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.support.serializer.JsonDeserializer;
import org.springframework.kafka.support.serializer.JsonSerializer;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;

class KafkaTypeMappingTest {

    @Test
    void readsTelemetryAliasesAndLegacyClassHeaders() throws Exception {
        Properties properties = loadProperties();
        JsonDeserializer<EnergyUsageEvent> deserializer = new JsonDeserializer<>();
        deserializer.configure(Map.of(
                JsonDeserializer.TYPE_MAPPINGS, properties.getProperty("spring.kafka.consumer.properties.spring.json.type.mapping"),
                JsonDeserializer.TRUSTED_PACKAGES, properties.getProperty("spring.kafka.consumer.properties.spring.json.trusted.packages")), false);
        byte[] body = "{\"deviceId\":1,\"energyConsumed\":0.25,\"timestamp\":\"1970-01-01T00:00:00Z\"}".getBytes(StandardCharsets.UTF_8);
        for (String type : new String[]{"energyUsageEvent", "com.pratham.kafka.event.EnergyUsageEvent"}) {
            RecordHeaders headers = new RecordHeaders();
            headers.add("__TypeId__", type.getBytes(StandardCharsets.UTF_8));
            assertThat(deserializer.deserialize("energy-usage", headers, body))
                    .isEqualTo(new EnergyUsageEvent(1L, 0.25, Instant.EPOCH));
        }
    }

    @Test
    void publishesStableAlertTypeAlias() throws Exception {
        Properties properties = loadProperties();
        JsonSerializer<AlertingEvent> serializer = new JsonSerializer<>();
        serializer.configure(Map.of(JsonSerializer.TYPE_MAPPINGS, properties.getProperty(
                "spring.kafka.producer.properties.spring.json.type.mapping")), false);
        RecordHeaders headers = new RecordHeaders();
        serializer.serialize("energy-alerts", headers, new AlertingEvent(1L, "Test", 10, 12, "test@example.com"));
        assertThat(new String(headers.lastHeader("__TypeId__").value(), StandardCharsets.UTF_8))
                .isEqualTo("alertingEvent");
    }

    private Properties loadProperties() throws Exception {
        Properties properties = new Properties();
        try (InputStream input = getClass().getResourceAsStream("/application.properties")) {
            properties.load(input);
        }
        return properties;
    }
}
