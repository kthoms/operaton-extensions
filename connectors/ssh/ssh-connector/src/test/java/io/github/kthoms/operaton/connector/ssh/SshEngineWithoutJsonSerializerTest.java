/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/**
 * The class "a remote side effect first, the conversion of the output after it": a command runs on the
 * server before the delegate stores its output. Output longer than the string-variable-limit needs the
 * Spin JSON serializer; on an engine without it, a failure after the command ran would make every job
 * retry run it again. A command whose output cap exceeds the limit is therefore refused before it runs;
 * a command whose cap fits the limit still works.
 */
class SshEngineWithoutJsonSerializerTest {

    static ProcessEngine engine;
    static SshConnectorPlugin plugin;

    @BeforeAll
    static void startEngine() {
        SshContainerSupport.ensureStarted();
        SshServerConfig fitting = TestServers.main();
        fitting.setMaxOutputBytes(2000);
        plugin = new SshConnectorPlugin();
        SshServerConfig oneOver = TestServers.main();
        oneOver.setMaxOutputBytes(2001);
        plugin.setServers(Map.of("main", TestServers.main(), "fitting", fitting, "oneOver", oneOver));
        plugin.setDefaultServer("main");
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("ssh-no-spin");
        configuration.setJdbcUrl("jdbc:h2:mem:ssh-no-spin;DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        configuration.setProcessEnginePlugins(List.of(new ConnectProcessEnginePlugin(), plugin)); // no Spin
        engine = configuration.buildProcessEngine();
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/ssh-delegate-text-no-spin.bpmn")
                .addClasspathResource("bpmn/ssh-delegate-text-no-spin-cap.bpmn")
                .addClasspathResource("bpmn/ssh-delegate-text.bpmn")
                .deploy();
    }

    @AfterAll
    static void stop() {
        engine.close();
        plugin.close();
    }

    @Test
    void aCommandWhoseOutputCapExceedsTheLimitIsRefusedBeforeItRuns() throws Exception {
        String marker = "/tmp/cfg9-ran-" + System.nanoTime();

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "ssh-delegate-text-no-spin", Map.of("command", "touch " + marker, "server", "main")))
                .hasStackTraceContaining("Refused the SSH command before it ran")
                .hasStackTraceContaining("the output cap is 65536 bytes (max-output-bytes)")
                .hasStackTraceContaining("2000 characters of the string-variable-limit")
                .hasStackTraceContaining("operaton-spin-dataformat-json-jackson");
        assertThat(SshContainerSupport.exec("sh", "-c", "test -e " + marker + " && echo ran || echo absent"))
                .as("the server saw no command")
                .isEqualTo("absent\n");
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    void aCommandWhoseOutputCapFitsTheLimitRunsWithoutSpin() {
        // the server "fitting" has max-output-bytes 2000, equal to the limit: no text can need Spin
        var instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "ssh-delegate-text-no-spin", Map.of("command", "echo hi", "server", "fitting"));
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("outStdout")
                        .singleResult()
                        .getValue())
                .isEqualTo("hi\n");
    }

    @Test
    void aCapOneAboveTheLimitIsRefusedBeforeTheCommandRuns() throws Exception {
        // the edge: limit 2000, the server's cap 2001
        String marker = "/tmp/cfg9-ran-edge-" + System.nanoTime();

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "ssh-delegate-text-no-spin", Map.of("command", "touch " + marker, "server", "oneOver")))
                .hasStackTraceContaining("Refused the SSH command before it ran")
                .hasStackTraceContaining("the output cap is 2001 bytes (max-output-bytes)");
        assertThat(SshContainerSupport.exec("sh", "-c", "test -e " + marker + " && echo ran || echo absent"))
                .as("the server saw no command")
                .isEqualTo("absent\n");
    }

    @Test
    void aCallThatLowersTheCapToTheLimitRunsWithoutSpinOnAServerWithTheDefaultCap() {
        // the server "main" has the 65536 default, the call sets maxOutputBytes=2000 (the limit)
        var instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "ssh-delegate-text-no-spin-cap",
                        Map.of("command", "echo hi", "server", "main", "maxOutputBytes", 2000));
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("outStdout")
                        .singleResult()
                        .getValue())
                .isEqualTo("hi\n");
    }

    @Test
    void aCallCapOneAboveTheLimitIsRefusedWithoutSpin() {
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "ssh-delegate-text-no-spin-cap",
                                Map.of("command", "echo hi", "server", "main", "maxOutputBytes", 2001)))
                .hasStackTraceContaining("the output cap is 2001 bytes (max-output-bytes)");
    }
}
