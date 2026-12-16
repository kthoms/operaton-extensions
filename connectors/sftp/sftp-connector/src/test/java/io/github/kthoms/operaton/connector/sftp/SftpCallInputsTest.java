/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.sftp.delegate.SftpGetDelegate;
import io.github.kthoms.operaton.connector.sftp.internal.SftpAction;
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
class SftpCallInputsTest {

    @ParameterizedTest
    @EnumSource(SftpAction.class)
    void aMisspeltParameterFailsEveryOperation(SftpAction action) {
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
                .isInstanceOf(SftpConnectorException.class)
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
                "privateKey",
                "PrivateKey",
                "knownHosts",
                "host",
                "HOST"
            })
    void aCredentialOrEndpointNameIsRefusedWhateverItsCase(String name) {
        Map<String, Object> parameters = new HashMap<>(Map.of("path", "/data/x", name, "do-not-leak-xyz"));
        assertThatThrownBy(() -> SftpAction.MKDIR.execute(null, parameters))
                .isInstanceOf(SftpConnectorException.class)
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
        assertThatThrownBy(() -> new SftpGetDelegate(null).execute(execution))
                .isInstanceOf(SftpConnectorException.class)
                .hasMessageContaining("parameter 'Token' is not accepted on a call")
                .hasMessageNotContaining("do-not-leak-xyz");
    }

    @Test
    void everyOperationAcceptsItsServerSelector() {
        for (SftpAction action : SftpAction.values()) {
            assertThat(action.parameterNames()).as(action.id()).contains("server");
        }
    }

    /** The documented input names of every operation (README, Connectors): a parameter added to run() must be added here. */
    private static final Map<SftpAction, java.util.Set<String>> DOCUMENTED = Map.of(
            SftpAction.PUT,
                    java.util.Set.of(
                            "server", "path", "content", "createParents", "atomic", "overwrite", "permissions"),
            SftpAction.GET, java.util.Set.of("server", "path", "maxSize", "deleteAfter"),
            SftpAction.LIST, java.util.Set.of("server", "path", "glob", "regex", "depth", "types", "maxEntries"),
            SftpAction.MOVE, java.util.Set.of("server", "source", "target", "createParents", "overwrite"),
            SftpAction.DELETE, java.util.Set.of("server", "path", "recursive", "ignoreMissing"),
            SftpAction.MKDIR, java.util.Set.of("server", "path", "parents", "permissions"));

    @ParameterizedTest
    @EnumSource(SftpAction.class)
    void theAcceptedParametersAreTheDocumentedOnes(SftpAction action) {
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
        assertThat(SftpAction.MKDIR.delegateParameters(locals)).containsExactly(Map.entry("path", "/data/x"));
    }
}
