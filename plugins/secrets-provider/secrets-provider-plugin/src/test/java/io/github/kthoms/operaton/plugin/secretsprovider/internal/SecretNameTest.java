/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.secretsprovider.SecretsProviderException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SecretNameTest {

    @ParameterizedTest
    @ValueSource(strings = {"token", "crm/api-token", "a/b/c.d_e-f", "A1", "v2.key"})
    void acceptsNamesOfTheAllowedCharacters(String name) {
        assertThat(SecretName.parse(name).value()).isEqualTo(name);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "/crm",
                "crm/",
                "crm//token",
                "../etc/passwd",
                "crm/../x",
                "./x",
                "crm token",
                "crm?x=1",
                "crm#key",
                "crm%2Ftoken",
                "crm\\token",
                "ümlaut"
            })
    void refusesEverythingElse(String name) {
        assertThatThrownBy(() -> SecretName.parse(name))
                .isInstanceOf(SecretsProviderException.class)
                .hasMessageStartingWith("Invalid secret name");
    }

    @Test
    void refusesNullAndOverlongNames() {
        assertThatThrownBy(() -> SecretName.parse(null)).hasMessageContaining("got null");
        assertThat(SecretName.parse("a".repeat(SecretName.MAX_LENGTH)).value()).hasSize(256);
        assertThatThrownBy(() -> SecretName.parse("a".repeat(SecretName.MAX_LENGTH + 1)))
                .hasMessageContaining("longer than 256 characters (257)");
    }

    @Test
    void mapsToAnEnvironmentVariable() {
        assertThat(SecretName.parse("crm/api-token").environmentVariable("OPERATON_SECRET_"))
                .isEqualTo("OPERATON_SECRET_CRM_API_TOKEN");
        assertThat(SecretName.parse("db.prod/pass_word").environmentVariable("APP_"))
                .isEqualTo("APP_DB_PROD_PASS_WORD");
        assertThat(SecretName.parse("crm/api-token").segments()).containsExactly("crm", "api-token");
    }

    @Test
    void anInvalidNameIsShownWithoutControlCharactersAndShortened() {
        assertThatThrownBy(() -> SecretName.parse("crm\nFAKE LOG LINE"))
                .hasMessageStartingWith("Invalid secret name 'crm?FAKE LOG LINE'");
        assertThatThrownBy(() -> SecretName.parse("x ".repeat(100))).hasMessageContaining("...'");
    }
}
