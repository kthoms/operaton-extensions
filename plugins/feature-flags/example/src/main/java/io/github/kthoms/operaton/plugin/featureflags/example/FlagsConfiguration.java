/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.featureflags.example;

import dev.openfeature.sdk.FeatureProvider;
import dev.openfeature.sdk.providers.memory.Flag;
import dev.openfeature.sdk.providers.memory.InMemoryProvider;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The shop's flag provider. A real deployment returns the provider of its flag service here (flagd, LaunchDarkly,
 * Unleash, ...); the in-memory provider keeps the example self-contained. Flag {@code new-pricing} is rolled out to
 * customers in Germany first: the plugin passes the process variable {@code country} to the provider.
 */
@Configuration(proxyBeanMethods = false)
class FlagsConfiguration {

    @Bean
    FeatureProvider featureProvider() {
        Flag<Boolean> newPricing = Flag.<Boolean>builder()
                .variant("on", true)
                .variant("off", false)
                .defaultVariant("off")
                .contextEvaluator((flag, context) -> context.getValue("country") != null
                        && "DE".equals(context.getValue("country").asString()))
                .build();
        return new InMemoryProvider(Map.of("new-pricing", newPricing));
    }
}
