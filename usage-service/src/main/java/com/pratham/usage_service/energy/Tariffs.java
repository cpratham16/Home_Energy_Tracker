package com.pratham.usage_service.energy;

import java.io.IOException;
import java.math.*;
import java.time.LocalDate;
import java.util.*;
import org.springframework.stereotype.Component;
import static java.math.BigDecimal.ZERO;

@Component
class Tariffs {
    enum Mode { PROGRESSIVE_BLOCKS, TOTAL_CONSUMPTION_RATE }
    record Band(BigDecimal through, BigDecimal rate) {}
    record Plan(String id, String version, String source, boolean active, LocalDate validFrom, LocalDate validUntil,
                Mode mode, RoundingMode rounding, BigDecimal fixedPerKw, List<Band> bands,
                BigDecimal adjustment, BigDecimal rebate) {}
    record Charges(BigDecimal energyInr, BigDecimal fixedInr, BigDecimal adjustmentInr,
                   BigDecimal rebateInr, BigDecimal totalInr) {}

    private final List<Plan> plans;
    Tariffs() throws IOException {
        try (var input = getClass().getResourceAsStream("/tariffs.json")) {
            plans = List.of(TelemetryInbox.JSON.readValue(input, Plan[].class));
        }
    }

    List<Plan> available() { return plans.stream().filter(Plan::active).toList(); }

    Optional<Plan> find(String id, LocalDate start, LocalDate endExclusive) {
        return available().stream().filter(p -> p.id().equals(id) && !start.isBefore(p.validFrom())
                && !endExclusive.isAfter(p.validUntil())).findFirst();
    }

    static Charges quote(Plan plan, BigDecimal kwh, BigDecimal load, boolean wholeCycle) {
        if (!plan.active() || kwh.signum()<0) throw new IllegalArgumentException();
        BigDecimal energy = ZERO;
        BigDecimal lower = ZERO;
        for (Band band : plan.bands()) {
            BigDecimal upper = band.through()==null ? kwh : kwh.min(band.through());
            if (plan.mode()==Mode.PROGRESSIVE_BLOCKS) {
                energy = energy.add(upper.subtract(lower).multiply(band.rate()));
            } else if (upper.compareTo(kwh)==0) {
                energy = kwh.multiply(band.rate());
            }
            if (upper.compareTo(kwh)==0) break;
            lower = upper;
        }
        energy = energy.setScale(2, plan.rounding());
        BigDecimal fixed = wholeCycle ? load.multiply(plan.fixedPerKw()).setScale(2, plan.rounding()) : ZERO;
        BigDecimal extra = wholeCycle ? plan.adjustment().setScale(2, plan.rounding()) : ZERO;
        BigDecimal rebate = wholeCycle ? plan.rebate().setScale(2, plan.rounding()) : ZERO;
        return new Charges(energy, fixed, extra, rebate, energy.add(fixed).add(extra).subtract(rebate));
    }
}
