/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.git.GitConnectorPlugin;
import io.github.kthoms.operaton.connector.git.GitRepositories;
import io.github.kthoms.operaton.connector.git.delegate.GitDelegate;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class GitConnectorAutoConfigurationTest {

    private static final String P = "operaton.extensions.connector.git.";
    private static final String R = P + "repositories.releases.";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(GitConnectorAutoConfiguration.class));

    private static String[] repository() {
        return new String[] {
            R + "url=https://git.example/ops/releases.git",
            R + "username=ci-bot",
            R + "token=throwaway-token",
            R + "author-name=Release Bot",
            R + "author-email=release-bot@example.com",
            R + "timeout=PT10S",
            R + "operation-timeout=PT2M",
            R + "clone-depth=10",
            R + "max-clone-depth=20",
            R + "max-clone-bytes=2097152",
            R + "max-files=500",
            R + "max-file-bytes=65536",
            R + "max-log-entries=50",
            R + "max-message-length=1024",
            P + "max-workspaces=7",
            P + "workspace-max-age=PT2H",
            P + "string-variable-limit=4000"
        };
    }

    @Test
    void bindsTheRepositoryAndRegistersRegistryPluginAndDelegate(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path tmp) {
        runner.withPropertyValues(repository())
                .withPropertyValues(P + "workspace-directory=" + tmp)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context)
                            .hasSingleBean(GitRepositories.class)
                            .hasSingleBean(GitConnectorPlugin.class)
                            .hasSingleBean(GitDelegate.class);
                    assertThat(context).hasBean("gitDelegate");
                    GitRepositories registry = context.getBean(GitRepositories.class);
                    var settings = registry.repository(null).settings();
                    assertThat(registry.repository(null).name()).isEqualTo("releases");
                    assertThat(settings.tokenAuthentication()).isTrue();
                    assertThat(settings.timeout()).isEqualTo(Duration.ofSeconds(10));
                    assertThat(settings.operationTimeout()).isEqualTo(Duration.ofMinutes(2));
                    assertThat(settings.cloneDepth()).isEqualTo(10);
                    assertThat(settings.maxCloneDepth()).isEqualTo(20);
                    assertThat(settings.maxCloneBytes()).isEqualTo(2_097_152L);
                    assertThat(settings.maxFiles()).isEqualTo(500);
                    assertThat(settings.maxFileBytes()).isEqualTo(65_536);
                    assertThat(settings.maxLogEntries()).isEqualTo(50);
                    assertThat(settings.maxMessageLength()).isEqualTo(1024);
                    assertThat(registry.stringVariableLimit()).isEqualTo(4000);
                    assertThat(registry.workspaces().root().toRealPath()).isEqualTo(tmp.toRealPath());
                });
    }

    @Test
    void theDefaultsApplyWhenOnlyTheUrlIsSet() {
        runner.withPropertyValues(R + "url=https://git.example/ops/releases.git")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    GitRepositories registry = context.getBean(GitRepositories.class);
                    var settings = registry.repository(null).settings();
                    assertThat(settings.timeout()).isEqualTo(Duration.ofSeconds(30));
                    assertThat(settings.cloneDepth()).isEqualTo(50);
                    assertThat(registry.stringVariableLimit()).isEqualTo(2000);
                    assertThat(settings.tokenAuthentication()).isFalse();
                });
    }

    @Test
    void refusesToStartWithoutRepositories() {
        runner.run(context ->
                assertThat(context).hasFailed().getFailure().hasStackTraceContaining("at least one Git repository"));
    }

    @Test
    void refusesToStartWithAPlainHttpRemote() {
        runner.withPropertyValues(R + "url=http://git.example/ops/releases.git")
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasStackTraceContaining("repository 'releases'"));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void aStringVariableLimitOutsideOneTo4000StopsTheApplication(int limit) {
        runner.withPropertyValues(R + "url=https://git.example/ops/releases.git", P + "string-variable-limit=" + limit)
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasStackTraceContaining("string-variable-limit"));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1001})
    void aWorkspaceCapOutsideOneTo1000StopsTheApplication(int cap) {
        runner.withPropertyValues(R + "url=https://git.example/ops/releases.git", P + "max-workspaces=" + cap)
                .run(context -> assertThat(context).hasFailed().getFailure().hasStackTraceContaining("max-workspaces"));
    }

    @Test
    void theSecretsAreNotInTheFailureOfAnInvalidRepository() {
        runner.withPropertyValues(
                        R + "url=https://git.example/ops/releases.git",
                        R + "token=SECRET-TOKEN-VALUE",
                        R + "max-files=0")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasStackTraceContaining("max-files");
                    for (Throwable t = context.getStartupFailure(); t != null; t = t.getCause()) {
                        assertThat(String.valueOf(t.getMessage())).doesNotContain("SECRET-TOKEN-VALUE");
                    }
                });
    }

    @Test
    void canBeDisabled() {
        runner.withPropertyValues(P + "enabled=false")
                .run(context -> assertThat(context)
                        .doesNotHaveBean(GitConnectorPlugin.class)
                        .doesNotHaveBean(GitRepositories.class));
    }

    @Test
    void thePluginFromTheContextServesAnEmbeddedEngine(@org.junit.jupiter.api.io.TempDir java.nio.file.Path tmp)
            throws Exception {
        java.nio.file.Path bare = tmp.resolve("remote.git");
        try (var ignored = org.eclipse.jgit.api.Git.init()
                .setBare(true)
                .setDirectory(bare.toFile())
                .setInitialBranch("main")
                .call()) {
            // an empty bare repository is seeded below
        }
        java.nio.file.Path seed = tmp.resolve("seed");
        try (var git = org.eclipse.jgit.api.Git.init()
                .setDirectory(seed.toFile())
                .setInitialBranch("main")
                .call()) {
            java.nio.file.Files.writeString(seed.resolve("README.md"), "# seed\n");
            git.add().addFilepattern(".").call();
            git.commit()
                    .setMessage("Seed")
                    .setAuthor("A", "a@example.com")
                    .setCommitter("A", "a@example.com")
                    .setSign(false)
                    .call();
            git.push().setRemote(bare.toUri().toString()).add("main").call();
        }
        runner.withPropertyValues(
                        R + "url=" + bare.toUri().toString().replaceAll("/$", ""),
                        R + "allow-local-remote=true",
                        P + "workspace-directory=" + tmp.resolve("workspaces"))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var configuration =
                            new org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration();
                    configuration.setProcessEngineName("git-starter-test");
                    configuration.setJdbcUrl("jdbc:h2:mem:git-starter-test;DB_CLOSE_DELAY=-1");
                    configuration.setDatabaseSchemaUpdate("true");
                    configuration.setJobExecutorActivate(false);
                    configuration.getProcessEnginePlugins().add(context.getBean(GitConnectorPlugin.class));
                    var engine = configuration.buildProcessEngine();
                    try {
                        engine.getRepositoryService()
                                .createDeployment()
                                .addClasspathResource("bpmn/git-starter-clone.bpmn")
                                .deploy();
                        var instance = engine.getRuntimeService().startProcessInstanceByKey("git-starter-clone");
                        var workspace = engine.getHistoryService()
                                .createHistoricVariableInstanceQuery()
                                .processInstanceId(instance.getId())
                                .variableName("cloneWorkspace")
                                .singleResult();
                        assertThat((String) workspace.getValue()).matches("ws-[0-9a-f]{32}");
                        assertThat(java.nio.file.Files.readString(tmp.resolve("workspaces")
                                        .resolve((String) workspace.getValue())
                                        .resolve("work/README.md")))
                                .isEqualTo("# seed\n");
                    } finally {
                        engine.close();
                    }
                });
    }
}
