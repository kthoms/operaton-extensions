/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.processmigration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.processmigration.plan.DeploymentSpec;
import io.github.kthoms.operaton.plugin.processmigration.plan.ProcessDefinitionSpec;
import java.time.ZonedDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

class ProcessDefinitionFinderTest {

    @RegisterExtension
    ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    private ProcessDefinitionFinder finder;
    private Deployment v1;
    private Deployment v2;

    @BeforeEach
    void deployTwoVersions() {
        v1 = Models.deploy(engine, "order-v1", Models.orderV1("tag-1"));
        v2 = Models.deploy(engine, "order-v2", Models.orderV2("tag-2"));
        finder = new ProcessDefinitionFinder(engine.getProcessEngine().getRepositoryService());
    }

    @Test
    void findsByVersionNumber() {
        assertThat(finder.find(ProcessDefinitionSpec.ofVersion("order", 1)).getDeploymentId())
                .isEqualTo(v1.getId());
        assertThat(finder.find(ProcessDefinitionSpec.ofVersion("order", 2)).getDeploymentId())
                .isEqualTo(v2.getId());
    }

    @Test
    void findsByVersionTag() {
        assertThat(finder.find(ProcessDefinitionSpec.ofVersionTag("order", "tag-2"))
                        .getVersion())
                .isEqualTo(2);
    }

    @Test
    void findsTheLatestVersion() {
        assertThat(finder.find(ProcessDefinitionSpec.latest("order")).getVersion())
                .isEqualTo(2);
    }

    @Test
    void findsByDeploymentNameIdAndSource() {
        assertThat(finder.find(spec(DeploymentSpec.builder().name("order-v1").build()))
                        .getVersion())
                .isEqualTo(1);
        assertThat(finder.find(spec(DeploymentSpec.builder().id(v2.getId()).build()))
                        .getVersion())
                .isEqualTo(2);
        assertThatThrownBy(() ->
                        finder.find(spec(DeploymentSpec.builder().source("test").build())))
                .isInstanceOf(ProcessMigrationException.class)
                .hasMessageContaining("2 process definitions match");
    }

    @Test
    void findsByDeploymentTimeWindow() {
        ZonedDateTime now = ZonedDateTime.now();
        assertThat(finder.find(spec(DeploymentSpec.builder()
                                .id(v1.getId())
                                .earliestDeployment(now.minusDays(1))
                                .latestDeployment(now.plusDays(1))
                                .build()))
                        .getVersion())
                .isEqualTo(1);
        assertThatThrownBy(() -> finder.find(spec(DeploymentSpec.builder()
                        .id(v1.getId())
                        .latestDeployment(now.minusDays(1))
                        .build())))
                .isInstanceOf(ProcessMigrationException.class)
                .hasMessageContaining("no process definition matches");
    }

    @Test
    void failsWhenNothingMatches() {
        assertThatThrownBy(() -> finder.find(ProcessDefinitionSpec.ofVersion("order", 9)))
                .isInstanceOf(ProcessMigrationException.class)
                .hasMessageContaining("no process definition matches")
                .hasMessageContaining("version=9");
        assertThatThrownBy(() -> finder.find(ProcessDefinitionSpec.latest("unknown")))
                .isInstanceOf(ProcessMigrationException.class);
    }

    @Test
    void failsWhenTheSpecIsAmbiguous() {
        assertThatThrownBy(() -> finder.find(ProcessDefinitionSpec.builder()
                        .processDefinitionKey("order")
                        .build()))
                .isInstanceOf(ProcessMigrationException.class)
                .hasMessageContaining("2 process definitions match")
                .hasMessageContaining("narrow the spec");
    }

    @Test
    void rejectsInvalidSpecs() {
        assertThatThrownBy(() -> ProcessDefinitionSpec.builder().build()).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ProcessDefinitionSpec.builder()
                        .processDefinitionKey("order")
                        .latest(true)
                        .processDefinitionVersion(1)
                        .build())
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DeploymentSpec.builder().build()).isInstanceOf(IllegalArgumentException.class);
    }

    private static ProcessDefinitionSpec spec(DeploymentSpec deploymentSpec) {
        return ProcessDefinitionSpec.builder()
                .processDefinitionKey("order")
                .deploymentSpec(deploymentSpec)
                .build();
    }
}
