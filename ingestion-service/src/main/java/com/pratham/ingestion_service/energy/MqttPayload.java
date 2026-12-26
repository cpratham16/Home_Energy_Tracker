package com.pratham.ingestion_service.energy;

import java.util.UUID;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

record MqttPayload(UUID household, UUID device, TelemetryPipeline.Reading reading, Boolean online) {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
                    DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                    DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY,
                    DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();

    private static UUID key(String text) {
        UUID id = UUID.fromString(text);
        if (!id.toString().equals(text)) throw new IllegalArgumentException();
        return id;
    }

    static MqttPayload parse(String topic, byte[] bytes, int qos, boolean retained) {
        String[] path = topic.split("/", -1);
        if (path.length != 5 || !"homes".equals(path[0]) || !"devices".equals(path[2])
                || qos != 1 || bytes.length > 16384) throw new IllegalArgumentException();
        UUID household = key(path[1]);
        UUID device = key(path[3]);
        if (!(JSON.readTree(bytes) instanceof ObjectNode node)) throw new IllegalArgumentException();
        if ("availability".equals(path[4])) {
            if (!retained || !node.has("status")) throw new IllegalArgumentException();
            boolean online = switch (node.get("status").asString()) {
                case "online" -> true;
                case "offline" -> false;
                default -> throw new IllegalArgumentException();
            };
            return new MqttPayload(household, device, null, online);
        }
        if (!"telemetry".equals(path[4]) || retained || node.has("deviceKey")
                || !node.path("schemaVersion").isIntegralNumber()
                || !node.path("eventId").isString() || !node.path("measuredAt").isString()
                || node.has("rssiDbm") && !node.get("rssiDbm").isIntegralNumber()
                || node.has("firmwareVersion") && !node.get("firmwareVersion").isString()) {
            throw new IllegalArgumentException();
        }
        key(node.get("eventId").asString().toLowerCase(java.util.Locale.ROOT));
        for (String field : new String[]{"powerW", "energyWhTotal", "voltageV", "currentA", "frequencyHz", "powerFactor"}) {
            if (node.has(field) && !node.get(field).isNumber()) throw new IllegalArgumentException();
        }
        node.put("deviceKey", device.toString());
        return new MqttPayload(household, device, JSON.treeToValue(node, TelemetryPipeline.Reading.class), null);
    }
}
