package com.pratham.usage_service.energy;

import java.math.BigDecimal;
import java.time.*;
import static java.math.BigDecimal.ZERO;

final class EnergyMath {
    static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    record Counter(long measuredMs, BigDecimal counterWh) {}
    record Delta(BigDecimal wh, String quality) {}

    static Delta delta(Counter previous, Counter next, long gapMs) {
        if (previous == null) return new Delta(ZERO, "BASELINE");
        long elapsed = next.measuredMs - previous.measuredMs;
        if (elapsed <= 0) return new Delta(ZERO, "LATE");
        BigDecimal diff = next.counterWh.subtract(previous.counterWh);
        if (diff.signum() < 0) return new Delta(ZERO, "RESET");
        return new Delta(diff, elapsed > gapMs ? "GAP" : "OK");
    }

    static LocalDate cycleStart(LocalDate day, int anchor) {
        YearMonth month = YearMonth.from(day);
        if (day.getDayOfMonth() < Math.min(anchor, month.lengthOfMonth())) month = month.minusMonths(1);
        return month.atDay(Math.min(anchor, month.lengthOfMonth()));
    }

    static Instant midnight(LocalDate day) { return day.atStartOfDay(IST).toInstant(); }
}
