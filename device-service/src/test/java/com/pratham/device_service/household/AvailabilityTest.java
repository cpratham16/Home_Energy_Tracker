package com.pratham.device_service.household;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static com.pratham.device_service.household.RegisteredDeviceController.status;

class AvailabilityTest {
    @Test
    void statusDependsOnFreshnessAndDeactivation() {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        assertThat(status(true, null, now, 90)).isEqualTo("UNKNOWN");
        assertThat(status(true, now.minusSeconds(89), now, 90)).isEqualTo("ONLINE");
        assertThat(status(true, now.minusSeconds(90), now, 90)).isEqualTo("OFFLINE");
        assertThat(status(false, now, now, 90)).isEqualTo("OFFLINE");
    }
}
