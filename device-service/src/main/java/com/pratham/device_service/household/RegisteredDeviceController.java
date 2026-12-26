package com.pratham.device_service.household;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/v1")
public class RegisteredDeviceController {
    enum Category { ENERGY_MONITOR, SMART_PLUG, WHOLE_HOUSE_METER, LIGHT, THERMOSTAT, OTHER }
    enum Capability { ENERGY_MONITORING, SWITCHING }
    record Registration(String name, UUID roomId, Category type, Set<Capability> capabilities,
                        String manufacturer, String model, String firmwareVersion,
                        BigDecimal ratedVoltageV, BigDecimal ratedCurrentA, BigDecimal ratedPowerW) {}
    record Changes(String name, UUID roomId, Boolean unassignRoom, String firmwareVersion) {}
    record Device(long id, String deviceKey, String householdId, String roomId, String name,
                  String type, List<String> capabilities, String manufacturer, String model,
                  String firmwareVersion, BigDecimal ratedVoltageV, BigDecimal ratedCurrentA,
                  BigDecimal ratedPowerW, boolean active, String status, Instant lastSeenAt, Boolean brokerOnline) {}
    record Status(boolean active, String status, Instant lastSeenAt, Boolean brokerOnline) {}

    private final JdbcClient db;
    private final HouseholdAccess access;
    private final long staleSeconds;
    @Value("${mqtt.registry-client-id:}")
    private String mqttClientId;
    private static final String SELECT = """
            SELECT d.*, (SELECT GROUP_CONCAT(c.capability ORDER BY c.capability)
                FROM device_capability c WHERE c.device_id=d.id) AS capabilities
            FROM registered_device d
            """;

    public RegisteredDeviceController(JdbcClient db, HouseholdAccess access,
                                      @Value("${device.stale-seconds:90}") long staleSeconds) {
        this.db = db;
        this.access = access;
        this.staleSeconds = staleSeconds;
    }

    static String status(boolean active, Instant seen, Instant now, long timeout) {
        if (!active) return "OFFLINE";
        if (seen == null) return "UNKNOWN";
        return seen.plusSeconds(timeout).isAfter(now) ? "ONLINE" : "OFFLINE";
    }

    private Device map(java.sql.ResultSet row, int index) throws java.sql.SQLException {
        var time = row.getTimestamp("last_seen_at");
        Instant seen = time == null ? null : time.toInstant();
        boolean active = row.getBoolean("active");
        Boolean online = row.getObject("broker_online", Boolean.class);
        return new Device(row.getLong("id"), row.getString("device_key"), row.getString("household_id"),
                row.getString("room_id"), row.getString("name"), row.getString("device_type"),
                Arrays.asList(row.getString("capabilities").split(",")), row.getString("manufacturer"),
                row.getString("model"), row.getString("firmware_version"), row.getBigDecimal("rated_voltage_v"),
                row.getBigDecimal("rated_current_a"), row.getBigDecimal("rated_power_w"),
                active, status(active && !Boolean.FALSE.equals(online), seen, Instant.now(), staleSeconds), seen, online);
    }

    private Device lookup(long id) {
        return db.sql(SELECT + " WHERE d.id=?").param(id).query(this::map).optional()
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
    }

    private Device authorize(Jwt jwt, long id, boolean write) {
        Device device = lookup(id);
        access.check(jwt, device.householdId(), write);
        return device;
    }

    private String metadata(String value, int max) {
        if (value != null && (value.isBlank() || value.length() > max)) throw new ResponseStatusException(BAD_REQUEST);
        return value;
    }

