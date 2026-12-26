package com.pratham.usage_service.energy;

import java.math.BigDecimal;
import java.time.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static com.pratham.usage_service.energy.EnergyMath.*;

class EnergyTest {
    private Counter reading(long ms, long wh) { return new Counter(ms, BigDecimal.valueOf(wh)); }

    @Test void counters() {
        var first = reading(0,1000);
        var second = reading(1,1010);
        var third = reading(2,1025);
        assertThat(delta(null, first, 5).quality()).isEqualTo("BASELINE");
        assertThat(delta(first, second, 5).wh().add(delta(second, third, 5).wh()).movePointLeft(3))
                .isEqualByComparingTo("0.025");
        assertThat(delta(third, first, 5).quality()).isEqualTo("LATE");
        assertThat(delta(third, reading(3,0), 5)).isEqualTo(new Delta(BigDecimal.ZERO,"RESET"));
        assertThat(delta(third, reading(9,1100), 5).quality()).isEqualTo("GAP");
    }

    @Test void localBoundaries() {
        assertThat(midnight(LocalDate.parse("2026-03-01"))).isEqualTo(Instant.parse("2026-02-28T18:30:00Z"));
        assertThat(cycleStart(LocalDate.parse("2026-03-02"),31)).isEqualTo(LocalDate.parse("2026-02-28"));
        assertThat(cycleStart(LocalDate.parse("2024-02-29"),31)).isEqualTo(LocalDate.parse("2024-02-29"));
    }

    @Test void tariffModesAndCoverage() throws Exception {
        var tariffs = new Tariffs();
        var plan = tariffs.available().getFirst();
        assertThat(Tariffs.quote(plan, BigDecimal.valueOf(250), BigDecimal.valueOf(2),true).totalInr())
                .isEqualByComparingTo("1250");
        assertThat(Tariffs.quote(plan, BigDecimal.valueOf(100), null,false).totalInr()).isEqualByComparingTo("300");
        assertThat(Tariffs.quote(plan, new BigDecimal("300.025"), null,false).totalInr()).isEqualByComparingTo("1300.18");
        var flat = new Tariffs.Plan("test","test","test",true,null,null,Tariffs.Mode.TOTAL_CONSUMPTION_RATE,
                plan.rounding(),plan.fixedPerKw(),plan.bands(),BigDecimal.ONE, BigDecimal.TEN);
        assertThat(Tariffs.quote(flat, BigDecimal.valueOf(250),BigDecimal.valueOf(2), true).totalInr())
                .isEqualByComparingTo("1441");
        assertThat(tariffs.find("UP-LMV1", LocalDate.now(), LocalDate.now().plusDays(1))).isEmpty();
    }
}
