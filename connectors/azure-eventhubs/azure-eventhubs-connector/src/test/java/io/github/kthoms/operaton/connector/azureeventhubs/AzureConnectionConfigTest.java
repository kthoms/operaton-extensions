/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Round 2, bad input: the configuration is validated when the registry is built, and secrets never show. */
class AzureConnectionConfigTest {

    private static final String KEY = "SuperSecretKey123";
    private static final String CS =
            "Endpoint=sb://ns.servicebus.windows.net/;SharedAccessKeyName=k;SharedAccessKey=" + KEY;
    private static final String EMULATOR_CS = "Endpoint=sb://localhost:5672;SharedAccessKeyName=k;SharedAccessKey="
            + KEY + ";UseDevelopmentEmulator=true;";
    private static final String HTTPS_STORAGE =
            "DefaultEndpointsProtocol=https;AccountName=a;AccountKey=" + KEY + ";EndpointSuffix=core.windows.net";
    private static final String HTTP_STORAGE = "DefaultEndpointsProtocol=http;AccountName=devstoreaccount1;AccountKey="
            + KEY + ";BlobEndpoint=http://127.0.0.1:10000/devstoreaccount1;";

    private static AzureConnectionConfig config() {
        AzureConnectionConfig config = new AzureConnectionConfig();
        config.setConnectionString(CS);
        return config;
    }

    private static void registry(AzureConnectionConfig config) {
        new AzureConnectionRegistry(Map.of("c", config), null, (m, f) -> {}).close();
    }

    @Test
    void aValidConfigurationIsAccepted() {
        registry(config());
    }

    @Test
    void noConnectionAtAllFailsLoudly() {
        assertThatThrownBy(() -> new AzureConnectionRegistry(new LinkedHashMap<>(), null, (m, f) -> {}))
                .isInstanceOf(AzureEventHubsException.class)
                .hasMessageContaining("No Azure Event Hubs connection configured");
    }

    @Test
    void neitherConnectionStringNorNamespaceFails() {
        assertThatThrownBy(() -> registry(new AzureConnectionConfig()))
                .hasMessageContaining("either connection-string or fully-qualified-namespace");
    }

    @Test
    void bothCredentialsAreMutuallyExclusive() {
        AzureConnectionConfig config = config();
        config.setFullyQualifiedNamespace("ns.servicebus.windows.net");
        assertThatThrownBy(() -> registry(config)).hasMessageContaining("mutually exclusive");
    }

    @Test
    void aNamespaceWithASchemeOrPortIsRefusedWithoutQuotingIt() {
        AzureConnectionConfig config = new AzureConnectionConfig();
        config.setFullyQualifiedNamespace(CS);
        assertThatThrownBy(() -> registry(config))
                .hasMessageContaining("host name")
                .hasMessageNotContaining(KEY);
    }

    @Test
    void theEmulatorFlagInTheConnectionStringNeedsTheEmulatorSwitch() {
        AzureConnectionConfig config = new AzureConnectionConfig();
        config.setConnectionString(EMULATOR_CS);
        assertThatThrownBy(() -> registry(config))
                .hasMessageContaining("UseDevelopmentEmulator=true")
                .hasMessageContaining("emulator")
                .hasMessageNotContaining(KEY);
        config.setEmulator(true);
        registry(config);
    }

    @Test
    void aPlainHttpCheckpointStoreNeedsTheEmulatorSwitch() {
        AzureConnectionConfig config = config();
        config.setCheckpointConnectionString(HTTP_STORAGE);
        assertThatThrownBy(() -> registry(config))
                .hasMessageContaining("plain HTTP")
                .hasMessageNotContaining(KEY);
        config.setEmulator(true);
        registry(config);
    }

    @Test
    void anHttpsCheckpointStoreIsAccepted() {
        AzureConnectionConfig config = config();
        config.setCheckpointConnectionString(HTTPS_STORAGE);
        registry(config);
    }

