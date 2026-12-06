/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** Validation of the store configuration and of the registry; none of it touches the network. */
class AzureBlobStoreConfigTest {

    private static AzureBlobStoreConfig identity() {
        AzureBlobStoreConfig config = new AzureBlobStoreConfig();
        config.setAccountName("contosodocs");
        config.setContainer("docs");
        return config;
    }

    private static AzureBlobStoreConfig with(Consumer<AzureBlobStoreConfig> change) {
        AzureBlobStoreConfig config = identity();
        change.accept(config);
        return config;
    }

    @Test
    void everyAuthenticationModeAloneIsValid() {
        assertThatCode(() -> identity().validate("s")).doesNotThrowAnyException();
        assertThatCode(() -> with(c -> c.setEndpoint("https://contosodocs.blob.core.windows.net"))
                        .validate("s"))
                .doesNotThrowAnyException();
        assertThatCode(() -> with(c -> c.setAccountKey("a2V5")).validate("s")).doesNotThrowAnyException();
        assertThatCode(() -> with(c -> c.setSasToken("?sv=2024&sig=x")).validate("s"))
                .doesNotThrowAnyException();
        assertThatCode(() -> with(c -> {
                            c.setTenantId("t");
                            c.setClientId("c");
                            c.setClientSecret("s");
                        })
                        .validate("s"))
                .doesNotThrowAnyException();
        assertThatCode(() -> with(c -> c.setManagedIdentity(true)).validate("s"))
                .doesNotThrowAnyException();
        AzureBlobStoreConfig connectionString = new AzureBlobStoreConfig();
        connectionString.setConnectionString("UseDevelopmentStorage=true");
        assertThatCode(() -> connectionString.validate("s")).doesNotThrowAnyException();
    }

    @Test
    void blankValuesCountAsUnsetAndASasTokenLosesItsQuestionMark() {
        AzureBlobStoreConfig config = identity();
        config.setEndpoint("  ");
        config.setAccountKey("");
        config.setSasToken("?sv=1&sig=x");
        assertThat(config.getEndpoint()).isNull();
        assertThat(config.getAccountKey()).isNull();
        assertThat(config.getSasToken()).isEqualTo("sv=1&sig=x");
    }

    @Test
    void rejectsContradictingAuthenticationSettings() {
        assertRejected(
                c -> {
                    c.setAccountName(null);
                    c.setAccountKey("k");
                },
                "docs",
                "account-key requires account-name");
        assertRejected(
                c -> {
                    c.setConnectionString("UseDevelopmentStorage=true");
                    c.setAccountName(null);
                    c.setSasToken("x");
                },
                "docs",
                "connection-string cannot be combined");
        assertRejected(
                c -> {
                    c.setAccountKey("k");
                    c.setSasToken("x");
                },
                "docs",
                "account-key cannot be combined with sas-token");
        assertRejected(
                c -> {
                    c.setSasToken("x");
                    c.setClientId("id");
                },
                "docs",
                "sas-token cannot be combined with identity settings");
        assertRejected(
                c -> {
                    c.setAccountName(null);
                    c.setSasToken("x");
                },
                "docs",
                "sas-token requires endpoint or account-name");
        assertRejected(c -> c.setAccountName(null), "docs", "an Azure identity requires endpoint or account-name");
        assertRejected(c -> c.setClientSecret("s"), "docs", "client-secret requires tenant-id and client-id");
        assertRejected(
                c -> {
                    c.setManagedIdentity(true);
                    c.setTenantId("t");
                },
                "docs",
                "managed-identity cannot be combined");
    }

    private static void assertRejected(Consumer<AzureBlobStoreConfig> change, String store, String message) {
        AzureBlobStoreConfig config = identity();
        change.accept(config);
        assertThatThrownBy(() -> config.validate(store))
                .isInstanceOf(AzureBlobConnectorException.class)
                .hasMessageContaining("'" + store + "'")
                .hasMessageContaining(message);
    }

    @Test
    void rejectsMalformedUrls() {
        assertThatThrownBy(() -> with(c -> c.setEndpoint("azurite:10000")).validate("docs"))
                .hasMessageContaining("endpoint is not a valid URL");
        assertThatThrownBy(() -> with(c -> c.setPublicEndpoint("files")).validate("docs"))
                .hasMessageContaining("public-endpoint is not a valid URL");
        assertThatThrownBy(() -> with(c -> c.setEndpoint("https://acct.blob.core.windows.net/?sv=1&sig=x"))
                        .validate("docs"))
                .hasMessageContaining("must not contain a query");
    }

