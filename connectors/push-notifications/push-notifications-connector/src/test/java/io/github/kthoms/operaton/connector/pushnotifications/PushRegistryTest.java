/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Selection of the configuration and validation of every configuration property (ERR-5, CFG-7). */
class PushRegistryTest {

    static final String BASE = "http://localhost:9";

    static PushRegistry registry(String defaultConfig, Map<String, PushProviderConfig> configs) {
        return new PushRegistry(configs, defaultConfig);
    }

    static Map<String, PushProviderConfig> both() {
        Map<String, PushProviderConfig> configs = new LinkedHashMap<>();
        configs.put("fcm-a", TestSupport.fcm(BASE));
        configs.put("fcm-b", TestSupport.fcm(BASE));
        configs.put("ios", TestSupport.apns(BASE));
        return configs;
    }

    @Test
    void selectsByNameByProviderByDefaultAndByTheOnlyConfiguration() {
        PushRegistry registry = registry("fcm-b", both());

        assertThat(registry.entry("fcm-a", null).name()).isEqualTo("fcm-a");
        assertThat(registry.entry("fcm-a", "FCM").name()).isEqualTo("fcm-a");
        assertThat(registry.entry(null, "apns").name()).isEqualTo("ios");
        assertThat(registry.entry(null, null).name()).isEqualTo("fcm-b");
        assertThat(registry(null, Map.of("only", TestSupport.apns(BASE)))
                        .entry(null, null)
                        .name())
                .isEqualTo("only");
    }

    @Test
    void refusesAmbiguousUnknownAndInconsistentSelections() {
        PushRegistry registry = registry(null, both());

        assertThatThrownBy(() -> registry.entry(null, null))
                .hasMessageContaining("Several")
                .hasMessageContaining("default-config");
        assertThatThrownBy(() -> registry.entry(null, "fcm"))
                .hasMessageContaining("Several")
                .hasMessageContaining("fcm-a");
        assertThatThrownBy(() -> registry.entry("nope", null))
                .hasMessageContaining("Unknown")
                .hasMessageContaining("fcm-a");
        assertThatThrownBy(() -> registry.entry("ios", "fcm"))
                .hasMessageContaining("'ios' is apns, not fcm")
                .isInstanceOf(PushNotificationsException.class);
        assertThatThrownBy(() -> registry.entry(null, "sms")).hasMessageContaining("fcm or apns");
        assertThatThrownBy(() ->
                        registry(null, Map.of("fcm", TestSupport.fcm(BASE))).entry(null, "apns"))
                .hasMessageContaining("No push provider configuration of the provider apns");
    }

    @Test
    void anEmptyProviderMapStopsTheStartup() {
        assertThatThrownBy(() -> registry(null, Map.of()))
                .isInstanceOf(PushNotificationsException.class)
                .hasMessageContaining("No push provider is configured")
                .hasMessageContaining("providers");
    }

    @Test
    void theRegistryKeepsTheValidatedSnapshotNotTheCallersBean() {
        PushProviderConfig config = TestSupport.fcm(BASE);
        PushRegistry registry = registry(null, Map.of("fcm", config));

        config.setProvider("nonsense");
        config.setMaxAttempts(99);

        PushRegistry.Entry entry = registry.entry(null, null);
        assertThat(entry.config()).isNotSameAs(config);
        assertThat(entry.config().getProvider()).isEqualTo("fcm");
        assertThat(entry.config().getMaxAttempts()).isEqualTo(3);
        assertThat(registry.entry(null, "fcm").name()).isEqualTo("fcm");
    }

    @Test
    void copyCarriesEveryProperty() {
        PushProviderConfig apns = TestSupport.apns(BASE);
        apns.setEnvironment("sandbox");
        apns.setConnectTimeout(Duration.ofSeconds(3));
        apns.setRequestTimeout(Duration.ofSeconds(7));
        apns.setMaxCallDuration(Duration.ofSeconds(50));
        apns.setMaxRetryWait(Duration.ofSeconds(4));
        apns.setMaxAttempts(5);
        PushProviderConfig fcm = TestSupport.fcm(BASE);

        for (PushProviderConfig original : new PushProviderConfig[] {apns, fcm}) {
            assertThat(original.copy()).usingRecursiveComparison().isEqualTo(original);
        }
    }

    @Test
    void anUnknownDefaultConfigAndABadNameStopTheStartup() {
        assertThatThrownBy(() -> registry("missing", both())).hasMessageContaining("default-config 'missing'");
        assertThatThrownBy(() -> registry(null, Map.of("bad name", TestSupport.fcm(BASE))))
                .hasMessageContaining("must match");
    }

