package com.pratham.alert_service.energy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
import com.pratham.alert_service.energy.RuleController.Rule;

@Component
class RuleEvaluator {
    record Observation(UUID eventId, UUID householdId, long deviceId, UUID deviceKey, String measuredAt,
                       BigDecimal powerW, String day, String cycle, BigDecimal dayKwh, BigDecimal cycleKwh) {}
    private final JdbcClient db;
    private final JsonMapper json = JsonMapper.builder().build();

    RuleEvaluator(JdbcClient db) { this.db = db; }

    @Transactional
    @KafkaListener(topics="energy.observations.v1", groupId="rule-evaluator-v1",
            properties="value.deserializer=org.apache.kafka.common.serialization.StringDeserializer")
    public void evaluate(String payload) {
        var o = json.readValue(payload, Observation.class);
        long when = Instant.parse(o.measuredAt()).toEpochMilli();
        if (db.sql("INSERT IGNORE INTO evaluated_event(event_id) VALUES (?)").param(o.eventId().toString()).update()==0) return;
        var rules = db.sql("""
                SELECT * FROM energy_rule WHERE home_id=? AND enabled
                AND (device_id IS NULL OR device_id=?) FOR UPDATE
                """).params(o.householdId().toString(),o.deviceId()).query(Rule.class).list();
        for (Rule rule : rules) {
            boolean power = "POWER_W".equals(rule.metric());
            boolean daily = "DAILY".equals(rule.periodType());
            BigDecimal value = power ? o.powerW() : daily ? o.dayKwh() : o.cycleKwh();
            String window = power ? "INSTANT" : daily ? o.day() : o.cycle();
            if (rule.periodKey()!=null && window.compareTo(rule.periodKey())<0) continue;
            boolean breached = value.compareTo(rule.thresholdValue())>0;
            boolean newWindow = !window.equals(rule.periodKey());
            boolean cooled = rule.lastTriggerMs()==null || when-rule.lastTriggerMs() >= rule.cooldownSeconds()*1000L;
            boolean trigger = breached && (newWindow || (!rule.breached() && cooled));
            if (trigger) {
                db.sql("""
                        INSERT INTO energy_alert(rule_id,event_id,observed,threshold_value,measured_at)
                        VALUES (?,?,?,?,?)
                        """).params(rule.id(),o.eventId().toString(),value,rule.thresholdValue(),o.measuredAt()).update();
            }
            db.sql("UPDATE energy_rule SET breached=?,period_key=?,last_trigger_ms=COALESCE(?,last_trigger_ms) WHERE id=?")
                    .params(breached,window,trigger ? when : null,rule.id()).update();
        }
    }
}
