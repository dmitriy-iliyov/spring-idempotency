
package io.github.idempotency.ride.reaper;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class ReaperPropertiesIntegrationTest {

    private final ApplicationContextRunner contextRunner =
            new ApplicationContextRunner()
                    .withUserConfiguration(TestConfiguration.class);

    @EnableConfigurationProperties(ReaperProperties.class)
    static class TestConfiguration {
    }

    @Test
    @DisplayName("Properties should use default values when no custom values are provided")
    void properties_whenNoCustomValuesProvided_shouldUseDefaults() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();

            ReaperProperties properties =
                    context.getBean(ReaperProperties.class);

            assertThat(properties.initialDelay())
                    .isEqualTo(java.time.Duration.ofMinutes(1));
            assertThat(properties.fixedDelay())
                    .isEqualTo(java.time.Duration.ofMinutes(5));
            assertThat(properties.batchSize()).isEqualTo(1000);
        });
    }

    @Test
    @DisplayName("Properties should bind custom values")
    void properties_whenCustomValuesProvided_shouldBindCustomValues() {
        contextRunner
                .withPropertyValues(
                        "rides.reaper.initial-delay=2m",
                        "rides.reaper.fixed-delay=10m",
                        "rides.reaper.batch-size=500"
                )
                .run(context -> {
                    assertThat(context).hasNotFailed();

                    ReaperProperties properties =
                            context.getBean(ReaperProperties.class);

                    assertThat(properties.initialDelay())
                            .isEqualTo(java.time.Duration.ofMinutes(2));
                    assertThat(properties.fixedDelay())
                            .isEqualTo(java.time.Duration.ofMinutes(10));
                    assertThat(properties.batchSize()).isEqualTo(500);
                });
    }

    @Test
    @DisplayName("Context should fail when batch size is zero")
    void properties_whenBatchSizeIsZero_shouldFailValidation() {
        contextRunner
                .withPropertyValues("rides.reaper.batch-size=0")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasStackTraceContaining("rides.reaper.batch-size");
                });
    }
}