    @Test
    void everyProblemOfAConfigurationIsReportedAtOnce() {
        PushProviderConfig config = new PushProviderConfig();
        config.setProvider("apns");
        config.setServiceAccountJson("{}");
        config.setKeyId("short");
        config.setConnectTimeout(Duration.ZERO);
        config.setRequestTimeout(Duration.ofMinutes(11));
        config.setMaxCallDuration(Duration.ofSeconds(1));
        config.setMaxRetryWait(Duration.ofMinutes(11));
        config.setMaxAttempts(0);
        config.setEnvironment("moon");

        assertThatThrownBy(() -> registry(null, Map.of("bad", config)))
                .isInstanceOf(PushNotificationsException.class)
                .hasMessageContaining("'bad'")
                .hasMessageContaining("private-key is required for apns")
                .hasMessageContaining("key-id is required")
                .hasMessageContaining("team-id is required")
                .hasMessageContaining("topic is required")
                .hasMessageContaining("environment must be production or sandbox")
                .hasMessageContaining("service-account-json applies to fcm only")
                .hasMessageContaining("connect-timeout must be positive")
                .hasMessageContaining("request-timeout must be positive and at most 10 minutes")
                .hasMessageContaining("max-retry-wait must be between")
                .hasMessageContaining("max-attempts must be between 1 and 10");
    }

    @Test
    void theBoundsOfTheLimitsAreExact() {
        PushProviderConfig config = TestSupport.fcm(BASE);
        config.setMaxAttempts(10);
        config.setMaxRetryWait(Duration.ZERO);
        config.setRequestTimeout(Duration.ofMinutes(10));
        config.setMaxCallDuration(Duration.ofMinutes(10));
        config.validate("ok");

        config.setMaxCallDuration(Duration.ofMinutes(10).minusMillis(1));
        assertThatThrownBy(() -> config.validate("x"))
                .hasMessageContaining("max-call-duration must be at least request-timeout");
        config.setMaxCallDuration(Duration.ofMinutes(10));
        config.setMaxAttempts(11);
        assertThatThrownBy(() -> config.validate("x")).hasMessageContaining("max-attempts");
        config.setMaxAttempts(1);
        config.setMaxRetryWait(Duration.ofMillis(-1));
        assertThatThrownBy(() -> config.validate("x")).hasMessageContaining("max-retry-wait");
    }

    @Test
    void aFcmConfigurationRefusesApnsSettingsAndTheProviderMustBeKnown() {
        PushProviderConfig config = TestSupport.fcm(BASE);
        config.setTopic("com.example");
        config.setKeyId("ABC123DEFG");
        assertThatThrownBy(() -> config.validate("x"))
                .hasMessageContaining("topic applies to apns only")
                .hasMessageContaining("key-id applies to apns only");

        PushProviderConfig unknown = new PushProviderConfig();
        unknown.setProvider("sms");
        assertThatThrownBy(() -> unknown.validate("x")).hasMessageContaining("provider must be fcm or apns, not 'sms'");
        assertThatThrownBy(() -> new PushProviderConfig().validate("x"))
                .hasMessageContaining("provider must be fcm or apns, not 'null'");
    }

    @Test
    void theTestBaseUrlAcceptsOnlyLoopbackOrigins() {
        for (String good :
                new String[] {"http://localhost:8080", "http://127.0.0.1:1", "http://[::1]:2", "http://localhost"}) {
            PushProviderConfig config = TestSupport.fcm(good);
            config.validate("ok");
        }
        for (String bad : new String[] {
            "https://localhost:8080",
            "http://fcm.googleapis.com",
            "http://localhost.evil.example",
            "http://user@localhost:80",
            "http://localhost:8080/path",
            "http://localhost:8080?x=1",
            "ftp://localhost",
            "http://10.0.0.1",
            "not a url"
        }) {
            PushProviderConfig config = TestSupport.fcm(bad);
            assertThatThrownBy(() -> config.validate("x")).as(bad).hasMessageContaining("test-base-url");
        }
    }

    @Test
    void secretsNeverAppearInToString() {
        PushProviderConfig fcm = TestSupport.fcm(BASE);
        PushProviderConfig apns = TestSupport.apns(BASE);

        assertThat(fcm.toString())
                .doesNotContain("PRIVATE KEY")
                .doesNotContain("client_email")
                .doesNotContain("service_account");
        assertThat(apns.toString()).doesNotContain("PRIVATE KEY").doesNotContain("ABC123DEFG");
    }
}
