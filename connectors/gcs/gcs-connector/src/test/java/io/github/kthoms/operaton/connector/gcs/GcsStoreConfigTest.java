/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** Validation of the store configuration and of the registry; none of it touches the network. */
class GcsStoreConfigTest {

    /** A store on a local endpoint without credentials: valid, and building its client needs no environment. */
    private static GcsStoreConfig emulator() {
        GcsStoreConfig config = new GcsStoreConfig();
        config.setEndpoint("http://127.0.0.1:4443");
        config.setAnonymous(true);
        config.setBucket("docs");
        return config;
    }

    private static GcsStoreConfig with(Consumer<GcsStoreConfig> change) {
        GcsStoreConfig config = emulator();
        change.accept(config);
        return config;
    }

    @Test
    void everyCredentialsModeAloneIsValid() {
        assertThatCode(() -> emulator().validate("s")).doesNotThrowAnyException();
        // Application Default Credentials: nothing configured
        GcsStoreConfig adc = new GcsStoreConfig();
        adc.setBucket("docs");
        assertThatCode(() -> adc.validate("s")).doesNotThrowAnyException();
        assertThatCode(() -> with(c -> {
                            c.setAnonymous(false);
                            c.setCredentialsFile("/etc/gcs/key.json");
                        })
                        .validate("s"))
                .doesNotThrowAnyException();
        assertThatCode(() -> with(c -> {
                            c.setAnonymous(false);
                            c.setCredentialsJson("{}");
                        })
                        .validate("s"))
                .doesNotThrowAnyException();
        assertThatCode(() -> with(c -> c.setSigningCredentialsFile("/etc/gcs/signer.json"))
                        .validate("s"))
                .doesNotThrowAnyException();
    }

    @Test
    void blankValuesCountAsUnsetAndValuesAreTrimmed() {
        GcsStoreConfig config = emulator();
        config.setEndpoint("  ");
        config.setCredentialsFile("");
        config.setCredentialsJson(" ");
        config.setSigningCredentialsFile(" ");
        config.setSigningCredentialsJson("");
        config.setProjectId("");
        config.setBucket("  docs  ");

        assertThat(config.getEndpoint()).isNull();
        assertThat(config.getCredentialsFile()).isNull();
        assertThat(config.getCredentialsJson()).isNull();
        assertThat(config.getSigningCredentialsFile()).isNull();
        assertThat(config.getSigningCredentialsJson()).isNull();
        assertThat(config.getProjectId()).isNull();
        assertThat(config.getBucket()).isEqualTo("docs");
    }

    @Test
    void rejectsContradictingCredentialsSettings() {
        assertRejected(
                c -> {
                    c.setCredentialsFile("/k.json");
                    c.setCredentialsJson("{}");
                },
                "s1",
                "credentials-file, credentials-json and anonymous are mutually exclusive");
        assertRejected(
                c -> c.setCredentialsFile("/k.json"),
                "s2",
                "credentials-file, credentials-json and anonymous are mutually exclusive");
        assertRejected(
                c -> {
                    c.setSigningCredentialsFile("/k.json");
                    c.setSigningCredentialsJson("{}");
                },
                "s3",
                "signing-credentials-file and signing-credentials-json are mutually exclusive");
        GcsStoreConfig noEndpoint = new GcsStoreConfig();
        noEndpoint.setAnonymous(true);
        assertThatThrownBy(() -> noEndpoint.validate("s4"))
                .hasMessageContaining("'s4'")
                .hasMessageContaining("anonymous requires an endpoint");
    }

    private static void assertRejected(Consumer<GcsStoreConfig> change, String store, String message) {
        GcsStoreConfig config = emulator();
        change.accept(config);
        assertThatThrownBy(() -> config.validate(store))
                .isInstanceOf(GcsConnectorException.class)
                .hasMessageContaining("'" + store + "'")
                .hasMessageContaining(message);
    }

    @Test
    void rejectsMalformedUrls() {
        assertThatThrownBy(() -> with(c -> c.setEndpoint("fake-gcs:4443")).validate("docs"))
                .hasMessageContaining("endpoint is not a valid URL");
        assertThatThrownBy(() -> with(c -> c.setPublicEndpoint("files")).validate("docs"))
                .hasMessageContaining("public-endpoint is not a valid URL");
        assertThatThrownBy(() -> with(c -> c.setEndpoint("https://storage.example.org/?key=x"))
                        .validate("docs"))
                .hasMessageContaining("must not contain a query");
    }

