/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.secretsprovider.SecretsProviderException;
import java.util.Map;
import org.junit.jupiter.api.Test;

class EnvironmentSecretProviderTest {

    private final Map<String, String> env =
            Map.of("APP_CRM_API_TOKEN", "t-1", "APP_EMPTY", "", "DATABASE_PASSWORD", "db-secret");
    private final EnvironmentSecretProvider provider = new EnvironmentSecretProvider("APP_", env::get);

    @Test
    void readsThePrefixedVariable() {
        SecretProvider.Lookup lookup = provider.lookup(SecretName.parse("crm/api-token"));
        assertThat(lookup.isFound()).isTrue();
        assertThat(lookup.value()).isEqualTo("t-1");
        assertThat(lookup.toString()).isEqualTo("Lookup[found]");
    }

    @Test
    void aMissingVariableIsNotFoundAndNamesTheVariable() {
        SecretProvider.Lookup lookup = provider.lookup(SecretName.parse("crm/other"));
        assertThat(lookup.isFound()).isFalse();
        assertThat(lookup.missingReason()).isEqualTo("environment variable APP_CRM_OTHER is not set");
    }

    @Test
    void variablesWithoutThePrefixAreNotReachable() {
        assertThat(provider.lookup(SecretName.parse("database/password")).isFound())
                .isFalse();
    }

    @Test
    void anEmptyVariableFails() {
        assertThatThrownBy(() -> provider.lookup(SecretName.parse("empty")))
                .isInstanceOf(SecretsProviderException.class)
                .hasMessage("Secret 'empty': the environment variable APP_EMPTY is set but empty");
    }

    @Test
    void aBlankPrefixIsRefused() {
        assertThatThrownBy(() -> new EnvironmentSecretProvider(" ", env::get))
                .hasMessageStartingWith("environmentPrefix must not be blank");
        assertThatThrownBy(() -> new EnvironmentSecretProvider(null, env::get))
                .hasMessageStartingWith("environmentPrefix must not be blank");
    }
}