    @Test
    void rejectsOutOfRangeLimitsAndTimeouts() {
        AzureBlobStoreConfig size = identity();
        size.setMaxDownloadBytes(0);
        assertThatThrownBy(() -> size.validate("s")).hasMessageContaining("max-download-bytes");

        AzureBlobStoreConfig huge = identity();
        huge.setMaxDownloadBytes(Long.MAX_VALUE);
        assertThatThrownBy(() -> huge.validate("s")).hasMessageContaining("max-download-bytes");
        huge.setMaxDownloadBytes(AzureBlobStoreConfig.MAX_DOWNLOAD_BYTES_CEILING + 1);
        assertThatThrownBy(() -> huge.validate("s")).hasMessageContaining("max-download-bytes");
        huge.setMaxDownloadBytes(AzureBlobStoreConfig.MAX_DOWNLOAD_BYTES_CEILING);
        huge.validate("s");

        for (String property :
                new String[] {"sas-expiry", "connect-timeout", "socket-timeout", "copy-timeout", "retry-delay"}) {
            AzureBlobStoreConfig config = identity();
            switch (property) {
                case "sas-expiry" -> config.setSasExpiry(Duration.ZERO);
                case "connect-timeout" -> config.setConnectTimeout(Duration.ofSeconds(-1));
                case "socket-timeout" -> config.setSocketTimeout(null);
                case "copy-timeout" -> config.setCopyTimeout(Duration.ZERO);
                default -> config.setRetryDelay(Duration.ZERO);
            }
            assertThatThrownBy(() -> config.validate("s")).hasMessageContaining(property);
        }
        for (int tries : new int[] {0, 11, -1}) {
            AzureBlobStoreConfig config = identity();
            config.setMaxTries(tries);
            assertThatThrownBy(() -> config.validate("s")).hasMessageContaining("max-tries");
        }
    }

    @Test
    void toStringNeverShowsSecrets() {
        AzureBlobStoreConfig config = identity();
        config.setAccountKey("very-secret-account-key");
        assertThat(config.toString()).doesNotContain("very-secret-account-key").contains("account-key");

        AzureBlobStoreConfig connection = new AzureBlobStoreConfig();
        connection.setConnectionString("AccountName=a;AccountKey=very-secret-connection-key");
        assertThat(connection.toString()).doesNotContain("very-secret-connection-key");

        AzureBlobStoreConfig sas = identity();
        sas.setSasToken("sv=1&sig=very-secret-signature");
        assertThat(sas.toString()).doesNotContain("very-secret-signature");

        AzureBlobStoreConfig secret = identity();
        secret.setTenantId("t");
        secret.setClientId("c");
        secret.setClientSecret("very-secret-client-secret");
        assertThat(secret.toString()).doesNotContain("very-secret-client-secret");
    }

    @Test
    void registryRefusesToStartWithoutStores() {
        assertThatThrownBy(() -> new AzureBlobStoreRegistry(Map.of(), null))
                .hasMessageContaining("No Azure Blob store configured");
    }

    @Test
    void registryRefusesInvalidStoresAndNamesThem() {
        AzureBlobStoreConfig broken = identity();
        broken.setMaxTries(0);
        assertThatThrownBy(() -> new AzureBlobStoreRegistry(Map.of("broken", broken), null))
                .hasMessageContaining("Azure Blob store 'broken'")
                .hasMessageContaining("max-tries");
    }

    @Test
    void registryRefusesUnknownDefaultStore() {
        assertThatThrownBy(() -> new AzureBlobStoreRegistry(Map.of("a", identity()), "b"))
                .hasMessageContaining("default Azure Blob store 'b'");
    }

    @Test
    void registryResolvesStoresWithoutTouchingTheNetwork() {
        try (AzureBlobStoreRegistry registry = new AzureBlobStoreRegistry(Map.of("only", identity()), null)) {
            assertThat(registry.store(null).name()).isEqualTo("only");
            assertThat(registry.store("only")).isSameAs(registry.store("only"));
            assertThatThrownBy(() -> registry.store("other"))
                    .hasMessageContaining("Unknown Azure Blob store 'other'")
                    .hasMessageContaining("only");
        }
    }

    @Test
    void registryNeedsADefaultWhenSeveralStoresExist() {
        try (AzureBlobStoreRegistry registry =
                new AzureBlobStoreRegistry(Map.of("a", identity(), "b", identity()), null)) {
            assertThatThrownBy(() -> registry.store(null)).hasMessageContaining("no default store");
        }
    }

    @Test
    void aClosedRegistryRefusesFurtherUse() {
        AzureBlobStoreRegistry registry = new AzureBlobStoreRegistry(Map.of("only", identity()), null);
        registry.close();
        assertThatThrownBy(() -> registry.store(null)).hasMessageContaining("closed");
    }

    @Test
    void plainHttpIsOnlyAllowedForLoopbackUnlessOptedIn() {
        for (String ok : new String[] {
            "http://127.0.0.1:10000/devstoreaccount1",
            "http://localhost:10000/devstoreaccount1",
            "http://[::1]:10000/a",
            "http://azurite.localhost:10000/a",
            "https://acct.blob.core.windows.net"
        }) {
            assertThatCode(() -> with(c -> c.setEndpoint(ok)).validate("s")).doesNotThrowAnyException();
        }
        for (String bad : new String[] {
            "http://acct.blob.core.windows.net", "http://10.0.0.5:10000/a", "http://127.0.0.1.evil.example/a"
        }) {
            assertThatThrownBy(() -> with(c -> c.setEndpoint(bad)).validate("docs"))
                    .isInstanceOf(AzureBlobConnectorException.class)
                    .hasMessageContaining("'docs'")
                    .hasMessageContaining("plain http")
                    .hasMessageContaining("allow-insecure-http");
        }
        assertThatThrownBy(() -> with(c -> c.setPublicEndpoint("http://files.example.org"))
                        .validate("s"))
                .hasMessageContaining("public-endpoint");
        assertThatCode(() -> with(c -> {
                            c.setEndpoint("http://10.0.0.5:10000/a");
                            c.setAllowInsecureHttp(true);
                        })
                        .validate("s"))
                .doesNotThrowAnyException();
    }