    @Test
    void aCheckpointConnectionStringAndEndpointAreMutuallyExclusive() {
        AzureConnectionConfig config = config();
        config.setCheckpointConnectionString(HTTPS_STORAGE);
        config.setCheckpointBlobEndpoint("https://a.blob.core.windows.net");
        assertThatThrownBy(() -> registry(config)).hasMessageContaining("mutually exclusive");
    }

    @Test
    void aCheckpointEndpointMustBeHttps() {
        AzureConnectionConfig config = config();
        config.setCheckpointBlobEndpoint("http://a.blob.core.windows.net");
        assertThatThrownBy(() -> registry(config)).hasMessageContaining("https://");
    }

    @Test
    void numbersAndDurationsAreRangeChecked() {
        AzureConnectionConfig config = config();
        config.setSendTimeout(Duration.ofMillis(10));
        assertThatThrownBy(() -> registry(config)).hasMessageContaining("send-timeout");
        config.setSendTimeout(Duration.ofSeconds(5));
        config.setMaxRetries(11);
        assertThatThrownBy(() -> registry(config)).hasMessageContaining("max-retries");
        config.setMaxRetries(3);
        config.setMaxBodyBytes(0);
        assertThatThrownBy(() -> registry(config)).hasMessageContaining("max-body-bytes");
        config.setMaxBodyBytes(AzureConnectionConfig.MAX_MAX_BODY_BYTES + 1);
        assertThatThrownBy(() -> registry(config)).hasMessageContaining("max-body-bytes");
        config.setMaxBodyBytes(1000);
        config.setStartupTimeout(Duration.ZERO);
        assertThatThrownBy(() -> registry(config)).hasMessageContaining("startup-timeout");
    }

    @Test
    void theDefaultConnectionMustExist() {
        assertThatThrownBy(() -> new AzureConnectionRegistry(Map.of("c", config()), "other", (m, f) -> {}))
                .hasMessageContaining("'other' is not configured");
    }

    @Test
    void theStringVariableLimitIsRangeChecked() {
        assertThatThrownBy(() -> new AzureConnectionRegistry(Map.of("c", config()), null, (m, f) -> {}, 4001))
                .isInstanceOf(AzureEventHubsException.class);
    }

    @Test
    void toStringNeverShowsACredential() {
        AzureConnectionConfig config = config();
        config.setCheckpointConnectionString(HTTPS_STORAGE);
        assertThat(config.toString()).doesNotContain(KEY).doesNotContain("SharedAccessKey");
    }

    @Test
    void theRegistryKeepsACopyThatLaterChangesCannotBypass() {
        AzureConnectionConfig config = config();
        AzureConnectionRegistry registry = new AzureConnectionRegistry(Map.of("c", config), null, (m, f) -> {});
        config.setMaxRetries(99);
        assertThat(registry.connection("c").config().getMaxRetries()).isEqualTo(3);
        registry.close();
    }

    @Test
    void anUnknownConnectionNameListsTheConfiguredOnes() {
        AzureConnectionRegistry registry = new AzureConnectionRegistry(Map.of("c", config()), null, (m, f) -> {});
        assertThatThrownBy(() -> registry.connection("zzz"))
                .hasMessageContaining("Unknown Azure Event Hubs connection 'zzz'")
                .hasMessageContaining("[c]");
        registry.close();
    }

    @Test
    void aConnectionWithoutCheckpointStoreRefusesToCreateOne() {
        AzureConnectionRegistry registry = new AzureConnectionRegistry(Map.of("c", config()), null, (m, f) -> {});
        assertThatThrownBy(() -> registry.connection("c").checkpointContainer(null))
                .isInstanceOf(AzureEventHubsException.class)
                .hasMessageContaining("no checkpoint store");
        registry.close();
    }

