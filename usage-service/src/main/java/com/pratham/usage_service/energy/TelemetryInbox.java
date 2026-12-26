package com.pratham.usage_service.energy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
import static com.pratham.usage_service.energy.EnergyMath.*;

@Component
class TelemetryInbox {
    record Reading(UUID eventId, UUID deviceKey, int schemaVersion, String measuredAt, BigDecimal powerW,
                   BigDecimal energyWhTotal, BigDecimal voltageV, BigDecimal currentA, BigDecimal frequencyHz,
                   BigDecimal powerFactor, Integer rssiDbm, String firmwareVersion) {}
    record Event(Reading reading, UUID householdId, long deviceId, UUID roomId, String deviceType,
                 Integer billingCycleDay, String receivedAt, String source) {}

    private final JdbcClient db;
    private final long gapMs;
    static final JsonMapper JSON = JsonMapper.builder().build();

    TelemetryInbox(JdbcClient db, @Value("${energy.max-gap-ms:900000}") long gapMs) {
        this.db = db;
        this.gapMs = gapMs;
    }

    // Kafka orders each device by key. The durable row is both deduplication record and projection outbox.
    @Transactional
    @KafkaListener(topics = "energy.telemetry.v1", groupId = "energy-inbox-v1",
            properties = "value.deserializer=org.apache.kafka.common.serialization.StringDeserializer")
    public void accept(ConsumerRecord<String, String> record) {
        Event e = JSON.readValue(record.value(), Event.class);
        Reading r = e.reading();
        Instant at = Instant.parse(r.measuredAt());
        if (!r.deviceKey().toString().equals(record.key()) || r.schemaVersion()!=1 || e.householdId()==null
                || r.energyWhTotal().signum()<0 || r.powerW().signum()<0 || e.deviceId()<=0
                || r.energyWhTotal().scale()>6 || r.energyWhTotal().precision()-r.energyWhTotal().scale()>12
                || at.getNano()%1_000_000!=0 || e.deviceType()==null || e.source()==null
                || (e.billingCycleDay()!=null && (e.billingCycleDay()<1 || e.billingCycleDay()>31))) {
            throw new IllegalArgumentException("Invalid telemetry record");
        }
        Instant.parse(e.receivedAt());
        var duplicate = db.sql("SELECT payload FROM energy_event WHERE event_id=?")
                .param(r.eventId().toString()).query(String.class).optional();
        if (duplicate.isPresent()) {
            Event original = JSON.readValue(duplicate.get(), Event.class);
            if (!original.householdId().equals(e.householdId()) || !original.reading().equals(r)) {
                throw new IllegalArgumentException("Conflicting event ID");
            }
            return;
        }
        Counter previous = db.sql("""
                SELECT measured_ms, counter_wh FROM energy_event WHERE device_key=?
                ORDER BY measured_ms DESC LIMIT 1
                """).param(record.key()).query(Counter.class).optional().orElse(null);
        Delta result = delta(previous, new Counter(at.toEpochMilli(), r.energyWhTotal()), gapMs);
        db.sql("""
                INSERT INTO energy_event(event_id,home_id,device_key,measured_ms,counter_wh,delta_wh,
                    quality,whole,payload) VALUES (?,?,?,?,?,?,?,?,?)
                """).params(r.eventId().toString(), e.householdId().toString(), record.key(), at.toEpochMilli(),
                r.energyWhTotal(), result.wh(), result.quality(), "WHOLE_HOUSE_METER".equals(e.deviceType()),
                record.value()).update();
    }
}
