/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.ssh.SshConnectorException;
import io.github.kthoms.operaton.connector.ssh.SshServerConfig;
import io.github.kthoms.operaton.connector.ssh.SshServerRegistry;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Parameter validation of {@code ssh-exec}: every invalid call fails before a connection is opened
 * (the configured server does not exist, so reaching it would fail differently).
 */
class SshExecActionParametersTest {

    private static SshServerRegistry registry;

    @BeforeAll
    static void registry() {
        registry = new SshServerRegistry(Map.of("main", unreachable()), null);
    }

    private static SshServerConfig unreachable() {
        SshServerConfig config = new SshServerConfig();
        config.setHost("unreachable.invalid");
        config.setUsername("u");
        config.setPassword("p");
        config.setHostKeyFingerprint("SHA256:nFc1IDLkUNJYCtbPpd3+B5bJY7u/7b1IeVn6MSpf6aU");
        config.setConnectTimeout(java.time.Duration.ofSeconds(5));
        return config;
    }

    @AfterAll
    static void close() {
        registry.close();
    }

    private static void assertRefused(Map<String, Object> parameters, String message) {
        Map<String, Object> withCommand = new HashMap<>(parameters);
        withCommand.putIfAbsent("command", "true");
        assertThatThrownBy(() -> SshExecAction.execute(registry, withCommand, true))
                .isInstanceOf(SshConnectorException.class)
                .hasMessageStartingWith("ssh-exec: ")
                .hasMessageContaining(message);
    }

    @Test
    void refusesInvalidParametersBeforeConnecting() {
        assertRefused(Map.of("command", " "), "parameter 'command' is required");
        assertRefused(Map.of("onExitFailure", "ignore"), "must be fail, bpmn-error or return, was 'ignore'");
        assertRefused(Map.of("successExitCodes", "0,x"), "parameter 'successExitCodes' must be whole numbers");
        assertRefused(Map.of("timeout", "soon"), "parameter 'timeout' must be an ISO-8601 duration");
        assertRefused(Map.of("maxOutputBytes", "lots"), "parameter 'maxOutputBytes' must be a whole number");
        assertRefused(Map.of("maxOutputBytes", 1L << 40), "parameter 'maxOutputBytes' must be an int");
        assertRefused(Map.of("maxOutputBytes", 1.5), "parameter 'maxOutputBytes' must be a whole number, was '1.5'");
        assertRefused(Map.of("maxOutputBytes", Double.NaN), "parameter 'maxOutputBytes' must be a whole number");
        assertRefused(
                Map.of("timeout", 1.5), "parameter 'timeout' must be an ISO-8601 duration (PT15M) or a whole number");
        assertRefused(Map.of("timeout", 0.9f), "parameter 'timeout' must be an ISO-8601 duration");
        assertRefused(Map.of("successExitCodes", 1.5), "parameter 'successExitCodes' must be whole numbers");
        assertRefused(
                Map.of("successExitCodes", List.of(0, 1.5)), "parameter 'successExitCodes' must be whole numbers");
        assertRefused(
                Map.of("successExitCodes", List.of(0, new BigDecimal("2.25"))),
                "parameter 'successExitCodes' must be whole numbers");
        assertRefused(
                Map.of("successExitCodes", List.of(1L << 40)), "parameter 'successExitCodes' must be whole numbers");
        assertRefused(Map.of("stdin", 42), "parameter 'stdin' must be text or a byte array, was a Integer");
        assertRefused(Map.of("arguments", Arrays.asList("a", null)), "has a null element at index 1");
        assertRefused(Map.of("privateKey", "-----BEGIN"), "parameter 'privateKey' is not accepted on a call");
        assertThatThrownBy(() -> SshExecAction.execute(registry, Map.of("server", "db", "command", "true"), true))
                .isInstanceOf(SshConnectorException.class)
                .hasMessage("Unknown SSH server 'db'; configured servers: [main]");
    }