    @Test
    void plainHttpConnectionStringsFollowTheSameRule() {
        AzureBlobStoreConfig remote = new AzureBlobStoreConfig();
        remote.setConnectionString(
                "DefaultEndpointsProtocol=http;AccountName=a;AccountKey=k;BlobEndpoint=http://10.0.0.5:10000/a;");
        assertThatThrownBy(() -> remote.validate("s"))
                .hasMessageContaining("BlobEndpoint")
                .hasMessageContaining("plain http");
        AzureBlobStoreConfig derived = new AzureBlobStoreConfig();
        derived.setConnectionString("DefaultEndpointsProtocol=http;AccountName=a;AccountKey=k;");
        assertThatThrownBy(() -> derived.validate("s")).hasMessageContaining("DefaultEndpointsProtocol=http");
        AzureBlobStoreConfig local = new AzureBlobStoreConfig();
        local.setConnectionString(
                "DefaultEndpointsProtocol=http;AccountName=a;AccountKey=k;BlobEndpoint=http://127.0.0.1:10000/a;");
        assertThatCode(() -> local.validate("s")).doesNotThrowAnyException();
        derived.setAllowInsecureHttp(true);
        assertThatCode(() -> derived.validate("s")).doesNotThrowAnyException();
    }

    @Test
    void copyPreservesEveryProperty() throws Exception {
        AzureBlobStoreConfig original = new AzureBlobStoreConfig();
        AzureBlobStoreConfig defaults = new AzureBlobStoreConfig();
        int fields = 0;
        for (java.lang.reflect.Field field : AzureBlobStoreConfig.class.getDeclaredFields()) {
            if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            fields++;
            field.setAccessible(true);
            Class<?> type = field.getType();
            Object value;
            if (type == String.class) {
                value = "value-of-" + field.getName();
            } else if (type == boolean.class) {
                value = !(Boolean) field.get(defaults);
            } else if (type == long.class) {
                value = (Long) field.get(defaults) + 7;
            } else if (type == int.class) {
                value = (Integer) field.get(defaults) + 3;
            } else if (type == Duration.class) {
                value = ((Duration) field.get(defaults)).plusSeconds(11);
            } else {
                throw new AssertionError("extend this test for the type of " + field.getName() + ": " + type);
            }
            field.set(original, value);
            assertThat(value)
                    .as(field.getName() + " is set to a non-default value")
                    .isNotEqualTo(field.get(defaults));
        }

        AzureBlobStoreConfig copy = original.copy();

        assertThat(copy).isNotSameAs(original);
        for (java.lang.reflect.Field field : AzureBlobStoreConfig.class.getDeclaredFields()) {
            if (!java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                field.setAccessible(true);
                assertThat(field.get(copy))
                        .as("copy() keeps " + field.getName())
                        .isEqualTo(field.get(original));
            }
        }
        assertThat(fields).isGreaterThan(15);
    }

    @Test
    void authorityHostFollowsTheCleartextRule() {
        AzureBlobStoreConfig config = identity();
        config.setTenantId("t");
        config.setClientId("c");
        config.setClientSecret("s");
        config.setAuthorityHost("http://login.example.internal");
        assertThatThrownBy(() -> config.validate("docs"))
                .hasMessageContaining("authority-host")
                .hasMessageContaining("allow-insecure-http");
        config.setAuthorityHost("https://login.microsoftonline.us");
        assertThatCode(() -> config.validate("docs")).doesNotThrowAnyException();
        config.setAuthorityHost("http://login.example.internal");
        config.setAllowInsecureHttp(true);
        assertThatCode(() -> config.validate("docs")).doesNotThrowAnyException();
    }

    @Test
    void aMalformedBlobEndpointInAConnectionStringNamesTheStoreAndEchoesNothing() {
        AzureBlobStoreConfig config = new AzureBlobStoreConfig();
        config.setConnectionString("AccountName=a;AccountKey=TOPSECRETKEY==;BlobEndpoint=http://bad host/x y;");
        assertThatThrownBy(() -> config.validate("docs"))
                .isInstanceOf(AzureBlobConnectorException.class)
                .hasMessageContaining("'docs'")
                .hasMessageContaining("BlobEndpoint of connection-string is not a valid URL")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("TOPSECRETKEY", "bad host"));
        assertThatThrownBy(() -> new AzureBlobStoreRegistry(java.util.Map.of("docs", config), null))
                .isInstanceOf(AzureBlobConnectorException.class);
    }
}