    private BigDecimal rating(BigDecimal value) {
        if (value != null && (value.signum() <= 0 || value.scale() > 3 || value.precision() - value.scale() > 9)) {
            throw new ResponseStatusException(BAD_REQUEST);
        }
        return value;
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    @ResponseStatus(CONFLICT)
    void invalidAssignment() {}

    @PostMapping("/households/{home}/devices")
    @ResponseStatus(CREATED)
    @Transactional
    public Device register(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID home, @RequestBody Registration r) {
        access.check(jwt, home.toString(), true);
        if (r.type() == null || r.capabilities() == null || r.capabilities().stream().anyMatch(java.util.Objects::isNull)
                || !r.capabilities().contains(Capability.ENERGY_MONITORING)) {
            throw new ResponseStatusException(BAD_REQUEST);
        }
        String key = UUID.randomUUID().toString();
        db.sql("""
                INSERT INTO registered_device(device_key, household_id, room_id, name, device_type, manufacturer,
                    model, firmware_version, rated_voltage_v, rated_current_a, rated_power_w)
                VALUES (?,?,?,?,?,?,?,?,?,?,?)
                """).params(key, home.toString(), r.roomId() == null ? null : r.roomId().toString(),
                RoomController.name(r.name()), r.type().name(), metadata(r.manufacturer(), 100), metadata(r.model(), 100),
                metadata(r.firmwareVersion(), 128), rating(r.ratedVoltageV()), rating(r.ratedCurrentA()), rating(r.ratedPowerW()))
                .update();
        long id = db.sql("SELECT id FROM registered_device WHERE device_key=?").param(key).query(Long.class).single();
        for (Capability capability : r.capabilities()) {
            db.sql("INSERT INTO device_capability(device_id, capability) VALUES (?,?)").params(id, capability.name()).update();
        }
        return lookup(id);
    }

    @GetMapping("/households/{home}/devices")
    public List<Device> list(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID home,
                             @RequestParam(required = false) UUID roomId) {
        access.check(jwt, home.toString(), false);
        String room = roomId == null ? null : roomId.toString();
        return db.sql(SELECT + " WHERE d.household_id=? AND d.active AND (? IS NULL OR d.room_id=?) ORDER BY d.id")
                .params(home.toString(), room, room).query(this::map).list();
    }

    record Target(Device device, Integer billingCycleDay) {}

    @GetMapping("/devices/telemetry-target/{key}")
    public Target resolve(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID key) {
        Device device = db.sql(SELECT + " WHERE d.device_key=? AND d.active").param(key.toString())
                .query(this::map).optional().orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
        // Only the configured Keycloak service client may resolve with read-only membership.
        boolean subscriber = !mqttClientId.isBlank() && mqttClientId.equals(jwt.getClaimAsString("azp"));
        var membership = access.check(jwt, device.householdId(), !subscriber);
        return new Target(device, membership.billingCycleDay());
    }

    @GetMapping("/devices/{id}")
    public Device get(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
        return authorize(jwt, id, false);
    }

    @GetMapping("/devices/{id}/status")
    public Status availability(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
        Device d = authorize(jwt, id, false);
        return new Status(d.active(), d.status(), d.lastSeenAt(), d.brokerOnline());
    }

    @PatchMapping("/devices/{id}")
    @Transactional
    public Device change(@AuthenticationPrincipal Jwt jwt, @PathVariable long id, @RequestBody Changes input) {
        authorize(jwt, id, true);
        if (input.roomId() != null && Boolean.TRUE.equals(input.unassignRoom())) throw new ResponseStatusException(BAD_REQUEST);
        int updated = db.sql("""
                UPDATE registered_device SET name=COALESCE(?, name),
                room_id=IF(?, NULL, COALESCE(?, room_id)), firmware_version=COALESCE(?, firmware_version)
                WHERE id=? AND active
                """).params(input.name() == null ? null : RoomController.name(input.name()), Boolean.TRUE.equals(input.unassignRoom()),
                input.roomId() == null ? null : input.roomId().toString(), metadata(input.firmwareVersion(), 128), id).update();
        if (updated == 0) throw new ResponseStatusException(CONFLICT);
        return lookup(id);
    }

    @DeleteMapping("/devices/{id}")
    @ResponseStatus(NO_CONTENT)
    public void deactivate(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
        authorize(jwt, id, true);
        db.sql("UPDATE registered_device SET active=FALSE, room_id=NULL WHERE id=?").param(id).update();
    }
}
