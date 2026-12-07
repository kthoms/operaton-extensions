/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * Failure modes of the connector end to end from BPMN on an embedded engine against the real
 * OpenSSH server: authentication failure, output cap, and hostile arguments and stdin that must
 * reach the server literally.
 */
class SshConnectorAdversarialEngineTest {

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .configurationResource("operaton-adversarial.cfg.xml")
            .build();

    @BeforeAll
    static void container() {
        SshContainerSupport.ensureStarted();
    }

    @BeforeEach
    void deploy() {
        engine.manageDeployment(engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/ssh-adversarial.bpmn")
                .addClasspathResource("bpmn/ssh-delegate-arguments.bpmn")
                .deploy());
    }

    private static ProcessInstance start(String server, String command, List<String> args) {
        return engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "ssh-adversarial", Map.of("server", server, "command", command, "args", args));
    }

    private static Object historic(ProcessInstance instance, String name) {
        return engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(name)
                .singleResult()
                .getValue();
    }

    @Test
    void rejectedCredentialsFailTheTaskWithoutEchoingThePassword() {
        assertThatThrownBy(() -> start("badauth", "true", List.of()))
                .isInstanceOf(SshAuthenticationException.class)
                .hasMessageContaining("Authentication to SSH server 'badauth'")
                .hasMessageNotContaining("not-the-password");
    }

    @Test
    void outputBeyondTheServerCapFailsTheTaskAndKeepsNoPartialOutput() {
        assertThatThrownBy(() -> start("tiny", "head -c 51 /dev/zero | tr '\\0' x", List.of()))
                .isInstanceOfSatisfying(
                        SshOutputTooLargeException.class,
                        e -> assertThat(e.getLimit()).isEqualTo(50))
                .hasMessageContaining("wrote more than 50 bytes to stdout");
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .as("the failed start rolled back")
                .isZero();
    }

    @Test
    void outputExactlyAtTheCapPasses() {
        ProcessInstance instance = start("tiny", "head -c 50 /dev/zero | tr '\\0' x", List.of());

        assertThat((String) historic(instance, "stdout")).hasSize(50);
    }

    @Test
    void hostileArgumentsFromProcessVariablesArriveLiterallyAndNothingRuns() throws Exception {
        SshContainerSupport.exec("sh", "-c", "rm -f /tmp/pwned /tmp/pwned2 /tmp/pwned3; echo keep > /tmp/canary");
        List<String> hostile = List.of(
                "$(touch /tmp/pwned)",
                "`touch /tmp/pwned2`",
                "'; rm -rf /tmp/canary; touch /tmp/pwned3 #",
                "line1\nline2",
                "it's \"quoted\"");

        ProcessInstance instance = start("main", "printf '<%s>'", hostile);

        assertThat(historic(instance, "stdout"))
                .isEqualTo("<$(touch /tmp/pwned)><`touch /tmp/pwned2`>"
                        + "<'; rm -rf /tmp/canary; touch /tmp/pwned3 #><line1\nline2><it's \"quoted\">");
        SshContainerSupport.exec(
                "sh",
                "-c",
                "test ! -e /tmp/pwned && test ! -e /tmp/pwned2 && test ! -e /tmp/pwned3 && test -e /tmp/canary");
    }

    @Test
    void hostileArgumentsThroughTheDelegateArriveLiterallyAndNothingRuns() throws Exception {
        SshContainerSupport.exec(
                "sh", "-c", "rm -f /tmp/pwned-d1 /tmp/pwned-d2 /tmp/pwned-d3; echo keep > /tmp/canary-d");
        List<String> hostile = List.of(
                "$(touch /tmp/pwned-d1)",
                "'; id; '",
                "`touch /tmp/pwned-d2`",
                "x\ntouch /tmp/pwned-d3",
                "'; rm -rf /tmp/canary-d #",
                "-n",
                "");

        ProcessInstance instance =
                engine.getRuntimeService().startProcessInstanceByKey("ssh-delegate-arguments", Map.of("args", hostile));

        StringBuilder expected = new StringBuilder();
        hostile.forEach(argument -> expected.append('<').append(argument).append('>'));
        assertThat(historic(instance, "sshStdout")).isEqualTo(expected.toString());
        assertThat(historic(instance, "sshExitCode")).isEqualTo(0);
        SshContainerSupport.exec(
                "sh",
                "-c",
                "test ! -e /tmp/pwned-d1 && test ! -e /tmp/pwned-d2 && test ! -e /tmp/pwned-d3 && test -e /tmp/canary-d");
    }

    @Test
    void aHostileCommandPartIsTheCallersResponsibilityButArgumentsAreNeverReparsed() {
        // the argument looks like a second command; it is data of printf, not shell syntax
        ProcessInstance instance = start("main", "printf '%s'", List.of("x; echo INJECTED"));

        assertThat(historic(instance, "stdout")).isEqualTo("x; echo INJECTED");
        assertThat(historic(instance, "exitCode")).isEqualTo(0);
    }
}
