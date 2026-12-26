package com.pratham.alert_service.energy;

import java.math.BigDecimal;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/v1")
class RuleController {
    record Rule(long id, String homeId, Long deviceId, String metric, String periodType,
                BigDecimal thresholdValue, int cooldownSeconds, boolean enabled, boolean breached,
                Long lastTriggerMs, String periodKey) {}
    record Create(Long deviceId, String metric, String periodType, BigDecimal threshold, Integer cooldownSeconds) {}
    record Edit(Boolean enabled, Integer cooldownSeconds, BigDecimal threshold) {}
    record History(long id, long ruleId, Long deviceId, String metric, String periodType, String measuredAt,
                   BigDecimal observed, BigDecimal thresholdValue, String delivery) {}

    private final Access access;
    private final JdbcClient db;

    RuleController(Access access, JdbcClient db) {
        this.access = access;
        this.db = db;
    }

    private Rule rule(long id) {
        return db.sql("SELECT * FROM energy_rule WHERE id=?").param(id).query(Rule.class).optional()
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
    }

    private void validate(BigDecimal threshold, int seconds) {
        if (threshold == null || threshold.signum()<=0 || threshold.scale()>6
                || threshold.precision()-threshold.scale()>14 || seconds<0 || seconds>2678400) {
            throw new ResponseStatusException(BAD_REQUEST);
        }
    }

    @PostMapping("/households/{id}/alert-rules")
    @ResponseStatus(CREATED)
    Rule create(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @RequestBody Create input) {
        var home = access.home(jwt, id, true);
        int cooldown = input.cooldownSeconds()==null ? 300 : input.cooldownSeconds();
        validate(input.threshold(), cooldown);
        String period = input.periodType();
        if ("POWER_W".equals(input.metric())) {
            if (input.deviceId()==null || (period!=null && !"INSTANT".equals(period))) {
                throw new ResponseStatusException(BAD_REQUEST);
            }
            var d = access.device(jwt, input.deviceId());
            if (!id.equals(d.householdId()) || !d.active()) throw new ResponseStatusException(NOT_FOUND);
            period = "INSTANT";
        } else if (!"ENERGY_KWH".equals(input.metric()) || input.deviceId()!=null
                || !("DAILY".equals(period) || ("BILLING_CYCLE".equals(period) && home.billingCycleDay()!=null))) {
            throw new ResponseStatusException(BAD_REQUEST);
        }
        var key = new GeneratedKeyHolder();
        db.sql("""
                INSERT INTO energy_rule(home_id,device_id,metric,period_type,threshold_value,cooldown_seconds)
                VALUES (?,?,?,?,?,?)
                """).params(id.toString(), input.deviceId(),input.metric(),period,input.threshold(),cooldown)
                .update(key);
        return rule(Objects.requireNonNull(key.getKey()).longValue());
    }

    @GetMapping("/households/{id}/alert-rules")
    List<Rule> list(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        access.home(jwt,id,false);
        return db.sql("SELECT * FROM energy_rule WHERE home_id=? ORDER BY id")
                .param(id.toString()).query(Rule.class).list();
    }

    @PatchMapping("/alert-rules/{id}")
    Rule patch(@AuthenticationPrincipal Jwt jwt, @PathVariable long id, @RequestBody Edit input) {
        var current = rule(id);
        access.home(jwt, UUID.fromString(current.homeId()), true);
        validate(input.threshold()==null ? current.thresholdValue() : input.threshold(),
                input.cooldownSeconds()==null ? current.cooldownSeconds() : input.cooldownSeconds());
        db.sql("""
                UPDATE energy_rule SET enabled=COALESCE(?,enabled), cooldown_seconds=COALESCE(?,cooldown_seconds),
                threshold_value=COALESCE(?,threshold_value), breached=IF(enabled,breached,FALSE) WHERE id=?
                """).params(input.enabled(), input.cooldownSeconds(), input.threshold(),id).update();
        return rule(id);
    }

    @GetMapping("/households/{id}/alerts")
    List<History> history(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                          @RequestParam(defaultValue="50") int limit, @RequestParam(defaultValue="0") int offset) {
        access.home(jwt,id,false);
        if (limit<1 || limit>200 || offset<0) throw new ResponseStatusException(BAD_REQUEST);
        return db.sql("""
                SELECT a.id,a.rule_id,r.device_id,r.metric,r.period_type,a.measured_at,a.observed,a.threshold_value,a.delivery
                FROM energy_alert a JOIN energy_rule r ON r.id=a.rule_id
                WHERE r.home_id=? ORDER BY a.id DESC LIMIT ? OFFSET ?
                """).params(id.toString(),limit,offset).query(History.class).list();
    }
}
