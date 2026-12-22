package com.pratham.ingestion_service;

import com.pratham.kafka.event.EnergyUsageEvent;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.support.serializer.JsonSerializer;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;

class KafkaTypeMappingTest {

    @Test
    void publishesStableTelemetryTypeAlias() throws Exception {
        Properties properties = new Properties();
        try (InputStream input = getClass().getResourceAsStream("/application.properties")) {
            properties.load(input);
        }
        JsonSerializer<EnergyUsageEvent> serializer = new JsonSerializer<>();
        serializer.configure(Map.of(JsonSerializer.TYPE_MAPPINGS, properties.getProperty(
                "spring.kafka.producer.properties.spring.json.type.mapping")), false);
        RecordHeaders headers = new RecordHeaders();
        serializer.serialize("energy-usage", headers, new EnergyUsageEvent(1L, 0.25, Instant.EPOCH));
        assertThat(new String(headers.lastHeader("__TypeId__").value(), StandardCharsets.UTF_8))
                .isEqualTo("energyUsageEvent");
    }
}
