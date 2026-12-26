package com.pratham.usage_service.energy;

import java.time.*;
import java.util.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;
import static com.pratham.usage_service.energy.EnergyMath.*;

@RestController
@RequestMapping("/api/v1")
class EnergyController {
    private final Access access;
    private final EnergyQueries queries;
    private final Tariffs tariffs;

    EnergyController(Access access, EnergyQueries queries, Tariffs tariffs) {
        this.access = access;
        this.queries = queries;
        this.tariffs = tariffs;
    }

    @GetMapping("/households/{id}/energy/summary")
    EnergyQueries.Report summary(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                 @RequestParam Instant from, @RequestParam Instant to) {
        access.home(jwt, id, false);
        return queries.summary(id, null, from, to);
    }

    @GetMapping("/devices/{id}/energy/summary")
    EnergyQueries.Report device(@AuthenticationPrincipal Jwt jwt, @PathVariable long id,
                                @RequestParam Instant from, @RequestParam Instant to) {
        var device = access.device(jwt, id);
        return queries.summary(device.householdId(), device.deviceKey(), from, to);
    }

    @GetMapping("/households/{id}/energy/series")
    List<EnergyQueries.Bucket> series(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                     @RequestParam Instant from, @RequestParam Instant to,
                                     @RequestParam(defaultValue="hour") String interval) {
        access.home(jwt, id, false);
        return queries.series(id, from, to, interval);
    }

    @GetMapping("/tariffs/available")
    List<Tariffs.Plan> available() { return tariffs.available(); }

    record Estimate(String scope, String disclaimer, String profile, String version, String source,
                    String discomCode, String consumerCategory, EnergyQueries.Report usage, Tariffs.Charges charges) {}

    @GetMapping("/households/{id}/bill-estimate")
    Estimate estimate(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                      @RequestParam LocalDate periodStart, @RequestParam LocalDate periodEnd) {
        var home = access.home(jwt, id, false);
        if (!periodStart.isBefore(periodEnd)) throw new ResponseStatusException(BAD_REQUEST);
        var plan = tariffs.find(home.tariffProfile(), periodStart, periodEnd)
                .orElseThrow(() -> new ResponseStatusException(CONFLICT, "Missing or unverified tariff"));
        var report = queries.summary(id, null, midnight(periodStart), midnight(periodEnd));
        if (report.energyKwh()==null || report.pending()>0) throw new ResponseStatusException(CONFLICT, "Insufficient data");
        boolean whole = "WHOLE_HOUSE".equals(report.scope());
        if (whole) {
            Integer day = home.billingCycleDay();
            if (day==null || home.sanctionedLoadKw()==null || !report.coverage().equals("COMPLETE")
                    || !cycleStart(periodStart,day).equals(periodStart)
                    || !cycleStart(periodEnd,day).equals(periodEnd)
                    || !YearMonth.from(periodStart).plusMonths(1).equals(YearMonth.from(periodEnd))) {
                throw new ResponseStatusException(CONFLICT, "A complete configured billing cycle is required");
            }
        }
        return new Estimate(whole ? "WHOLE_HOUSE_ESTIMATE" : "TRACKED_DEVICE_COST", "ESTIMATE_NOT_UTILITY_BILL",
                plan.id(), plan.version(), plan.source(), home.discomCode(), home.consumerCategory(), report,
                Tariffs.quote(plan, report.energyKwh(), home.sanctionedLoadKw(), whole));
    }
}
