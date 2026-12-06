/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.plugin.bpmnlint.BpmnLintException;
import io.github.kthoms.operaton.plugin.bpmnlint.BpmnLinter;
import io.github.kthoms.operaton.plugin.bpmnlint.Finding;
import io.github.kthoms.operaton.plugin.bpmnlint.LintReport;
import io.github.kthoms.operaton.plugin.bpmnlint.Severity;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RepositoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.repository.ProcessDefinition;
import org.operaton.bpm.engine.task.Task;
import org.operaton.bpm.engine.variable.Variables;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.core.io.ClassPathResource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** A claim intake model goes through the deployment pipeline: a draft is rejected, the fixed model is deployed and run. */
@SpringBootTest
@Testcontainers
class ExampleApplicationIT {

    private static final String DRAFT = "drafts/claim-intake-draft.bpmn";
    private static final String FIXED = "bpmn/claim-intake.bpmn";

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired
    DeploymentPipeline pipeline;

    @Autowired
    RepositoryService repositoryService;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    private long definitionVersions() {
        return repositoryService
                .createProcessDefinitionQuery()
                .processDefinitionKey("claim-intake")
                .count();
    }

    private String endEventOf(String instanceId) {
        List<HistoricActivityInstance> ends = historyService
                .createHistoricActivityInstanceQuery()
                .processInstanceId(instanceId)
                .activityType("noneEndEvent")
                .list();
        assertThat(ends).hasSize(1);
        return ends.get(0).getActivityId();
    }

    private String runClaim(boolean covered) {
        String instanceId =
                runtimeService.startProcessInstanceByKey("claim-intake").getId();
        // 'Register claim' is asyncBefore: the job executor runs it, then the instance waits in 'Assess claim'
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(taskService
                                .createTaskQuery()
                                .processInstanceId(instanceId)
                                .count())
                        .isEqualTo(1));
        Task task = taskService.createTaskQuery().processInstanceId(instanceId).singleResult();
        assertThat(taskService
                        .createTaskQuery()
                        .taskCandidateGroup("adjusters")
                        .processInstanceId(instanceId)
                        .count())
                .isEqualTo(1);
        taskService.complete(task.getId(), Variables.createVariables().putValue("covered", covered));
        return instanceId;
    }

    @Test
    void theFixedModelIsDeployedAtStartup() {
        ProcessDefinition definition = repositoryService
                .createProcessDefinitionQuery()
                .processDefinitionKey("claim-intake")
                .orderByProcessDefinitionVersion()
                .asc()
                .list()
                .get(0);

        assertThat(definition.getVersion()).isEqualTo(1);
        assertThat(definition.getResourceName()).isEqualTo("claim-intake.bpmn");
        assertThat(definition.getHistoryTimeToLive()).isEqualTo(180);
    }

    @Test
    void theDraftIsRejectedWithAPreciseReportAndNothingIsDeployed() {
        long versionsBefore = definitionVersions();
        long deploymentsBefore = repositoryService.createDeploymentQuery().count();

        assertThatThrownBy(() -> pipeline.deploy(DRAFT))
                .isInstanceOf(BpmnLintException.class)
                .hasMessageContaining("4 error(s), 3 warning(s)")
                .satisfies(e -> {
                    LintReport report = ((BpmnLintException) e).getReport();
                    assertThat(report.errors())
                            .extracting(Finding::ruleId, Finding::elementId)
                            .containsExactlyInAnyOrder(
                                    org.assertj.core.groups.Tuple.tuple(
                                            "service-task-implementation", "registerClaimTask"),
                                    org.assertj.core.groups.Tuple.tuple(
                                            "exclusive-gateway-conditions", "flowNotCovered"),
                                    org.assertj.core.groups.Tuple.tuple("timer-iso8601", "assessmentOverdue"),
                                    org.assertj.core.groups.Tuple.tuple("history-time-to-live", "claim-intake"));
                    assertThat(report.warnings())
                            .extracting(Finding::ruleId, Finding::elementId)
                            .containsExactlyInAnyOrder(
                                    org.assertj.core.groups.Tuple.tuple("user-task-assignment", "assessClaim"),
                                    org.assertj.core.groups.Tuple.tuple(
                                            "exclusive-gateway-default-flow", "coveredGateway"),
                                    org.assertj.core.groups.Tuple.tuple("element-name", "claimRejected"));
                });

        assertThat(definitionVersions()).isEqualTo(versionsBefore);
        assertThat(repositoryService.createDeploymentQuery().count()).isEqualTo(deploymentsBefore);
    }

    @Test
    void theFixedModelPassesThePipelineAsANewVersionWithoutFindings() {
        long versionsBefore = definitionVersions();

        Deployment deployment = pipeline.deploy(FIXED);

        assertThat(deployment.getId()).isNotNull();
        assertThat(definitionVersions()).isEqualTo(versionsBefore + 1);
    }

    @Test
    void aCoveredClaimIsApproved() {
        assertThat(endEventOf(runClaim(true))).isEqualTo("claimApproved");
    }

    @Test
    void aClaimThatIsNotCoveredTakesTheDefaultFlowAndIsRejected() {
        assertThat(endEventOf(runClaim(false))).isEqualTo("claimRejected");
    }

    @Test
    void theSameRulesRunInTheBuildWithoutAnEngine() throws IOException {
        BpmnLinter linter = BpmnLinter.builder()
                .severity("history-time-to-live", Severity.ERROR)
                .build();

        try (InputStream draft = new ClassPathResource(DRAFT).getInputStream();
                InputStream fixed = new ClassPathResource(FIXED).getInputStream()) {
            assertThat(linter.lint(DRAFT, draft).errors()).hasSize(4);
            assertThat(linter.lint(FIXED, fixed).isEmpty()).isTrue();
        }
    }
}
