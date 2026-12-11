/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.notion.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.notion.NotionPlugin;
import io.github.kthoms.operaton.connector.notion.NotionRegistry;
import io.github.kthoms.operaton.connector.notion.NotionWorkspaceConfig;
import io.github.kthoms.operaton.connector.notion.delegate.NotionDelegate;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class NotionAutoConfigurationTest {

    private static final String PREFIX = "operaton.extensions.connector.notion.";

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(NotionAutoConfiguration.class));

    @Test
    void bindsWorkspacesAndRegistersPluginAndDelegate() {
        runner.withPropertyValues(
                        PREFIX + "default-workspace=team",
                        PREFIX + "workspaces.team.token=secret_s3cr3t",
                        PREFIX + "workspaces.team.base-url=https://notion.example.com/",
                        PREFIX + "workspaces.team.notion-version=2022-06-28",
                        PREFIX + "workspaces.team.max-retries=1",
                        PREFIX + "workspaces.team.max-call-duration=235s",
                        PREFIX + "workspaces.team.retry-unsafe-operations=true",
                        PREFIX + "workspaces.team.string-variable-limit=4000",
                        PREFIX + "workspaces.team.page-size=50",
                        PREFIX + "workspaces.team.max-query-records=500",
                        PREFIX + "workspaces.team.job-lock-time=PT6M",
                        PREFIX + "workspaces.other.token=secret_other")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(NotionPlugin.class).hasSingleBean(NotionDelegate.class);
                    NotionRegistry registry = context.getBean(NotionRegistry.class);
                    assertThat(registry.workspace(null).name()).isEqualTo("team");
                    assertThat(registry.names()).containsExactly("team", "other");
                    NotionWorkspaceConfig team = context.getBean(NotionProperties.class)
                            .getWorkspaces()
                            .get("team");
                    assertThat(team.getBaseUrl()).isEqualTo("https://notion.example.com");
                    assertThat(team.getNotionVersion()).isEqualTo("2022-06-28");
                    assertThat(team.getMaxRetries()).isEqualTo(1);
                    assertThat(team.getMaxCallDuration()).isEqualTo(Duration.ofSeconds(235));
                    assertThat(team.isRetryUnsafeOperations()).isTrue();
                    assertThat(team.getStringVariableLimit()).isEqualTo(4000);
                    assertThat(team.getPageSize()).isEqualTo(50);
                    assertThat(team.getMaxQueryRecords()).isEqualTo(500);
                    assertThat(team.getJobLockTime()).isEqualTo(Duration.ofMinutes(6));
                    NotionWorkspaceConfig other = context.getBean(NotionProperties.class)
                            .getWorkspaces()
                            .get("other");
                    assertThat(other.getBaseUrl()).isEqualTo(NotionWorkspaceConfig.DEFAULT_BASE_URL);
                    assertThat(other.getNotionVersion()).isEqualTo(NotionWorkspaceConfig.DEFAULT_NOTION_VERSION);
                    assertThat(other.getStringVariableLimit()).isEqualTo(2000);
                    assertThat(team.toString()).doesNotContain("s3cr3t");
                });
    }

    @Test
    void refusesToStartWithAStringVariableLimitAbove4000() {
        runner.withPropertyValues(
                        PREFIX + "workspaces.a.token=secret_a", PREFIX + "workspaces.a.string-variable-limit=4001")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("string-variable-limit must be between 1 and 4000"));
    }

    @Test
    void refusesToStartWithoutWorkspaces() {
        runner.run(context ->
                assertThat(context).hasFailed().getFailure().hasStackTraceContaining("No Notion workspace configured"));
    }

    @Test
    void refusesToStartWithoutAToken() {
        runner.withPropertyValues(PREFIX + "workspaces.a.notion-version=2022-06-28")
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasStackTraceContaining("token is required"));
    }

    @Test
    void canBeSwitchedOff() {
        runner.withPropertyValues(PREFIX + "enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(NotionRegistry.class));
    }
}
