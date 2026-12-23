/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022;

import static io.github.kthoms.operaton.connector.iso20022.Samples.fixture;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.connect.ConnectorRequestException;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/**
 * Two engines in one JVM share the one {@code iso20022} connector instance of the Connect SPI, but every engine keeps
 * the limits of its own plugin: the engine that started last does not win.
 */
class PerEngineLimitsTest {

    private static ProcessEngine strict;
    private static ProcessEngine lenient;
    private static ProcessEngine withoutPlugin;

    private static ProcessEngine build(String name, Iso20022ConnectorPlugin plugin) {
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
                .addClasspathResource("bpmn/parse-connector.bpmn")
                .deploy();
        return engine;
    }

    @BeforeAll
    static void startEngines() {
        Iso20022ConnectorPlugin small = new Iso20022ConnectorPlugin();
        small.setMaxEntries(2);
        Iso20022ConnectorPlugin big = new Iso20022ConnectorPlugin();
        big.setMaxEntries(1000);
        // the lenient engine starts last
        strict = build("iso20022-strict", small);
        lenient = build("iso20022-lenient", big);
        withoutPlugin = build("iso20022-plain", null);
    }

    @AfterAll
    static void stopEngines() {
        strict.close();
        lenient.close();
        withoutPlugin.close();
    }

    private static void start(ProcessEngine engine) {
        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "parse-connector",
                        Variables.putValueTyped(
                                "statement",
                                Variables.fileValue("s.xml")
                                        .file(fixture("camt053-month-end.xml"))
                                        .create()));
    }

    @Test
    void everyEngineAppliesTheLimitsOfItsOwnPlugin() {
        assertThatThrownBy(() -> start(strict))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining("more Ntry elements than the limit of 2 (maxEntries)");
        start(lenient);
        // and again, in the other order
        assertThatThrownBy(() -> start(strict)).isInstanceOf(ConnectorRequestException.class);
        start(lenient);
    }

    @Test
    void anEngineWithoutThePluginUsesTheDefaultLimits() {
        assertThatCode(() -> start(withoutPlugin)).doesNotThrowAnyException();
    }
}
