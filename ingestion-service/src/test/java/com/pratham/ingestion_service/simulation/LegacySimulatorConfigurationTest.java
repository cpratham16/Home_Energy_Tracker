package com.pratham.ingestion_service.simulation;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class LegacySimulatorConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(ContinuousDataSimulator.class, ParallelDataSimulator.class)
            .withPropertyValues(
                    "simulation.endpoint=http://localhost:8082/api/v1/ingestion",
                    "simulation.requests-per-interval=1",
                    "simulation.interval-ms=60000",
                    "simulation.parallel-threads=1");

    @Test
    void simulatorsAreDisabledByDefault() {
        contextRunner.run(context -> {
            assertThat(context).doesNotHaveBean(ContinuousDataSimulator.class);
            assertThat(context).doesNotHaveBean(ParallelDataSimulator.class);
        });
    }

    @Test
    void simulatorsCanBeEnabledExplicitly() {
        contextRunner.withPropertyValues("simulation.enabled=true").run(context -> {
            assertThat(context).hasSingleBean(ContinuousDataSimulator.class);
            assertThat(context).hasSingleBean(ParallelDataSimulator.class);
        });
    }
}
