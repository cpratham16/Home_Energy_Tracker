package com.pratham.ingestion_service.energy;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.client.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
class TelemetryPipeline {
    record Reading(Integer schemaVersion, UUID eventId, UUID deviceKey, String measuredAt, BigDecimal powerW,
                   BigDecimal energyWhTotal, BigDecimal voltageV, BigDecimal currentA, BigDecimal frequencyHz,
                   BigDecimal powerFactor, Integer rssiDbm, String firmwareVersion) {}
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Device(long id, UUID deviceKey, UUID householdId, UUID roomId, String type,
                  BigDecimal ratedPowerW, BigDecimal ratedCurrentA, BigDecimal ratedVoltageV) {}
    record Target(Device device, Integer billingCycleDay) {}
    record Event(Reading reading, UUID householdId, long deviceId, UUID roomId, String deviceType,
                 Integer billingCycleDay, String receivedAt, String source) {}

    private final KafkaTemplate<String, Object> kafka;
    private final RestClient devices;
    private final long skew;

    TelemetryPipeline(KafkaTemplate<String, Object> kafka, @Value("${registry.service.url}") String url,
                        @Value("${telemetry.clock-skew-seconds:60}") long skew) {
        this.kafka = kafka;
        this.skew = skew;
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(2000);
        factory.setReadTimeout(5000);
        devices = RestClient.builder().baseUrl(url).requestFactory(factory).build();
    }

    private static boolean invalid(BigDecimal value, BigDecimal max) {
        return value != null && (value.signum() < 0 || value.scale() > 6 || value.precision() - value.scale() > 12
                || (max != null && value.compareTo(max) > 0));
    }

    void publish(String token, Reading r, UUID topicHousehold) {
        Instant now = Instant.now();
        if (!Integer.valueOf(1).equals(r.schemaVersion()) || r.eventId() == null || r.deviceKey() == null
                || r.measuredAt() == null || !r.measuredAt().endsWith("Z") || r.powerW() == null
                || r.energyWhTotal() == null || invalid(r.energyWhTotal(), null) || invalid(r.powerFactor(), BigDecimal.ONE)
                || invalid(r.frequencyHz(), null) || (r.frequencyHz() != null && r.frequencyHz().signum() == 0)
                || (r.firmwareVersion() != null && (r.firmwareVersion().isBlank() || r.firmwareVersion().length() > 128))) {
            throw new ResponseStatusException(BAD_REQUEST);
        }
        try {
            Instant at = Instant.parse(r.measuredAt());
            if (at.isAfter(now.plusSeconds(skew)) || at.isBefore(now.minusSeconds(89L * 86400))
                    || at.getNano() % 1_000_000 != 0) throw new ResponseStatusException(BAD_REQUEST);
        } catch (DateTimeParseException e) {
            throw new ResponseStatusException(BAD_REQUEST);
        }
        Target target = resolve(token, r.deviceKey(), topicHousehold);
        Device d = target.device();
        if (invalid(r.powerW(), d.ratedPowerW()) || invalid(r.currentA(), d.ratedCurrentA())
                || invalid(r.voltageV(), d.ratedVoltageV())) throw new ResponseStatusException(BAD_REQUEST);
        var event = new Event(r, d.householdId(), d.id(), d.roomId(), d.type(), target.billingCycleDay(),
                now.toString(), topicHousehold == null ? "REST_SIMULATOR" : "MQTT_SIMULATOR");
        send("energy.telemetry.v1", r.deviceKey(), event);
    }

    record Availability(UUID householdId, UUID deviceKey, boolean online) {}

    void availability(String token, UUID key, UUID household, boolean online) {
        resolve(token, key, household);
        send("energy.availability.v1", key, new Availability(household, key, online));
    }

    private Target resolve(String token, UUID key, UUID household) {
        Target target;
        try {
            target = devices.get().uri("/api/v1/devices/telemetry-target/{key}", key)
                    .headers(h -> h.setBearerAuth(token)).retrieve().body(Target.class);
        } catch (RestClientResponseException e) {
            throw new ResponseStatusException(e.getStatusCode().is4xxClientError() ? e.getStatusCode() : SERVICE_UNAVAILABLE);
        } catch (RestClientException e) {
            throw new ResponseStatusException(SERVICE_UNAVAILABLE);
        }
        if (target == null || target.device() == null || !key.equals(target.device().deviceKey())) {
            throw new ResponseStatusException(SERVICE_UNAVAILABLE);
        }
        if (household != null && !household.equals(target.device().householdId())) {
            throw new ResponseStatusException(FORBIDDEN);
        }
        return target;
    }

    private void send(String topic, UUID key, Object event) {
        try {
            kafka.send(topic, key.toString(), event).get(6, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(SERVICE_UNAVAILABLE);
        } catch (Exception e) {
            throw new ResponseStatusException(SERVICE_UNAVAILABLE);
        }
    }
}
