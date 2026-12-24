/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/**
 * A push the remote accepted whose confirmation cannot be read (the ERR-9 case): through the connector and
 * through the delegate, in an engine, the process completes, the push is not repeated, and the result
 * variables exist and are null, so an output mapping does not fail.
 */
class GitPushUnreadEngineTest {

    static LocalRemote remote;
    static GitRepositories registry;
    static ProcessEngine engine;

    @TempDir
    static Path tmp;

    @BeforeAll
    static void start() throws Exception {
        remote = LocalRemote.create(Files.createDirectory(tmp.resolve("remote")));
        registry = new GitRepositories(
                Map.of("r", GitTestSupport.localConfig(remote)),
                null,
                tmp.resolve("ws"),
                10,
                Duration.ofHours(1),
                2000,
                (results, branch, tag, commit) -> {
                    throw new IllegalStateException("HOSTILE-unreadable confirmation");
                });
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("git-unread");
        configuration.setJdbcUrl("jdbc:h2:mem:git-unread;DB_CLOSE_DELAY=-1");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
        configuration.getProcessEnginePlugins().add(new GitConnectorPlugin(registry));
        engine = configuration.buildProcessEngine();
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/git-push-unread-connector.bpmn")
                .addClasspathResource("bpmn/git-push-unread-delegate.bpmn")
                .deploy();
    }

    @AfterAll
    static void stop() {
        engine.close();
        registry.close();
    }

    private static HistoricVariableInstance variable(ProcessInstance instance, String name) {
        return engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(name)
                .singleResult();
    }

    private static void assertCompleted(ProcessInstance instance) {
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .finished()
                        .count())
                .isEqualTo(1);
    }

    @Test
    void theConnectorCompletesAndItsMappedResultsAreNull() {
        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("git-push-unread-connector");

        assertCompleted(instance);
        assertThat(remote.file("main", "unread.txt")).isEqualTo("x");
        for (String name : new String[] {"pushedCommit", "pushedUpToDate", "pushedBranch"}) {
            assertThat(variable(instance, name)).as(name).isNotNull();
            assertThat(variable(instance, name).getValue()).as(name).isNull();
        }
    }

    @Test
    void theDelegateCompletesAndItsResultVariablesAreNull() {
        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("git-push-unread-delegate");

        assertCompleted(instance);
        assertThat(remote.file("main", "unread-d.txt")).isEqualTo("y");
        for (String name : new String[] {"pBranch", "pTag", "pCommitId", "pUpToDate"}) {
            assertThat(variable(instance, name)).as(name).isNotNull();
            assertThat(variable(instance, name).getValue()).as(name).isNull();
        }
    }
}
