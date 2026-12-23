package io.github.idempotency.ride.config;

import io.github.dmitriyiliyov.idempify.core.config.FingerprintConfig;
import io.github.dmitriyiliyov.idempify.core.config.IdempotencyConfig;
import io.github.dmitriyiliyov.idempify.core.config.IdempotencyConfigRegistry;
import io.github.dmitriyiliyov.idempify.core.fingerprint.FingerprintPolicy;
import io.github.dmitriyiliyov.idempify.core.fingerprint.FingerprintPolicyProvider;
import io.github.dmitriyiliyov.idempify.starter.IdempifyProperties;
import io.github.idempotency.ride.web.CallerBoundFingerprintPolicy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class CallerBoundIdempotencyConfig {

    public static final String CONFIG_NAME = "caller-bound";

    @Bean
    public CallerBoundFingerprintPolicy callerBoundFingerprintPolicy(
            IdempifyProperties properties,
            FingerprintPolicyProvider fingerprintPolicyProvider,
            IdempotencyConfig defaultConfig,
            IdempotencyConfigRegistry registry) {

        FingerprintConfig existingFingerprintConfig =
                properties.getFingerprint().toFingerprintConfig();

        FingerprintPolicy bodyPolicy =
                fingerprintPolicyProvider.provide(existingFingerprintConfig);

        CallerBoundFingerprintPolicy callerBoundPolicy =
                new CallerBoundFingerprintPolicy(bodyPolicy);

        FingerprintConfig callerBoundFingerprintConfig =
                FingerprintConfig.builder()
                        .enabled(existingFingerprintConfig.isEnabled())
                        .fingerprintPolicy(callerBoundPolicy)
                        .build();

        IdempotencyConfig callerBoundConfig =
                IdempotencyConfig.builder(defaultConfig)
                        .fingerprint(callerBoundFingerprintConfig)
                        .build();

        registry.register(CONFIG_NAME, callerBoundConfig);

        return callerBoundPolicy;
    }
}