    @Test
    void rejectsOutOfRangeLimitsAndTimeouts() {
        GcsStoreConfig size = emulator();
        size.setMaxDownloadBytes(0);
        assertThatThrownBy(() -> size.validate("s")).hasMessageContaining("max-download-bytes");

        GcsStoreConfig huge = emulator();
        huge.setMaxDownloadBytes(Long.MAX_VALUE);
        assertThatThrownBy(() -> huge.validate("s")).hasMessageContaining("max-download-bytes");
        huge.setMaxDownloadBytes(GcsStoreConfig.MAX_DOWNLOAD_BYTES_CEILING + 1);
        assertThatThrownBy(() -> huge.validate("s")).hasMessageContaining("max-download-bytes");
        huge.setMaxDownloadBytes(GcsStoreConfig.MAX_DOWNLOAD_BYTES_CEILING);
        huge.validate("s");

        for (String property :
                new String[] {"signed-url-expiry", "connect-timeout", "socket-timeout", "copy-timeout", "retry-delay"
                }) {
            GcsStoreConfig config = emulator();
            switch (property) {
                case "signed-url-expiry" -> config.setSignedUrlExpiry(Duration.ZERO);
                case "connect-timeout" -> config.setConnectTimeout(Duration.ofSeconds(-1));
                case "socket-timeout" -> config.setSocketTimeout(null);
                case "copy-timeout" -> config.setCopyTimeout(Duration.ZERO);
                default -> config.setRetryDelay(Duration.ZERO);
            }
            assertThatThrownBy(() -> config.validate("s")).hasMessageContaining(property);
        }
        for (int tries : new int[] {0, 11, -1}) {
            GcsStoreConfig config = emulator();
            config.setMaxTries(tries);
            assertThatThrownBy(() -> config.validate("s")).hasMessageContaining("max-tries");
        }
    }

    @Test
    void theSignedUrlExpiryIsBoundedBySevenDays() {
        GcsStoreConfig config = emulator();
        config.setSignedUrlExpiry(Duration.ofDays(7));
        assertThatCode(() -> config.validate("s")).doesNotThrowAnyException();
        config.setSignedUrlExpiry(Duration.ofDays(7).plusSeconds(1));
        assertThatThrownBy(() -> config.validate("s")).hasMessageContaining("signed-url-expiry must be at most 7 days");
    }

    @Test
    void toStringNeverShowsSecrets() {
        GcsStoreConfig config = emulator();
        config.setAnonymous(false);
        config.setCredentialsJson("{\"private_key\":\"very-secret-private-key\"}");
        config.setSigningCredentialsJson("{\"private_key\":\"very-secret-signing-key\"}");
        assertThat(config.toString())
                .doesNotContain("very-secret")
                .contains("credentials-json")
                .contains("signing-credentials");

        GcsStoreConfig file = emulator();
        file.setAnonymous(false);
        file.setCredentialsFile("/run/secrets/gcs-key.json");
        assertThat(file.toString()).contains("credentials-file");
        assertThat(emulator().toString()).contains("anonymous");
        GcsStoreConfig adc = new GcsStoreConfig();
        assertThat(adc.toString()).contains("application-default-credentials");
    }

    @Test
    void registryRefusesToStartWithoutStores() {
        assertThatThrownBy(() -> new GcsStoreRegistry(Map.of(), null))
                .hasMessageContaining("No Google Cloud Storage store configured");
    }

    @Test
    void registryRefusesInvalidStoresAndNamesThem() {
        GcsStoreConfig broken = emulator();
        broken.setMaxTries(0);
        assertThatThrownBy(() -> new GcsStoreRegistry(Map.of("broken", broken), null))
                .hasMessageContaining("Google Cloud Storage store 'broken'")
                .hasMessageContaining("max-tries");
    }

    @Test
    void registryRefusesUnknownDefaultStore() {
        assertThatThrownBy(() -> new GcsStoreRegistry(Map.of("a", emulator()), "b"))
                .hasMessageContaining("default Google Cloud Storage store 'b'");
    }

    @Test
    void registryResolvesStoresWithoutTouchingTheNetwork() {
        try (GcsStoreRegistry registry = new GcsStoreRegistry(Map.of("only", emulator()), null)) {
            assertThat(registry.store(null).name()).isEqualTo("only");
            assertThat(registry.store("only")).isSameAs(registry.store("only"));
            assertThatThrownBy(() -> registry.store("other"))
                    .hasMessageContaining("Unknown Google Cloud Storage store 'other'")
                    .hasMessageContaining("only");
        }
    }

