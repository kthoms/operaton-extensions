/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.git.internal.GitActions;
import io.github.kthoms.operaton.connector.git.internal.GitOperation;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.container.impl.metadata.PropertyHelper;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineConfiguration;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;

/**
 * The shared-engine installation the README documents: {@code bpm-platform.xml} can set only text,
 * number and boolean plugin properties, so the repositories come from a subclass that the container
 * instantiates by its class name.
 */
class GitSharedEnginePluginTest {

    /** The subclass a shared engine registers in {@code bpm-platform.xml}. */
    public static class ReleasesGitPlugin extends GitConnectorPlugin {
        public ReleasesGitPlugin() {
            setRepositories(Map.of("releases", TestRepositories.local()));
        }
    }

    @Test
    void bpmPlatformXmlCannotSetTheRepositoriesProperty() {
        assertThatThrownBy(() ->
                        PropertyHelper.applyProperties(new GitConnectorPlugin(), Map.of("repositories", "releases")))
                .isInstanceOf(ProcessEngineException.class);
    }

    @Test
    void aSubclassRegisteredByClassNameServesTheEngineWithNoOtherProperties() throws Exception {
        ProcessEnginePlugin plugin = (ProcessEnginePlugin) Class.forName(ReleasesGitPlugin.class.getName())
                .getDeclaredConstructor()
                .newInstance();
        PropertyHelper.applyProperties(plugin, Map.of("maxWorkspaces", "3", "workspaceMaxAge", "PT2H"));

        ProcessEngineConfigurationImpl configuration = (ProcessEngineConfigurationImpl)
                ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration()
                        .setProcessEngineName("git-shared-engine")
                        .setJdbcUrl("jdbc:h2:mem:git-shared-engine;DB_CLOSE_DELAY=-1")
                        .setJobExecutorActivate(false);
        configuration.getProcessEnginePlugins().add(plugin);
        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            Map<String, Object> cloned = configuration
                    .getCommandExecutorTxRequired()
                    .execute(context ->
                            GitActions.execute(GitOperation.CLONE, GitRepositories.current(), Map.of(), true));
            assertThat(cloned.get("repository")).isEqualTo("releases");
            assertThat(cloned.get("commitId"))
                    .isEqualTo(TestRepositories.remote().head("main"));
        } finally {
            engine.close();
            ((GitConnectorPlugin) plugin).close();
        }
    }
}
