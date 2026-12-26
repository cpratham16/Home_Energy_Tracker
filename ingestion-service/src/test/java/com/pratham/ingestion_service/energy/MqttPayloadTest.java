package com.pratham.ingestion_service.energy;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MqttPayloadTest {
    private final UUID home = UUID.randomUUID();
    private final UUID device = UUID.randomUUID();
    private final String base = "homes/" + home + "/devices/" + device + "/";
    private final String body = """
            {"schemaVersion":1,"eventId":"fba7c914-469a-4ba1-900f-31d826a47dd3",
             "measuredAt":"2026-01-01T00:00:00Z","powerW":20.2,"energyWhTotal":1025}
            """.trim();

    private MqttPayload parse(String topic, String json, int qos, boolean retain) {
        return MqttPayload.parse(topic, json.getBytes(StandardCharsets.UTF_8), qos, retain);
    }

    @Test void resolvesTopic() {
        var event = parse(base + "telemetry", body, 1, false);
        assertEquals(home, event.household());
        assertEquals(device, event.reading().deviceKey());
        assertNull(event.online());
    }

    @Test void rejectsOverridesAndMalformedInput() {
        for (String field : new String[]{"deviceKey", "householdId", "source", "powerW"}) {
            String extra = "{\"" + field + "\":null," + body.substring(1);
            assertThrows(RuntimeException.class, () -> parse(base + "telemetry", extra, 1, false));
        }
        for (String invalid : new String[]{"{", "[]", body + "{}", body.replace("20.2", "\"20.2\"")}) {
            assertThrows(RuntimeException.class, () -> parse(base + "telemetry", invalid, 1, false));
        }
    }

    @Test void rejectsInvalidRoutingAndDelivery() {
        assertThrows(IllegalArgumentException.class, () -> parse(base + "telemetry", body, 0, false));
        assertThrows(IllegalArgumentException.class, () -> parse(base + "telemetry", body, 1, true));
        for (String topic : new String[]{base + "other", base + "telemetry/", "homes/x/devices/y/telemetry"}) {
            assertThrows(IllegalArgumentException.class, () -> parse(topic, body, 1, false));
        }
    }

    @Test void availabilityMustBeRetained() {
        String json = "{\"status\":\"offline\"}";
        assertFalse(parse(base + "availability", json, 1, true).online());
        assertThrows(IllegalArgumentException.class, () -> parse(base + "availability", json, 1, false));
        assertThrows(IllegalArgumentException.class, () -> parse(base + "availability", "{}", 1, true));
    }
}