    @Test
    void aCallCannotRaiseTheOutputCapAboveTheServersCap() {
        assertThatThrownBy(
                        () -> SshExecAction.execute(registry, Map.of("command", "true", "maxOutputBytes", 65537), true))
                .isInstanceOf(SshConnectorException.class)
                .hasMessageContaining("maxOutputBytes 65537 exceeds the max-output-bytes 65536");
        // the connector's output reaches variables only through output mappings: an explicit cap above the
        // string-variable-limit (2000) is refused before the command runs, never lowered silently (ERR-3, ERR-6)
        for (int cap : new int[] {65536, 4001, 2001}) {
            assertThatThrownBy(() ->
                            SshExecAction.execute(registry, Map.of("command", "true", "maxOutputBytes", cap), true))
                    .isInstanceOf(SshConnectorException.class)
                    .hasMessageContaining("parameter 'maxOutputBytes' is " + cap)
                    .hasMessageContaining("string-variable-limit of 2000")
                    .hasMessageContaining("Use the delegate (sshExecDelegate)");
        }
        // the limit itself passes the check and fails only at the unreachable host
        assertThatThrownBy(
                        () -> SshExecAction.execute(registry, Map.of("command", "true", "maxOutputBytes", 2000), true))
                .hasMessageStartingWith("Cannot connect to SSH server 'main'");
        // without a call cap the server's default is lowered silently (documented) and the call proceeds
        assertThatThrownBy(() -> SshExecAction.execute(registry, Map.of("command", "true"), true))
                .hasMessageStartingWith("Cannot connect to SSH server 'main'");
    }

    @Test
    void acceptsWholeNumbersOfAnyNumericType() {
        SshParams params = new SshParams(
                "ssh-exec",
                Map.of(
                        "double",
                        2.0,
                        "decimal",
                        new BigDecimal("3.00"),
                        "seconds",
                        90.0,
                        "codes",
                        List.of(0, 1.0, new BigDecimal("2"))));

        assertThat(params.intValue("double")).isEqualTo(2);
        assertThat(params.intValue("decimal")).isEqualTo(3);
        assertThat(params.duration("seconds")).isEqualTo(Duration.ofSeconds(90));
        assertThat(params.intList("codes")).containsExactly(0, 1, 2);
    }

    @Test
    void parsesTypedValues() {
        SshParams params = new SshParams(
                "ssh-exec",
                Map.of(
                        "codes", List.of(0, 2L, "3"),
                        "text", "0, 1",
                        "seconds", 90,
                        "iso", "PT2M",
                        "single", "one argument",
                        "array", new Object[] {"a", 1},
                        "stdin", "grüß"));

        assertThat(params.intList("codes")).containsExactly(0, 2, 3);
        assertThat(params.intList("text")).containsExactly(0, 1);
        assertThat(params.duration("seconds")).isEqualTo(Duration.ofSeconds(90));
        assertThat(params.duration("iso")).isEqualTo(Duration.ofMinutes(2));
        assertThat(params.arguments("single")).containsExactly("one argument");
        assertThat(params.arguments("array")).containsExactly("a", "1");
        assertThat(params.arguments("absent")).isEmpty();
        assertThat(params.bytes("stdin")).isEqualTo("grüß".getBytes(StandardCharsets.UTF_8));
        assertThat(params.bytes("absent")).isEmpty();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(
            strings = {
                "password",
                "Password",
                "PASSWORD",
                "token",
                "Token",
                "secret",
                "SECRET",
                "url",
                "Url",
                "privateKey",
                "PRIVATEKEY"
            })
    void aCredentialOrEndpointNameIsRefusedWhateverItsCaseAndNeverEchoesItsValue(String name) {
        Map<String, Object> parameters = new HashMap<>(Map.of("command", "true", name, "do-not-leak-xyz"));
        // strict (connector) and not strict (delegate) alike
        for (boolean strict : new boolean[] {true, false}) {
            assertThatThrownBy(() -> SshExecAction.execute(registry, parameters, strict))
                    .isInstanceOf(SshConnectorException.class)
                    .hasMessageContaining("parameter '" + name + "' is not accepted on a call")
                    .hasMessageNotContaining("do-not-leak-xyz");
        }
    }
}
