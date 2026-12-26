package com.pratham.usage_service.energy;

import com.influxdb.client.InfluxDBClient;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;
import static com.pratham.usage_service.energy.TelemetryInbox.*;
import static com.pratham.usage_service.energy.EnergyMath.*;

@Service
class EnergyQueries {
    record Sample(Event event, Instant at, BigDecimal wh, String quality) {
        boolean whole() { return "WHOLE_HOUSE_METER".equals(event.deviceType()); }
        UUID key() { return event.reading().deviceKey(); }
    }
    record Report(Instant from, Instant to, String scope, BigDecimal energyKwh, BigDecimal latestPowerW,
                  Instant latestAt, String coverage, long pending, Map<UUID,BigDecimal> deviceKwh,
                  Map<String,BigDecimal> roomKwh) {}
    record Bucket(Instant start, BigDecimal energyKwh, String coverage) {}
    private final InfluxDBClient influx;
    private final JdbcClient db;
    private final String org;
    private final String bucket;
    private final long gapMs;

    EnergyQueries(InfluxDBClient influx, JdbcClient db, @Value("${influx.org}") String org,
                  @Value("${influx.bucket}") String bucket, @Value("${energy.max-gap-ms:900000}") long gapMs) {
        this.influx = influx;
        this.db = db;
        this.org = org;
        this.bucket = bucket;
        this.gapMs = gapMs;
    }

    List<Sample> fetch(UUID home, UUID key, Instant from, Instant to) {
        if (!from.isBefore(to) || Duration.between(from,to).compareTo(Duration.ofDays(90))>0
                || from.isBefore(Instant.EPOCH) || to.isAfter(Instant.now().plus(Duration.ofDays(92)))) {
            throw new ResponseStatusException(BAD_REQUEST);
        }
        String query = """
                from(bucket: "%s")
                  |> range(start: %s, stop: %s)
                  |> filter(fn: (r) => r._measurement == "telemetry_v1" and r.home == "%s"%s)
                  |> filter(fn: (r) => r._field == "reading" or r._field == "deltaMicroWh" or r._field == "quality")
                  |> pivot(rowKey: ["_time"], columnKey: ["_field"], valueColumn: "_value")
                  |> group()
                  |> limit(n: 100001)
                """.formatted(bucket, from, to, home, key==null ? "" : " and r.deviceKey == \"" + key + "\"");
        List<Sample> samples = new ArrayList<>();
        try {
            for (var table : influx.getQueryApi().query(query, org)) {
                for (var row : table.getRecords()) {
                    Event e = JSON.readValue((String)row.getValueByKey("reading"), Event.class);
                    var delta = ((Number)row.getValueByKey("deltaMicroWh")).longValue();
                    samples.add(new Sample(e, row.getTime(), BigDecimal.valueOf(delta, 6), (String)row.getValueByKey("quality")));
                }
            }
        } catch (RuntimeException e) {
            throw new ResponseStatusException(SERVICE_UNAVAILABLE, "Time-series storage unavailable", e);
        }
        if (samples.size()>100000) throw new ResponseStatusException(PAYLOAD_TOO_LARGE, "Choose a shorter interval");
        samples.sort(Comparator.comparing(Sample::at));
        return samples;
    }

    private static BigDecimal kwh(List<Sample> samples) {
        return samples.stream().map(Sample::wh).reduce(BigDecimal.ZERO, BigDecimal::add).movePointLeft(3);
    }

    private String coverage(List<Sample> values, Instant start, Instant stop) {
        if (values.isEmpty()) return "MISSING";
        for (var group : values.stream().collect(Collectors.groupingBy(Sample::key)).values()) {
            if (group.getFirst().at().isAfter(start.plusMillis(gapMs))
                    || group.getLast().at().isBefore(stop.minusMillis(gapMs))) return "PARTIAL";
            for (Sample s : group) {
                if (!s.quality().equals("OK") && !(s.quality().equals("BASELINE") && start.equals(s.at()))) return "PARTIAL";
            }
        }
        return "COMPLETE";
    }

    private static List<Sample> source(List<Sample> values) {
        var main = values.stream().filter(Sample::whole).toList();
        if (main.stream().map(Sample::key).distinct().count()>1) {
            throw new ResponseStatusException(CONFLICT, "Overlapping whole-house sources");
        }
        return main.isEmpty() ? values : main;
    }

    Report summary(UUID home, UUID key, Instant from, Instant to) {
        var all = fetch(home, key, from, to);
        var values = source(all);
        String scope = key!=null ? "DEVICE" : values.stream().anyMatch(Sample::whole) ? "WHOLE_HOUSE" : "TRACKED_DEVICES";
        var latest = new HashMap<UUID, Sample>();
        for (var sample : values) if (!sample.quality().equals("LATE")) latest.put(sample.key(), sample);
        Instant last = latest.values().stream().map(Sample::at).max(Instant::compareTo).orElse(null);
        BigDecimal power = last==null ? null : latest.values().stream()
                .filter(s -> !s.at().isBefore(last.minusMillis(gapMs)))
                .map(s -> s.event().reading().powerW()).reduce(BigDecimal.ZERO, BigDecimal::add);
        Map<UUID,BigDecimal> devices = new TreeMap<>();
        Map<String,BigDecimal> rooms = new TreeMap<>();
        for (Sample s : all) {
            devices.merge(s.key(), s.wh().movePointLeft(3), BigDecimal::add);
            if (!s.whole()) rooms.merge(Objects.toString(s.event().roomId(), "UNASSIGNED"),
                    s.wh().movePointLeft(3), BigDecimal::add);
        }
        long pending = db.sql("""
                SELECT COUNT(*) FROM energy_event WHERE home_id=? AND projected=FALSE
                AND measured_ms>=? AND measured_ms<?
                """).params(home.toString(), from.toEpochMilli(), to.toEpochMilli()).query(Long.class).single();
        String state = pending>0 ? "PENDING" : coverage(values, from, to);
        return new Report(from, to, scope, values.isEmpty()?null:kwh(values), power, last, state, pending, devices, rooms);
    }

    List<Bucket> series(UUID home, Instant from, Instant to, String interval) {
        var readings = source(fetch(home, null, from, to));
        List<Bucket> result = new ArrayList<>();
        int index = 0;
        for (Instant start = from; start.isBefore(to); ) {
            var local = start.atZone(IST);
            Instant next = switch (interval) {
                case "hour" -> local.withMinute(0).withSecond(0).withNano(0).plusHours(1).toInstant();
                case "day" -> midnight(local.toLocalDate().plusDays(1));
                case "month" -> midnight(local.toLocalDate().withDayOfMonth(1).plusMonths(1));
                default -> throw new ResponseStatusException(BAD_REQUEST);
            };
            if (next.isAfter(to)) next = to;
            int begin = index;
            while (index<readings.size() && readings.get(index).at().isBefore(next)) index++;
            var slice = readings.subList(begin,index);
            result.add(new Bucket(start, slice.isEmpty()?null:kwh(slice), coverage(slice,start,next)));
            start = next;
        }
        return result;
    }
}
