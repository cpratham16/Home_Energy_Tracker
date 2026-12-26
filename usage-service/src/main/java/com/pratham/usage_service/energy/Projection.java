package com.pratham.usage_service.energy;

import com.influxdb.client.InfluxDBClient;
import com.influxdb.client.domain.WritePrecision;
import com.influxdb.client.write.Point;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import static com.pratham.usage_service.energy.EnergyMath.*;
import static com.pratham.usage_service.energy.TelemetryInbox.*;

@Component
@Slf4j
@ConditionalOnProperty(name="energy.projection.enabled", matchIfMissing=true)
class Projection {
    record Row(long seq, String payload, BigDecimal deltaWh, String quality) {}
    private final JdbcClient db;
    private final InfluxDBClient influx;
    private final KafkaTemplate<String,Object> kafka;
    @Value("${influx.org}") private String influxOrg;
    @Value("${influx.bucket}") private String bucket;
    private int failures;
    private long resumeAt;

    Projection(JdbcClient db, InfluxDBClient influx, KafkaTemplate<String,Object> kafka) {
        this.db = db;
        this.influx = influx;
        this.kafka = kafka;
    }

    @Scheduled(fixedDelayString = "${energy.flush-ms:500}")
    public void flush() {
        if (System.currentTimeMillis() < resumeAt) return;
        for (Row row : db.sql("""
                SELECT seq,payload,delta_wh,quality FROM energy_event
                WHERE projected=FALSE ORDER BY seq LIMIT 100
                """).query(Row.class).list()) {
            try {
                project(row);
                db.sql("UPDATE energy_event SET projected=TRUE WHERE seq=?").param(row.seq()).update();
                failures = 0;
            } catch (Exception ex) {
                if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
                long delay = 1000L << Math.min(5, failures++);
                resumeAt = System.currentTimeMillis() + delay;
                log.warn("Projection {} pending after {}. Retry in {} ms", row.seq(), ex.getClass().getSimpleName(), delay);
                return;
            }
        }
    }

    private void project(Row row) throws Exception {
        Event e = JSON.readValue(row.payload(), Event.class);
        Reading r = e.reading();
        Instant at = Instant.parse(r.measuredAt());
        // Replay uses the exact same measurement, tag set and timestamp.
        Point point = Point.measurement("telemetry_v1").addTag("home", e.householdId().toString())
                .addTag("deviceKey", r.deviceKey().toString()).time(at, WritePrecision.MS)
                .addField("reading", row.payload()).addField("quality", row.quality())
                .addField("deltaMicroWh", row.deltaWh().movePointRight(6).longValueExact())
                .addField("powerW", r.powerW().doubleValue()).addField("energyWhTotal", r.energyWhTotal().doubleValue());
        influx.getWriteApiBlocking().writePoint(bucket, influxOrg, point);
        if ("LATE".equals(row.quality())) return;
        LocalDate today = at.atZone(IST).toLocalDate();
        LocalDate cycle = cycleStart(today, e.billingCycleDay()==null ? 1 : e.billingCycleDay());
        Map<String,Object> observation = new LinkedHashMap<>();
        observation.put("eventId", r.eventId());
        observation.put("householdId", e.householdId());
        observation.put("deviceId", e.deviceId());
        observation.put("deviceKey", r.deviceKey());
        observation.put("measuredAt", at.toString());
        observation.put("powerW", r.powerW());
        observation.put("day", today.toString());
        observation.put("cycle", cycle.toString());
        observation.put("dayKwh", total(e, today, at, row.seq()));
        observation.put("cycleKwh", total(e, cycle, at, row.seq()));
        kafka.send("energy.observations.v1", e.householdId().toString(), observation).get(8, TimeUnit.SECONDS);
    }

    private BigDecimal total(Event event, LocalDate start, Instant at, long seq) {
        return db.sql("""
                SELECT COALESCE(SUM(IF(whole,delta_wh,NULL)), SUM(delta_wh), 0)
                FROM energy_event WHERE home_id=? AND measured_ms BETWEEN ? AND ? AND seq<=? AND quality<>'LATE'
                """).params(event.householdId().toString(), midnight(start).toEpochMilli(), at.toEpochMilli(), seq)
                .query(BigDecimal.class).single().movePointLeft(3);
    }
}
