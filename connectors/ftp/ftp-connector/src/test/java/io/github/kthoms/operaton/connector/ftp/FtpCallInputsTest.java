/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.ftp.delegate.FtpGetDelegate;
import io.github.kthoms.operaton.connector.ftp.internal.FtpAction;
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
 * refused by name whatever their case (CFG-12). Both checks run before any connection is made, so no server is needed
 * (the registry is {@code null}: reaching it would fail with a NullPointerException instead).
 */
class FtpCallInputsTest {

    @ParameterizedTest
    @EnumSource(FtpAction.class)
    void aMisspeltParameterFailsEveryOperation(FtpAction action) {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("path", "/data/x");
        parameters.put("source", "/data/x");
        parameters.put("target", "/data/y");
        parameters.put("content", "x");
        parameters.put("overwite", false);
        // keep only what this operation accepts, plus the typo
        parameters
                .keySet()
                .removeIf(name ->
                        !name.equals("overwite") && !action.parameterNames().contains(name));
        assertThatThrownBy(() -> action.execute(null, parameters))
                .isInstanceOf(FtpConnectorException.class)
                .hasMessageContaining(action.id() + ": unknown parameter(s) [overwite]")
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
                "Password",
                "passphrase",
                "trustStore",
                "TrustStore",
                "trustStorePassword",
                "security",
                "allowPlainFtp",
                "verifyHostname",
                "passiveMode",
                "host",
                "HOST"
            })
    void aCredentialOrEndpointNameIsRefusedWhateverItsCase(String name) {
        Map<String, Object> parameters = new HashMap<>(Map.of("path", "/data/x", name, "do-not-leak-xyz"));
        assertThatThrownBy(() -> FtpAction.MKDIR.execute(null, parameters))
                .isInstanceOf(FtpConnectorException.class)
                .hasMessageContaining("parameter '" + name + "' is not accepted on a call")
                .hasMessageNotContaining("do-not-leak-xyz");
    }

    @Test
    void aDelegateRefusesACredentialLocalVariableByNameWithoutEchoingItsValue() {
        Map<String, Object> locals = new HashMap<>(Map.of("path", "/data/x", "Token", "do-not-leak-xyz"));
        DelegateExecution execution = (DelegateExecution) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] {DelegateExecution.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getVariablesLocal")) {
                        return locals;
                    }
                    throw new UnsupportedOperationException("not part of this test: " + method.getName());
                });
        assertThatThrownBy(() -> new FtpGetDelegate(null).execute(execution))
                .isInstanceOf(FtpConnectorException.class)
                .hasMessageContaining("parameter 'Token' is not accepted on a call")
                .hasMessageNotContaining("do-not-leak-xyz");
    }

    @Test
    void everyOperationAcceptsItsServerSelector() {
        for (FtpAction action : FtpAction.values()) {
            assertThat(action.parameterNames()).as(action.id()).contains("server");
        }
    }

    /** The documented input names of every operation (README, Connectors): a parameter added to run() must be added here. */
    private static final Map<FtpAction, java.util.Set<String>> DOCUMENTED = Map.of(
            FtpAction.PUT, java.util.Set.of("server", "path", "content", "createParents", "atomic", "overwrite"),
            FtpAction.GET, java.util.Set.of("server", "path", "maxSize", "deleteAfter"),
            FtpAction.LIST, java.util.Set.of("server", "path", "glob", "regex", "depth", "types", "maxEntries"),
            FtpAction.MOVE, java.util.Set.of("server", "source", "target", "createParents", "overwrite"),
            FtpAction.DELETE, java.util.Set.of("server", "path", "recursive", "ignoreMissing"),
            FtpAction.MKDIR, java.util.Set.of("server", "path", "parents"));

    @ParameterizedTest
    @EnumSource(FtpAction.class)
    void theAcceptedParametersAreTheDocumentedOnes(FtpAction action) {
        assertThat(action.parameterNames()).as(action.id()).containsExactlyInAnyOrderElementsOf(DOCUMENTED.get(action));
        String readme;
        try {
            readme = java.nio.file.Files.readString(java.nio.file.Path.of("..", "README.md"));
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        String row = readme.lines()
                .filter(l -> l.startsWith("| `" + action.id() + "`"))
                .findFirst()
                .orElseThrow();
        for (String name : action.parameterNames()) {
            if (!name.equals("server")) {
                assertThat(row).as(action.id() + " README row names " + name).contains("`" + name + "`");
            }
        }
    }

    @Test
    void aDelegateLeavesAnUnrelatedLocalVariableAlone() {
        Map<String, Object> locals = new HashMap<>(Map.of("path", "/data/x", "orderId", 7, "overwite", false));
        assertThat(FtpAction.MKDIR.delegateParameters(locals)).containsExactly(Map.entry("path", "/data/x"));
    }
}
