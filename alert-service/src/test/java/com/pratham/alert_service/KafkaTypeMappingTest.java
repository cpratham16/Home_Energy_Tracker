package com.pratham.alert_service;

import com.pratham.kafka.event.AlertingEvent;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.support.serializer.JsonDeserializer;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;

class KafkaTypeMappingTest {

    @Test
    void readsAlertAliasesAndLegacyClassHeaders() throws Exception {
        Properties properties = new Properties();
        try (InputStream input = getClass().getResourceAsStream("/application.properties")) {
            properties.load(input);
        }
        JsonDeserializer<AlertingEvent> deserializer = new JsonDeserializer<>();
        deserializer.configure(Map.of(
                JsonDeserializer.TYPE_MAPPINGS, properties.getProperty("spring.kafka.consumer.properties.spring.json.type.mapping"),
                JsonDeserializer.TRUSTED_PACKAGES, properties.getProperty("spring.kafka.consumer.properties.spring.json.trusted.packages")), false);
        byte[] body = "{\"userId\":1,\"message\":\"Test\",\"threshold\":10,\"energyConsumed\":12,\"email\":\"test@example.com\"}".getBytes(StandardCharsets.UTF_8);
        for (String type : new String[]{"alertingEvent", "com.pratham.kafka.event.AlertingEvent"}) {
            RecordHeaders headers = new RecordHeaders();
            headers.add("__TypeId__", type.getBytes(StandardCharsets.UTF_8));
            AlertingEvent event = deserializer.deserialize("energy-alerts", headers, body);
            assertThat(event.getUserId()).isEqualTo(1L);
            assertThat(event.getEnergyConsumed()).isEqualTo(12);
        }
    }
}
