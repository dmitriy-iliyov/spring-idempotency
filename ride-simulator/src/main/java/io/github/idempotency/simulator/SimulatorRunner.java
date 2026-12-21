package io.github.idempotency.simulator;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Objects;
import java.util.random.RandomGenerator;

/**
 * Plays the configured simulator scenario in a loop, with a pause of up to two seconds between runs, until the
 * process is stopped. {@code simulator.run=false} leaves the application started and idle.
 */
@Component
@ConditionalOnProperty(name = "simulator.run", havingValue = "true", matchIfMissing = true)
public class SimulatorRunner implements CommandLineRunner {

    private final RideSimulator simulator;
    private final DuplicateBurst duplicateBurst;
    private final ChangedBodyScenario changedBodyScenario;
    private final SimulatorProperties properties;
    private final RandomGenerator random = RandomGenerator.getDefault();

    @Autowired
    public SimulatorRunner(RideSimulator simulator,
                           DuplicateBurst duplicateBurst,
                           ChangedBodyScenario changedBodyScenario,
                           SimulatorProperties properties) {
        this.simulator = Objects.requireNonNull(simulator, "simulator cannot be null");
        this.duplicateBurst = Objects.requireNonNull(duplicateBurst, "duplicateBurst cannot be null");
        this.changedBodyScenario = Objects.requireNonNull(changedBodyScenario, "changedBodyScenario cannot be null");
        this.properties = Objects.requireNonNull(properties, "properties cannot be null");
    }

    @Override
    public void run(String... args) throws InterruptedException {
        while (!Thread.currentThread().isInterrupted()) {
            if (properties.scenario() == SimulatorProperties.Scenario.CONCURRENT_DUPLICATES) {
                duplicateBurst.burstOnce();
            } else if (properties.scenario() == SimulatorProperties.Scenario.CHANGED_BODY) {
                changedBodyScenario.runOnce();
            } else {
                simulator.bookOnce();
            }
            Thread.sleep(Duration.ofMillis(random.nextLong(2000)));
        }
    }
}