    @Test
    void theEmulatorFlagIsFoundInAnyOccurrenceOfARepeatedKey() {
        String base = "Endpoint=sb://ns.servicebus.windows.net/;SharedAccessKeyName=k;SharedAccessKey=" + KEY;
        for (String repeated : java.util.List.of(
                base + ";UseDevelopmentEmulator=false;UseDevelopmentEmulator=true;",
                base + ";UseDevelopmentEmulator=true;UseDevelopmentEmulator=false;",
                base + ";usedevelopmentemulator = TRUE ;UseDevelopmentEmulator=false")) {
            AzureConnectionConfig config = new AzureConnectionConfig();
            config.setConnectionString(repeated);
            assertThatThrownBy(() -> registry(config))
                    .as(repeated)
                    .hasMessageContaining("UseDevelopmentEmulator=true")
                    .hasMessageNotContaining(KEY);
            config.setEmulator(true);
            registry(config);
        }
        AzureConnectionConfig off = new AzureConnectionConfig();
        off.setConnectionString(base + ";UseDevelopmentEmulator=false;UseDevelopmentEmulator=no;");
        registry(off);
    }

    @Test
    void plainHttpIsFoundInAnyOccurrenceOfARepeatedStorageKey() {
        String account = "AccountName=a;AccountKey=" + KEY + ";EndpointSuffix=core.windows.net";
        for (String repeated : java.util.List.of(
                "DefaultEndpointsProtocol=https;" + account + ";DefaultEndpointsProtocol=http",
                "DefaultEndpointsProtocol=http;" + account + ";DefaultEndpointsProtocol=https",
                "DefaultEndpointsProtocol=https;" + account
                        + ";BlobEndpoint=https://a.blob.core.windows.net;BlobEndpoint=http://a.blob.core.windows.net",
                "DefaultEndpointsProtocol=https;" + account + ";UseDevelopmentStorage=false")) {
            AzureConnectionConfig config = config();
            config.setCheckpointConnectionString(repeated);
            assertThatThrownBy(() -> registry(config))
                    .as(repeated)
                    .hasMessageContaining("plain HTTP")
                    .hasMessageNotContaining(KEY);
            config.setEmulator(true);
            registry(config);
        }
    }

    @Test
    void maxEventHubsIsRangeCheckedAtTheLimitsAndOnePast() {
        AzureConnectionConfig config = config();
        assertThat(config.getMaxEventHubs()).isEqualTo(AzureConnectionConfig.DEFAULT_MAX_EVENT_HUBS);
        config.setMaxEventHubs(0);
        assertThatThrownBy(() -> registry(config)).hasMessageContaining("max-event-hubs must be between 1 and 1000");
        config.setMaxEventHubs(AzureConnectionConfig.MAX_MAX_EVENT_HUBS + 1);
        assertThatThrownBy(() -> registry(config)).hasMessageContaining("max-event-hubs");
        config.setMaxEventHubs(1);
        registry(config);
        config.setMaxEventHubs(AzureConnectionConfig.MAX_MAX_EVENT_HUBS);
        registry(config);
    }

    /**
     * The class guard for the copy the registry validates: every field of the configuration, including one added
     * later, must reach the copy (a missing one would silently fall back to its default).
     */
    @Test
    void theCopyCarriesEveryField() throws Exception {
        AzureConnectionConfig original = new AzureConnectionConfig();
        int n = 0;
        for (java.lang.reflect.Field field : AzureConnectionConfig.class.getDeclaredFields()) {
            if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            field.setAccessible(true);
            Class<?> type = field.getType();
            Object value;
            if (type == String.class) {
                value = "value-" + field.getName();
            } else if (type == int.class) {
                value = 7 + n;
            } else if (type == boolean.class) {
                value = !field.getBoolean(original);
            } else if (type == Duration.class) {
                value = Duration.ofSeconds(17 + n);
            } else if (type == AzureConnectionConfig.Transport.class) {
                value = AzureConnectionConfig.Transport.AMQP_WEB_SOCKETS;
            } else {
                throw new AssertionError("theCopyCarriesEveryField does not know the type of field " + field.getName());
            }
            field.set(original, value);
            n++;
        }
        AzureConnectionConfig copy = original.copy();
        for (java.lang.reflect.Field field : AzureConnectionConfig.class.getDeclaredFields()) {
            if (!java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                field.setAccessible(true);
                assertThat(field.get(copy)).as(field.getName()).isEqualTo(field.get(original));
            }
        }
        assertThat(n).isGreaterThanOrEqualTo(14);
    }
}
