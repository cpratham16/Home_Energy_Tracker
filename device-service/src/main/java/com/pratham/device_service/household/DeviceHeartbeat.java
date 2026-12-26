package com.pratham.device_service.household;

import java.time.Instant;
import java.sql.Timestamp;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
class DeviceHeartbeat {
    private final JdbcClient db;
    private final JsonMapper json = JsonMapper.builder().build();

    DeviceHeartbeat(JdbcClient db) { this.db = db; }

    @KafkaListener(topics = "energy.availability.v1", groupId = "device-availability-v1")
    public void availability(String payload) {
        var event = json.readTree(payload);
        db.sql("""
                UPDATE registered_device SET broker_online=?
                WHERE device_key=? AND household_id=? AND active
                """).params(event.get("online").asBoolean(),
                UUID.fromString(event.get("deviceKey").asString()).toString(),
                UUID.fromString(event.get("householdId").asString()).toString()).update();
    }

    @KafkaListener(topics = "energy.observations.v1", groupId = "device-freshness-v1")
    public void update(String payload) {
        var event = json.readTree(payload);
        Timestamp time = Timestamp.from(Instant.parse(event.get("measuredAt").asString()));
        db.sql("""
                UPDATE registered_device SET last_seen_at=? WHERE device_key=? AND active
                AND (last_seen_at IS NULL OR last_seen_at < ?)
                """).params(time, UUID.fromString(event.get("deviceKey").asString()).toString(), time).update();
    }
}
