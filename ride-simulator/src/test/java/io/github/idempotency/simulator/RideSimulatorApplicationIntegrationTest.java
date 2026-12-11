package io.github.idempotency.simulator;

import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.TestConstructor;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = "simulator.run=false")
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class RideSimulatorApplicationIntegrationTest {

    private final ApplicationContext context;

    RideSimulatorApplicationIntegrationTest(ApplicationContext context) {
        this.context = context;
    }

    @Test
    @DisplayName("IT context when started with the defaults should wire the simulator against a local ride-service")
    void context_whenStartedWithDefaults_shouldWireSimulatorAgainstLocalRideService() {
        // then
        assertThat(context.getBean(RideSimulator.class)).isNotNull();
        assertThat(context.getBean(DuplicateBurst.class)).isNotNull();
        assertThat(context.getBean(SimulatorProperties.class)).isEqualTo(new SimulatorProperties(
                "http://localhost:8080",
                List.of("local.user@example.com", "second.user@example.com", "third.user@example.com"),
                0.3,
                SimulatorProperties.Scenario.LOST_ANSWER,
                5
        ));
        assertThat(context.getBeansOfType(SimulatorRunner.class)).isEmpty();
    }
    @Test
    @ExtendWith(OutputCaptureExtension.class)
    @DisplayName("IT context when closed should log the simulator summary")
    void context_whenClosed_shouldLogSimulatorSummary(CapturedOutput output) {
        // given
        ConfigurableApplicationContext closed = SpringApplication.run(
                RideSimulatorApplication.class,
                "--simulator.run=false"
        );
        try {
            SimulatorStats stats = closed.getBean(SimulatorStats.class);
            stats.recordBooking();
            stats.recordFirstAnswerLost();
            stats.recordAttempt();
            stats.recordAttempt();
            stats.recordDefinitiveAnswer(201);

            // when
            closed.close();
        } finally {
            closed.close();
        }

        // then
        assertThat(output.getOut()).contains("Simulated 1 bookings, 1 lost their first answer, 2 attempts: "
                + "201 x 1, no definitive answer x 0");
    }
}
