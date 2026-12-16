/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.msgraph.delegate.DriveListDelegate;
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
class DelegateCredentialInputsTest {

    @ParameterizedTest
    @ValueSource(
            strings = {
                "token",
                "Token",
                "SECRET",
                "Url",
                "password",
                "clientSecret",
                "TenantId",
                "refreshToken",
                "baseUrl",
                "Authority",
                "scope"
            })
    void aCredentialOrEndpointLocalVariableIsRefusedWhateverItsCase(String name) {
        Map<String, Object> locals = new HashMap<>(Map.of("path", "x", name, "do-not-leak-xyz"));
        DelegateExecution execution = (DelegateExecution) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] {DelegateExecution.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getVariablesLocal")) {
                        return locals;
                    }
                    throw new UnsupportedOperationException("not part of this test: " + method.getName());
                });
        assertThatThrownBy(() -> new DriveListDelegate(null).execute(execution))
                .isInstanceOf(GraphException.class)
                .hasMessageContaining("the local variable '" + name + "' is refused as input")
                .hasMessageNotContaining("do-not-leak-xyz");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(
            io.github.kthoms.operaton.connector.msgraph.internal.GraphAction.class)
    void aMisspeltParameterFailsEveryOperation(
            io.github.kthoms.operaton.connector.msgraph.internal.GraphAction action) {
        Map<String, Object> parameters = new HashMap<>(Map.of("subjekt", "x"));
        assertThatThrownBy(() -> action.execute(null, parameters))
                .isInstanceOf(GraphException.class)
                .hasMessageContaining(action.id() + ": unknown parameter(s) [subjekt]")
                .hasMessageContaining("known: ");
    }

    @org.junit.jupiter.api.Test
    void aDelegateLeavesAnUnrelatedLocalVariableAlone() {
        io.github.kthoms.operaton.connector.msgraph.internal.GraphAction action =
                io.github.kthoms.operaton.connector.msgraph.internal.GraphAction.DRIVE_LIST;
        org.assertj.core.api.Assertions.assertThat(action.accepted(new HashMap<>(Map.of("maxItems", 5, "orderId", 7))))
                .containsExactly(Map.entry("maxItems", 5));
    }
}
