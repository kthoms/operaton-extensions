/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.awslambda.delegate.LambdaInvokeDelegate;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.delegate.DelegateExecution;

/**
 * A delegate refuses a local variable named like a credential or an endpoint (CFG-12), whatever its case, with a
 * message that names the variable and never its value. The check runs before the registry is used (it is {@code null}).
 */
class LambdaDelegateCredentialInputsTest {

    @ParameterizedTest
    @ValueSource(
            strings = {
                "token",
                "Token",
                "SECRET",
                "Url",
                "password",
                "accessKey",
                "SecretKey",
                "sessionToken",
                "endpoint",
                "Region"
            })
    void aCredentialOrEndpointLocalVariableIsRefusedWhateverItsCase(String name) {
        Map<String, Object> locals = new HashMap<>(Map.of("functionName", "x", name, "do-not-leak-xyz"));
        DelegateExecution execution = (DelegateExecution) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] {DelegateExecution.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getVariablesLocal")) {
                        return locals;
                    }
                    throw new UnsupportedOperationException("not part of this test: " + method.getName());
                });
        assertThatThrownBy(() -> new LambdaInvokeDelegate(null).execute(execution))
                .isInstanceOf(LambdaConnectorException.class)
                .hasMessageContaining("the local variable '" + name + "' is refused as input")
                .hasMessageNotContaining("do-not-leak-xyz");
    }

    @org.junit.jupiter.api.Test
    void aMisspeltParameterFailsTheCall() {
        Map<String, Object> parameters = new HashMap<>(Map.of("functionName", "f", "invocationTyp", "Event"));
        assertThatThrownBy(() -> io.github.kthoms.operaton.connector.awslambda.internal.LambdaInvokeAction.execute(
                        null, parameters))
                .isInstanceOf(LambdaConnectorException.class)
                .hasMessageContaining("lambda-invoke: unknown parameter(s) [invocationTyp]")
                .hasMessageContaining("known: ");
    }
}
