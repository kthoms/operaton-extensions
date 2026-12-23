/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The registry without a network: resolving connections, closing, and the lookup outside an engine command. */
class AzureConnectionRegistryTest {

    private static AzureConnectionConfig config() {
        AzureConnectionConfig config = new AzureConnectionConfig();
        config.setConnectionString(
                "Endpoint=sb://ns.servicebus.windows.net/;SharedAccessKeyName=k;SharedAccessKey=c2VjcmV0");
        return config;
    }

    @Test
    void anEmulatorConnectionIsWarnedAboutOnceWhenTheRegistryIsBuiltAndAnotherIsNot() {
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(AzureConnectionRegistry.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            AzureConnectionConfig emulator = new AzureConnectionConfig();
            emulator.setConnectionString("Endpoint=sb://localhost:5672;SharedAccessKeyName=k;SharedAccessKey=c2VjcmV0;"
                    + "UseDevelopmentEmulator=true;");
            emulator.setEmulator(true);
            Map<String, AzureConnectionConfig> configs = new LinkedHashMap<>();
            configs.put("local", emulator);
            configs.put("cloud", config());
            AzureConnectionRegistry registry = new AzureConnectionRegistry(configs, "cloud", (m, f) -> {});
            try {
                registry.connection("local");
                registry.connection("local");
            } finally {
                registry.close();
            }
        } finally {
            logger.detachAppender(appender);
        }
        assertThat(appender.list)
                .filteredOn(e -> e.getLevel() == ch.qos.logback.classic.Level.WARN)
                .singleElement()
                .satisfies(e -> {
                    assertThat(e.getFormattedMessage())
                            .contains("connection 'local' runs in emulator mode")
                            .contains("TLS is off")
                            .doesNotContain("c2VjcmV0");
                });
    }

    @Test
    void resolvesTheDefaultAndNamedConnectionsAndSharesOneConnectionPerName() {
        Map<String, AzureConnectionConfig> configs = new LinkedHashMap<>();
        configs.put("a", config());
        configs.put("b", config());
        AzureConnectionRegistry registry = new AzureConnectionRegistry(configs, "b", (m, f) -> {});
        try {
            assertThat(registry.connection(null).name()).isEqualTo("b");
            assertThat(registry.connection(" ").name()).isEqualTo("b");
            assertThat(registry.connection("a").name()).isEqualTo("a");
            assertThat(registry.connection("a")).isSameAs(registry.connection("a"));
        } finally {
            registry.close();
        }
    }

    @Test
    void withSeveralConnectionsAndNoDefaultACallMustNameOne() {
        Map<String, AzureConnectionConfig> configs = new LinkedHashMap<>();
        configs.put("a", config());
        configs.put("b", config());
        AzureConnectionRegistry registry = new AzureConnectionRegistry(configs, null, (m, f) -> {});
        try {
            assertThatThrownBy(() -> registry.connection(null))
                    .isInstanceOf(AzureEventHubsException.class)
                    .hasMessageContaining("no default connection configured")
                    .hasMessageContaining("[a, b]");
        } finally {
            registry.close();
        }
    }

    @Test
    void aClosedRegistryRefusesConnectionsAndClosesTheOnesItGaveOut() {
        AzureConnectionRegistry registry = new AzureConnectionRegistry(Map.of("a", config()), null, (m, f) -> {});
        AzureConnection connection = registry.connection("a");
        registry.close();
        registry.close();

        assertThatThrownBy(() -> registry.connection("a"))
                .isInstanceOf(AzureEventHubsException.class)
                .hasMessageContaining("closed");
        assertThatThrownBy(() -> connection.producer("hub")).hasMessageContaining("is closed");
    }

    @Test
    void currentFailsLoudlyOutsideAnEngineCommand() {
        assertThatThrownBy(AzureConnectionRegistry::current)
                .isInstanceOf(AzureEventHubsException.class)
                .hasMessageContaining("inside a process engine command");
    }
}