    @Test
    void registryNeedsADefaultWhenSeveralStoresExist() {
        try (GcsStoreRegistry registry = new GcsStoreRegistry(Map.of("a", emulator(), "b", emulator()), null)) {
            assertThatThrownBy(() -> registry.store(null)).hasMessageContaining("no default store");
        }
    }

    @Test
    void aClosedRegistryRefusesFurtherUse() {
        GcsStoreRegistry registry = new GcsStoreRegistry(Map.of("only", emulator()), null);
        registry.close();
        assertThatThrownBy(() -> registry.store(null)).hasMessageContaining("closed");
    }

    @Test
    void plainHttpIsOnlyAllowedForLoopbackUnlessOptedIn() {
        for (String ok : new String[] {
            "http://127.0.0.1:4443",
            "http://localhost:4443",
            "http://[::1]:4443",
            "http://fake-gcs.localhost:4443",
            "https://storage.googleapis.com"
        }) {
            assertThatCode(() -> with(c -> c.setEndpoint(ok)).validate("s")).doesNotThrowAnyException();
        }
        for (String bad :
                new String[] {"http://storage.example.org", "http://10.0.0.5:4443", "http://127.0.0.1.evil.example/a"
                }) {
            assertThatThrownBy(() -> with(c -> c.setEndpoint(bad)).validate("docs"))
                    .isInstanceOf(GcsConnectorException.class)
                    .hasMessageContaining("'docs'")
                    .hasMessageContaining("plain http")
                    .hasMessageContaining("allow-insecure-http");
        }
        assertThatThrownBy(() -> with(c -> c.setPublicEndpoint("http://files.example.org"))
                        .validate("s"))
                .hasMessageContaining("public-endpoint");
        assertThatCode(() -> with(c -> {
                            c.setEndpoint("http://10.0.0.5:4443");
                            c.setAllowInsecureHttp(true);
                        })
                        .validate("s"))
                .doesNotThrowAnyException();
    }

    @Test
    void copyPreservesEveryProperty() throws Exception {
        GcsStoreConfig original = new GcsStoreConfig();
        GcsStoreConfig defaults = new GcsStoreConfig();
        int fields = 0;
        for (java.lang.reflect.Field field : GcsStoreConfig.class.getDeclaredFields()) {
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

        GcsStoreConfig copy = original.copy();

        assertThat(copy).isNotSameAs(original);
        for (java.lang.reflect.Field field : GcsStoreConfig.class.getDeclaredFields()) {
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
    void onlyHttpAndHttpsEndpointsAreAccepted() {
        for (String bad : new String[] {"ftp://files.example.org", "file://host/x", "gopher://h:70"}) {
            assertThatThrownBy(() -> with(c -> c.setEndpoint(bad)).validate("docs"))
                    .hasMessageContaining("endpoint is not a valid URL")
                    .hasMessageContaining("http or https");
        }
    }

    @Test
    void allowInsecureHttpOnARemoteHostIsLoggedAsAWarningAtStartup() {
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(GcsStoreConfig.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            GcsStoreConfig remote = with(c -> {
                c.setEndpoint("http://10.0.0.5:4443");
                c.setPublicEndpoint("http://files.example.org");
                c.setAllowInsecureHttp(true);
            });
            try (GcsStoreRegistry registry = new GcsStoreRegistry(Map.of("remote", remote), null)) {
                assertThat(appender.list)
                        .filteredOn(e -> e.getLevel() == ch.qos.logback.classic.Level.WARN)
                        .hasSize(2)
                        .allMatch(e -> e.getFormattedMessage().contains("store 'remote'")
                                && e.getFormattedMessage().contains("allow-insecure-http")
                                && e.getFormattedMessage().contains("clear text"));
            }
            appender.list.clear();
            // loopback, https, or the flag off: nothing to warn about
            try (GcsStoreRegistry registry = new GcsStoreRegistry(
                    Map.of(
                            "local", with(c -> c.setAllowInsecureHttp(true)),
                            "secure",
                                    with(c -> {
                                        c.setEndpoint("https://storage.example.org");
                                        c.setAllowInsecureHttp(true);
                                    })),
                    "local")) {
                assertThat(appender.list).isEmpty();
            }
        } finally {
            logger.detachAppender(appender);
        }
    }
}
