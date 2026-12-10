/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.azureservicebus.outbound.DeliveryFailureHandler;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Configuration and name resolution; no Service Bus is needed (clients are created lazily and connect on use). */
class AzureConnectionRegistryTest {

    private static final String KEY = "TOP-SECRET-KEY";
    private static final String CONNECTION_STRING =
            "Endpoint=sb://localhost;SharedAccessKeyName=RootManageSharedAccessKey;" + "SharedAccessKey=" + KEY
                    + ";UseDevelopmentEmulator=true;";

    private static AzureConnectionRegistry registry(Map<String, AzureConnectionConfig> configs, String def) {
        return new AzureConnectionRegistry(configs, def, DeliveryFailureHandler.logging());
    }

    private static AzureConnectionConfig config() {
        AzureConnectionConfig c = new AzureConnectionConfig();
        c.setConnectionString(CONNECTION_STRING);
        c.setEmulator(true);
        return c;
    }

    @Test
    void resolvesDefaultAndNamedConnections() {
        try (AzureConnectionRegistry one = registry(Map.of("a", config()), null);
                AzureConnectionRegistry two = registry(Map.of("a", config(), "b", config()), "b")) {
            assertThat(one.connection(null).name()).isEqualTo("a");
            assertThat(two.connection(null).name()).isEqualTo("b");
            assertThat(two.connection("a").name()).isEqualTo("a");
            assertThatThrownBy(() -> two.connection("zzz"))
                    .hasMessageContaining("Unknown Azure Service Bus connection 'zzz'");
        }
        try (AzureConnectionRegistry two = registry(Map.of("a", config(), "b", config()), null)) {
            assertThatThrownBy(() -> two.connection(null)).hasMessageContaining("no default");
        }
    }

    @Test
    void invalidConfigurationFailsAtStartup() {
        assertThatThrownBy(() -> registry(Map.of(), null))
                .hasMessageContaining("No Azure Service Bus connection configured");
        assertThatThrownBy(() -> registry(Map.of("a", config()), "x"))
                .hasMessageContaining("default Azure Service Bus connection 'x'");
        assertThatThrownBy(() -> registry(Map.of("a", new AzureConnectionConfig()), null))
                .hasMessageContaining("either connection-string or fully-qualified-namespace");
        AzureConnectionConfig both = config();
        both.setFullyQualifiedNamespace("ns.servicebus.windows.net");
        assertThatThrownBy(() -> registry(Map.of("a", both), null)).hasMessageContaining("mutually exclusive");
        AzureConnectionConfig scheme = new AzureConnectionConfig();
        scheme.setFullyQualifiedNamespace("sb://ns.servicebus.windows.net");
        assertThatThrownBy(() -> registry(Map.of("a", scheme), null)).hasMessageContaining("host name");
        AzureConnectionConfig timeout = config();
        timeout.setSendTimeout(Duration.ofMillis(500));
        assertThatThrownBy(() -> registry(Map.of("a", timeout), null)).hasMessageContaining("send-timeout");
        AzureConnectionConfig retries = config();
        retries.setMaxRetries(11);
        assertThatThrownBy(() -> registry(Map.of("a", retries), null)).hasMessageContaining("max-retries");
        AzureConnectionConfig delay = config();
        delay.setRetryDelay(Duration.ZERO);
        assertThatThrownBy(() -> registry(Map.of("a", delay), null)).hasMessageContaining("retry-delay");
        AzureConnectionConfig startup = config();
        startup.setStartupTimeout(Duration.ofMillis(10));
        assertThatThrownBy(() -> registry(Map.of("a", startup), null)).hasMessageContaining("startup-timeout");
        AzureConnectionConfig size = config();
        size.setMaxBodyBytes(0);
        assertThatThrownBy(() -> registry(Map.of("a", size), null)).hasMessageContaining("max-body-bytes");
        size.setMaxBodyBytes(100_000_001);
        assertThatThrownBy(() -> registry(Map.of("a", size), null)).hasMessageContaining("max-body-bytes");
        AzureConnectionConfig blank = config();
        assertThat(blank.getMaxBodyBytes()).isEqualTo(230_000);
    }

    /** The emulator flag switches TLS off: it is refused unless the connection is marked as the emulator's. */
    @Test
    void aConnectionStringForTheEmulatorIsRefusedUnlessEmulatorIsSet() {
        for (String flag : new String[] {"UseDevelopmentEmulator=true", " usedevelopmentemulator = TRUE "}) {
            AzureConnectionConfig production = new AzureConnectionConfig();
            production.setConnectionString(
                    "Endpoint=sb://ns.servicebus.windows.net;SharedAccessKeyName=n;SharedAccessKey=" + KEY + ";"
                            + flag);
            assertThatThrownBy(() -> registry(Map.of("a", production), null))
                    .isInstanceOf(AzureServiceBusException.class)
                    .hasMessageContaining("UseDevelopmentEmulator=true")
                    .hasMessageContaining("emulator: true")
                    .hasMessageNotContaining(KEY);
            production.setEmulator(true);
            registry(Map.of("a", production), null).close();
        }
        AzureConnectionConfig off = new AzureConnectionConfig();
        off.setConnectionString(
                "Endpoint=sb://ns.servicebus.windows.net;SharedAccessKeyName=n;SharedAccessKey=k;UseDevelopmentEmulator=false");
        registry(Map.of("a", off), null).close();
    }

    @Test
    void theKeyNeverAppearsInToStringOrInTheErrorOfABadConnectionString() {
        assertThat(config().toString()).doesNotContain(KEY).contains("connection-string");
        AzureConnectionConfig bad = new AzureConnectionConfig();
        bad.setConnectionString("Endpoint=sb://localhost;SharedAccessKey=" + KEY + ";garbage");
        try (AzureConnectionRegistry registry = registry(Map.of("a", bad), null)) {
            assertThatThrownBy(() -> registry.connection("a"))
                    .isInstanceOf(AzureServiceBusException.class)
                    .hasMessageContaining("connection settings are not valid")
                    .hasMessageNotContaining(KEY)
                    .hasNoCause();
        }
    }

    @Test
    void aClosedRegistryRefusesConnections() {
        AzureConnectionRegistry registry = registry(Map.of("a", config()), null);
        registry.close();
        assertThatThrownBy(() -> registry.connection("a")).hasMessageContaining("closed");
    }

    @Test
    void currentFailsOutsideACommand() {
        assertThatThrownBy(AzureConnectionRegistry::current).hasMessageContaining("process engine command");
    }
}
