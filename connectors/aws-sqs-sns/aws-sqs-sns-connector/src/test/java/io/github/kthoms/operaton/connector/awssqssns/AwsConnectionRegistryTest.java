/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.awssqssns.outbound.DeliveryFailureHandler;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AwsConnectionRegistryTest {

    private static AwsConnectionRegistry registry(Map<String, AwsConnectionConfig> configs, String def) {
        return new AwsConnectionRegistry(configs, def, DeliveryFailureHandler.logging());
    }

    private static AwsConnectionConfig config() {
        AwsConnectionConfig c = new AwsConnectionConfig();
        c.setEndpoint("http://localhost:4566");
        return c;
    }

    @Test
    void resolvesDefaultAndNamedConnections() {
        try (AwsConnectionRegistry one = registry(Map.of("a", config()), null);
                AwsConnectionRegistry two = registry(Map.of("a", config(), "b", config()), "b")) {
            assertThat(one.connection(null).name()).isEqualTo("a");
            assertThat(two.connection(null).name()).isEqualTo("b");
            assertThat(two.connection("a").name()).isEqualTo("a");
            assertThatThrownBy(() -> two.connection("zzz")).hasMessageContaining("Unknown AWS connection 'zzz'");
        }
        try (AwsConnectionRegistry two = registry(Map.of("a", config(), "b", config()), null)) {
            assertThatThrownBy(() -> two.connection(null)).hasMessageContaining("no default");
        }
    }

    @Test
    void invalidConfigurationFailsAtStartup() {
        assertThatThrownBy(() -> registry(Map.of(), null)).hasMessageContaining("No AWS connection configured");
        assertThatThrownBy(() -> registry(Map.of("a", config()), "x"))
                .hasMessageContaining("default AWS connection 'x'");
        AwsConnectionConfig half = config();
        half.setAccessKey("k");
        assertThatThrownBy(() -> registry(Map.of("a", half), null)).hasMessageContaining("together");
        AwsConnectionConfig both = config();
        both.setAccessKey("k");
        both.setSecretKey("s");
        both.setProfile("p");
        assertThatThrownBy(() -> registry(Map.of("a", both), null)).hasMessageContaining("mutually exclusive");
        AwsConnectionConfig url = config();
        url.setEndpoint("not a url");
        assertThatThrownBy(() -> registry(Map.of("a", url), null)).hasMessageContaining("endpoint");
        AwsConnectionConfig timeout = config();
        timeout.setSocketTimeout(Duration.ZERO);
        assertThatThrownBy(() -> registry(Map.of("a", timeout), null)).hasMessageContaining("socket-timeout");
    }

    @Test
    void secretsAreNeverInToString() {
        AwsConnectionConfig c = config();
        c.setAccessKey("AKIASECRETKEYID");
        c.setSecretKey("topsecretvalue");
        c.setSessionToken("tokenvalue");
        assertThat(c.toString())
                .doesNotContain("AKIASECRETKEYID", "topsecretvalue", "tokenvalue")
                .contains("static");
    }

    @Test
    void currentFailsOutsideACommand() {
        assertThatThrownBy(AwsConnectionRegistry::current).hasMessageContaining("process engine command");
    }
}
