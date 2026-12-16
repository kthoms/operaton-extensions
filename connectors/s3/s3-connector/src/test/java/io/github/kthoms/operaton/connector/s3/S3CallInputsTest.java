/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.s3;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.s3.delegate.S3GetDelegate;
import io.github.kthoms.operaton.connector.s3.internal.S3Action;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.delegate.DelegateExecution;

/**
 * The inputs of a call: a misspelt name fails instead of being ignored (CFG-4), and credentials and endpoints are
 * refused by name whatever their case (CFG-12). Both checks run before the store is looked up, so no S3 is needed
 * (the registry is {@code null}).
 */
class S3CallInputsTest {

    @ParameterizedTest
    @EnumSource(S3Action.class)
    void aMisspeltParameterFailsEveryOperation(S3Action action) {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("key", "k");
        parameters.put("sourceKey", "k");
        parameters.put("targetKey", "k2");
        parameters.put("contentType", "text/plain");
        parameters.put("versoinId", "v1");
        parameters
                .keySet()
                .removeIf(name ->
                        !name.equals("versoinId") && !action.parameterNames().contains(name));
        assertThatThrownBy(() -> action.execute(null, parameters))
                .isInstanceOf(S3ConnectorException.class)
                .hasMessageContaining(action.id() + ": unknown parameter(s) [versoinId]")
                .hasMessageContaining("known: ");
    }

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
                "accessKey",
                "ACCESSKEY",
                "secretKey",
                "sessionToken",
                "endpoint",
                "Region"
            })
    void aCredentialOrEndpointNameIsRefusedWhateverItsCase(String name) {
        Map<String, Object> parameters = new HashMap<>(Map.of("key", "k", name, "do-not-leak-xyz"));
        assertThatThrownBy(() -> S3Action.DELETE.execute(null, parameters))
                .isInstanceOf(S3ConnectorException.class)
                .hasMessageContaining("parameter '" + name + "' is not accepted on a call")
                .hasMessageNotContaining("do-not-leak-xyz");
    }

    @Test
    void aDelegateRefusesACredentialLocalVariableByNameWithoutEchoingItsValue() {
        Map<String, Object> locals = new HashMap<>(Map.of("key", "k", "Token", "do-not-leak-xyz"));
        DelegateExecution execution = (DelegateExecution) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] {DelegateExecution.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getVariablesLocal")) {
                        return locals;
                    }
                    throw new UnsupportedOperationException("not part of this test: " + method.getName());
                });
        assertThatThrownBy(() -> new S3GetDelegate(null).execute(execution))
                .isInstanceOf(S3ConnectorException.class)
                .hasMessageContaining("parameter 'Token' is not accepted on a call")
                .hasMessageNotContaining("do-not-leak-xyz");
    }
}
