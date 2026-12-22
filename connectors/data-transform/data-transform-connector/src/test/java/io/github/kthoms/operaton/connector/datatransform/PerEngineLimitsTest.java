/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform;

import static io.github.kthoms.operaton.connector.datatransform.Models.connector;
import static io.github.kthoms.operaton.connector.datatransform.Models.inputs;
import static io.github.kthoms.operaton.connector.datatransform.Models.literal;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.connect.ConnectorRequestException;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/**
 * Two engines in one JVM share the one {@code data-transform} connector instance of the Connect SPI, but every engine
 * keeps the limits of its own plugin: the engine that started last does not win.
 */
class PerEngineLimitsTest {

    private static ProcessEngine strict;
    private static ProcessEngine lenient;
    private static ProcessEngine withoutPlugin;

    private static ProcessEngine build(String name, DataTransformConnectorPlugin plugin) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setBeans(new HashMap<>());
        configuration.setProcessEnginePlugins(
                plugin == null
                        ? List.of(new ConnectProcessEnginePlugin())
                        : List.of(new ConnectProcessEnginePlugin(), plugin));
        ProcessEngine engine = configuration.buildProcessEngine();
        engine.getRepositoryService()
                .createDeployment()
                .addString(
                        "echo.bpmn",
                        connector(
                                "echo",
                                inputs(
                                        "operation", "JSONATA",
                                        "input", literal("{\"a\": \"0123456789\"}"),
                                        "expression", "a",
                                        "resultVariable", "echoed"),
                                inputs()))
                .deploy();
        return engine;
    }

    @BeforeAll
    static void startEngines() {
        DataTransformConnectorPlugin small = new DataTransformConnectorPlugin();
        small.setMaxOutputBytes(5);
        DataTransformConnectorPlugin big = new DataTransformConnectorPlugin();
        big.setMaxOutputBytes(1000);
        // the lenient engine starts last
        strict = build("data-transform-strict", small);
        lenient = build("data-transform-lenient", big);
        withoutPlugin = build("data-transform-plain", null);
    }

    @AfterAll
    static void stopEngines() {
        strict.close();
        lenient.close();
        withoutPlugin.close();
    }

    private static ProcessInstance start(ProcessEngine engine) {
        return engine.getRuntimeService().startProcessInstanceByKey("echo");
    }

    @Test
    void everyEngineAppliesTheLimitsOfItsOwnPlugin() {
        assertThatThrownBy(() -> start(strict))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining("larger than the limit of 5 bytes (maxOutputSize)");
        ProcessInstance ok = start(lenient);
        // and again, in the other order
        assertThatThrownBy(() -> start(strict)).isInstanceOf(ConnectorRequestException.class);
        start(lenient);

        assertThat(lenient.getRuntimeService().getVariable(ok.getId(), "echoed"))
                .isEqualTo("0123456789");
    }

    @Test
    void anEngineWithoutThePluginUsesTheDefaultLimits() {
        ProcessInstance instance = start(withoutPlugin);

        assertThat(withoutPlugin.getRuntimeService().getVariable(instance.getId(), "echoed"))
                .isEqualTo("0123456789");
    }
}
