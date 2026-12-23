/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** Round 2: an invalid configuration stops the start, names the property and never echoes a secret. */
class ConfigurationTest {

    private static void gcInvalid(Consumer<OpenBankingConfig> change, String expected) {
        OpenBankingConfig config = Stubs.gocardless();
        change.accept(config);
        assertThatThrownBy(() -> new OpenBankingRegistry(Map.of("bank", config), null))
                .isInstanceOf(OpenBankingException.class)
                .hasMessageContaining("connection 'bank'")
                .hasMessageContaining(expected)
                .hasMessageNotContaining(Stubs.SECRET_ID)
                .hasMessageNotContaining(Stubs.SECRET_KEY);
    }

    @Test
    void aValidConfigurationOfEitherProviderStarts() {
        assertThat(new OpenBankingRegistry(Map.of("a", Stubs.gocardless(), "b", Stubs.tink()), "a")
                        .connection("b")
                        .name())
                .isEqualTo("b");
    }

    @Test
    void providerAndItsCredentialsAreRequired() {
        gcInvalid(c -> c.setProvider(null), "provider is required");
        gcInvalid(c -> c.setSecretId(" "), "secret-id is required");
        gcInvalid(c -> c.setSecretKey(null), "secret-key is required");
        gcInvalid(c -> c.setClientId("x"), "belong to provider tink");
    }

    @Test
    void tinkNeedsItsOwnCredentialsAndAMarket() {
        OpenBankingConfig noMarket = Stubs.tink();
        noMarket.setMarket(null);
        assertThatThrownBy(() -> new OpenBankingRegistry(Map.of("t", noMarket), null))
                .hasMessageContaining("market is required for tink");
        OpenBankingConfig mixed = Stubs.tink();
        mixed.setSecretId("x");
        assertThatThrownBy(() -> new OpenBankingRegistry(Map.of("t", mixed), null))
                .hasMessageContaining("belong to provider gocardless");
        OpenBankingConfig badLocale = Stubs.tink();
        badLocale.setLocale("english");
        assertThatThrownBy(() -> new OpenBankingRegistry(Map.of("t", badLocale), null))
                .hasMessageContaining("locale");
    }

    @Test
    void theTestOverrideMustBeLoopback() {
        gcInvalid(c -> c.setTestBaseUrl("https://evil.example.com"), "loopback");
        gcInvalid(c -> c.setTestBaseUrl("http://user:pw@localhost:1"), "credentials");
        gcInvalid(c -> c.setTestBaseUrl("ftp://localhost"), "http or https");
        gcInvalid(c -> c.setTestBaseUrl("http://localhost:1/?x=1"), "query");
        assertThat(new OpenBankingRegistry(Map.of("bank", Stubs.gocardless()), null))
                .isNotNull();
    }

    /** toString may run before validation refuses the URL: the credentials of a test-base-url are never printed. */
    @Test
    void toStringNeverPrintsTheUserInfoQueryOrFragmentOfATestBaseUrl() {
        OpenBankingConfig config = Stubs.gocardless();
        config.setTestBaseUrl("http://admin:s3cr3t-pw@localhost:8089/base?token=t0k3n#frag");

        assertThat(config.toString())
                .contains("testBaseUrl=http://localhost:8089/base")
                .doesNotContain("admin")
                .doesNotContain("s3cr3t-pw")
                .doesNotContain("t0k3n")
                .doesNotContain("frag");

        config.setTestBaseUrl("http://admin:s3cr3t pw@local host");
        assertThat(config.toString()).doesNotContain("s3cr3t").doesNotContain("admin");
    }

    @Test
    void numericLimitsAreBounded() {
        gcInvalid(c -> c.setMaxRetries(11), "max-retries");
        gcInvalid(c -> c.setMaxRetries(-1), "max-retries");
        gcInvalid(c -> c.setMaxTransactions(0), "max-transactions");
        gcInvalid(c -> c.setMaxTransactions(10_001), "max-transactions");
        gcInvalid(c -> c.setMaxListPages(0), "max-list-pages");
        gcInvalid(c -> c.setMaxResponseBytes(0), "max-response-bytes");
        gcInvalid(c -> c.setMaxResponseBytes(OpenBankingConfig.MAX_RESPONSE_BYTES_LIMIT + 1), "max-response-bytes");
        gcInvalid(c -> c.setRequestTimeout(Duration.ZERO), "request-timeout");
        gcInvalid(c -> c.setMaxCallDuration(Duration.ofSeconds(1)), "max-call-duration");
        gcInvalid(c -> c.setMaxCallDuration(Duration.ofHours(2)), "max-call-duration");
        gcInvalid(c -> c.setMaxOperationDuration(Duration.ofSeconds(1)), "max-operation-duration");
    }

    @Test
    void theRegistryRefusesNoConnectionABadDefaultAndABadStringLimit() {
        assertThatThrownBy(() -> new OpenBankingRegistry(Map.of(), null))
                .hasMessageContaining("No Open Banking connection configured");
        assertThatThrownBy(() -> new OpenBankingRegistry(Map.of("bank", Stubs.gocardless()), "other"))
                .hasMessageContaining("default Open Banking connection 'other'");
        assertThatThrownBy(() -> new OpenBankingRegistry(Map.of("bank", Stubs.gocardless()), null, 4001))
                .hasMessageContaining("string-variable-limit");
        assertThatThrownBy(() -> new OpenBankingRegistry(Map.of("bank", Stubs.gocardless()), null, 0))
                .hasMessageContaining("string-variable-limit");
    }

    @Test
    void theRegistryKeepsAPrivateSnapshotOfTheConfiguration() {
        OpenBankingConfig config = Stubs.gocardless();
        OpenBankingRegistry registry = new OpenBankingRegistry(Map.of("bank", config), null);
        config.setMaxRetries(7);
        assertThat(registry.connection("bank").config().getMaxRetries()).isEqualTo(2);
    }

    @Test
    void anUnknownOrAmbiguousConnectionFailsLoudly() {
        OpenBankingRegistry two = new OpenBankingRegistry(Map.of("a", Stubs.gocardless(), "b", Stubs.tink()), null);
        assertThatThrownBy(() -> two.connection(null)).isInstanceOf(OpenBankingException.class);
        assertThatThrownBy(() -> two.connection("zzz")).hasMessageContaining("Unknown Open Banking connection");
    }

    @Test
    void toStringNeverContainsASecret() {
        assertThat(Stubs.gocardless().toString())
                .doesNotContain(Stubs.SECRET_ID)
                .doesNotContain(Stubs.SECRET_KEY);
        assertThat(Stubs.tink().toString()).doesNotContain(Stubs.CLIENT_SECRET).doesNotContain(Stubs.CLIENT_ID);
    }
}
