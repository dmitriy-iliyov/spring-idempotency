package io.github.idempotency.simulator;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.validation.ValidationAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SimulatorPropertiesIntegrationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ValidationAutoConfiguration.class))
            .withUserConfiguration(PropertiesOnly.class);

    @Test
    @DisplayName("IT context when no properties are set should use their default values")
    void context_whenNoPropertiesAreSet_shouldUseDefaultValues() {
        runner.run(context -> {
            // then
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(SimulatorProperties.class)).isEqualTo(new SimulatorProperties(
                    "http://localhost:8080",
                    List.of("local.user@example.com", "second.user@example.com", "third.user@example.com"),
                    0.3,
                    SimulatorProperties.Scenario.LOST_ANSWER,
                    5
            ));
        });
    }

    @Test
    @DisplayName("IT context when properties are set should bind each from its key")
    void context_whenPropertiesAreSet_shouldBindEachFromItsKey() {
        runner.withPropertyValues(
                "simulator.base-url=http://ride-service:8080",
                "simulator.riders=one@example.com,two@example.com",
                "simulator.failure-rate=0.5",
                "simulator.scenario=concurrent-duplicates",
                "simulator.duplicates=3"
        ).run(context -> {
            // then
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(SimulatorProperties.class)).isEqualTo(new SimulatorProperties(
                    "http://ride-service:8080",
                    List.of("one@example.com", "two@example.com"),
                    0.5,
                    SimulatorProperties.Scenario.CONCURRENT_DUPLICATES,
                    3
            ));
        });
    }

    @Test
    @DisplayName("IT context when the base url is blank should fail to start naming the property")
    void context_whenBaseUrlIsBlank_shouldFailToStartNamingProperty() {
        runner.withPropertyValues("simulator.base-url= ").run(context -> {
            // then
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("baseUrl");
        });
    }

    @Test
    @DisplayName("IT context when the failure rate exceeds one should fail to start naming the property")
    void context_whenFailureRateExceedsOne_shouldFailToStartNamingProperty() {
        runner.withPropertyValues("simulator.failure-rate=1.5").run(context -> {
            // then
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure())
                    .rootCause()
                    .hasMessageContaining("failureRate");
        });
    }

    @Test
    @DisplayName("IT context when duplicates is less than two should fail to start naming the property")
    void context_whenDuplicatesIsLessThanTwo_shouldFailToStartNamingProperty() {
        runner.withPropertyValues("simulator.duplicates=1").run(context -> {
            // then
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure())
                    .rootCause()
                    .hasMessageContaining("duplicates");
        });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(SimulatorProperties.class)
    static class PropertiesOnly {
    }
}
