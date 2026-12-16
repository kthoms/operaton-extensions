/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.azureblob.internal.AzureBlobAction;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Credentials and endpoints are refused by name whatever their case (CFG-12), before the store is looked up (the
 * registry is {@code null}).
 */
class AzureBlobCredentialInputsTest {

    @ParameterizedTest
    @ValueSource(
            strings = {
                "token",
                "Token",
                "TOKEN",
                "secret",
                "Secret",
                "url",
                "URL",
                "password",
                "accountKey",
                "SASTOKEN",
                "connectionString",
                "clientSecret",
                "endpoint"
            })
    void aCredentialOrEndpointNameIsRefusedWhateverItsCase(String name) {
        Map<String, Object> parameters = new HashMap<>(Map.of("key", "k", name, "do-not-leak-xyz"));
        assertThatThrownBy(() -> AzureBlobAction.DELETE.execute(null, parameters))
                .isInstanceOf(AzureBlobConnectorException.class)
                .hasMessageContaining("parameter '" + name + "' is not accepted on a call")
                .hasMessageNotContaining("do-not-leak-xyz");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(AzureBlobAction.class)
    void aMisspeltParameterFailsEveryOperation(AzureBlobAction action) {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("key", "k");
        parameters.put("sourceKey", "k");
        parameters.put("targetKey", "k2");
        parameters.put("versoinId", "v1");
        parameters
                .keySet()
                .removeIf(name ->
                        !name.equals("versoinId") && !action.parameterNames().contains(name));
        assertThatThrownBy(() -> action.execute(null, parameters))
                .isInstanceOf(AzureBlobConnectorException.class)
                .hasMessageContaining(action.id() + ": unknown parameter(s) [versoinId]")
                .hasMessageContaining("known: ");
    }

    @org.junit.jupiter.api.Test
    void aDelegateLeavesAnUnrelatedLocalVariableAlone() {
        Map<String, Object> locals = new HashMap<>(Map.of("key", "k", "orderId", 7, "versoinId", "v"));
        org.assertj.core.api.Assertions.assertThat(AzureBlobAction.DELETE.delegateParameters(locals))
                .containsExactly(Map.entry("key", "k"));
    }
}
