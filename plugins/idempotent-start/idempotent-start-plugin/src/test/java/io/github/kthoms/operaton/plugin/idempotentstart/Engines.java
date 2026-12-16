/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.plugin.idempotentstart;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import java.util.function.Consumer;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineConfiguration;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;

/** Real embedded engines for the tests: one H2 in-memory database per engine unless a URL is given. */
final class Engines {

    private Engines() {}

    static String h2Url() {
        return "jdbc:h2:mem:idempotent-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1";
    }

    /** An engine on its own H2 database with history "full" and the plugin. */
    static OpenEngine open(IdempotentStartPlugin plugin) {
        return open(plugin, c -> {});
    }

    /** An engine on its own H2 database with history "full", the plugin and further settings. */
    static OpenEngine open(IdempotentStartPlugin plugin, Consumer<ProcessEngineConfigurationImpl> settings) {
        ProcessEngineConfigurationImpl configuration = (ProcessEngineConfigurationImpl)
                ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("idempotent-" + UUID.randomUUID());
        configuration.setJdbcUrl(h2Url());
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        if (plugin != null) {
            configuration.getProcessEnginePlugins().add(plugin);
        }
        settings.accept(configuration);
        return new OpenEngine(configuration.buildProcessEngine());
    }

    static IdempotentStartPlugin plugin(StartRule... rules) {
        IdempotentStartPlugin plugin = new IdempotentStartPlugin();
        for (StartRule rule : rules) {
            plugin.addRule(rule);
        }
        return plugin;
    }

    static void deploy(ProcessEngine engine, BpmnModelInstance... models) {
        var deployment = engine.getRepositoryService().createDeployment();
        for (int i = 0; i < models.length; i++) {
            deployment.addModelInstance("model-" + i + ".bpmn", models[i]);
        }
        deployment.deploy();
    }

    /** Rows of the guard table, read directly. */
    static long guardRows(ProcessEngine engine) {
        ProcessEngineConfigurationImpl configuration =
                (ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration();
        String prefix = configuration.getDatabaseTablePrefix() == null ? "" : configuration.getDatabaseTablePrefix();
        try (Connection c = configuration.getDataSource().getConnection();
                Statement s = c.createStatement();
                ResultSet rs = s.executeQuery("SELECT COUNT(*) FROM " + prefix + GuardTable.NAME)) {
            rs.next();
            return rs.getLong(1);
        } catch (SQLException e) {
            throw new IllegalStateException("cannot count the guard rows", e);
        }
    }

    /** Runs a statement on the engine's database in its own transaction. */
    static void sql(ProcessEngine engine, String sql) {
        ProcessEngineConfigurationImpl configuration =
                (ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration();
        try (Connection c = configuration.getDataSource().getConnection();
                Statement s = c.createStatement()) {
            boolean autoCommit = c.getAutoCommit();
            c.setAutoCommit(true);
            s.execute(sql);
            c.setAutoCommit(autoCommit);
        } catch (SQLException e) {
            throw new IllegalStateException("cannot run " + sql, e);
        }
    }

    /** Closes a process engine at the end of a try-with-resources block. */
    record OpenEngine(ProcessEngine engine) implements AutoCloseable {

        @Override
        public void close() {
            engine.close();
        }
    }
}
