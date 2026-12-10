/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet;

import static io.github.kthoms.operaton.connector.spreadsheet.SheetFiles.fixture;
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
import org.operaton.bpm.engine.variable.value.FileValue;
import org.operaton.connect.ConnectorRequestException;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/**
 * Two engines in one JVM share the one {@code spreadsheet} connector instance of the Connect SPI, but every engine
 * keeps the limits of its own plugin: the engine that started last does not win.
 */
class PerEngineLimitsTest {

    private static ProcessEngine strict;
    private static ProcessEngine lenient;
    private static ProcessEngine withoutPlugin;

    private static ProcessEngine build(String name, SpreadsheetConnectorPlugin plugin) {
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
                .addClasspathResource("bpmn/read-connector.bpmn")
                .deploy();
        return engine;
    }

    @BeforeAll
    static void startEngines() {
        SpreadsheetConnectorPlugin small = new SpreadsheetConnectorPlugin();
        small.setMaxRows(2);
        SpreadsheetConnectorPlugin big = new SpreadsheetConnectorPlugin();
        big.setMaxRows(1000);
        // the lenient engine starts last
        strict = build("spreadsheet-strict", small);
        lenient = build("spreadsheet-lenient", big);
        withoutPlugin = build("spreadsheet-plain", null);
    }

    @AfterAll
    static void stopEngines() {
        strict.close();
        lenient.close();
        withoutPlugin.close();
    }

    private static void start(ProcessEngine engine) {
        FileValue upload = Variables.fileValue("products.csv")
                .file(fixture("products.csv"))
                .create();
        engine.getRuntimeService()
                .startProcessInstanceByKey("read-connector", Variables.putValueTyped("upload", upload));
    }

    @Test
    void everyEngineAppliesTheLimitsOfItsOwnPlugin() {
        assertThatThrownBy(() -> start(strict))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining("The document has more than 2 rows (maxRows)");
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
