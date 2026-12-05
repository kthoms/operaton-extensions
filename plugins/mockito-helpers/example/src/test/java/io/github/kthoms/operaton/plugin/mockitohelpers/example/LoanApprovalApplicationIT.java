/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.mockitohelpers.example;

import static io.github.kthoms.operaton.plugin.mockitohelpers.DelegateExpressions.registerJavaDelegateMock;
import static io.github.kthoms.operaton.plugin.mockitohelpers.DelegateExpressions.verifyJavaDelegateMock;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.mockitohelpers.Expressions;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.task.Task;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Runs the loan approval process end to end in the Spring Boot application against PostgreSQL, with the
 * real delegates, listeners and the real called process. No mocks: the other test class tests the same
 * process in isolation.
 */
@SpringBootTest
@Testcontainers
class LoanApprovalApplicationIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    @Autowired
    AuditLog auditLog;

    @AfterEach
    void resetMockRegistry() {
        Expressions.reset();
    }

    private ProcessInstance apply(String applicant, int amount) {
        return runtimeService.startProcessInstanceByKey(
                "loan-approval", Map.of("applicantId", applicant, "amount", amount));
    }

    private boolean ended(ProcessInstance instance, String activityId) {
        return historyService
                        .createHistoricActivityInstanceQuery()
                        .processInstanceId(instance.getId())
                        .activityId(activityId)
                        .finished()
                        .count()
                == 1;
    }

    @Test
    void aSmallLoanOfAWellRatedApplicantIsApprovedAtOnce() {
        ProcessInstance instance = apply("alice", 20_000);

        assertThat(ended(instance, "loanApproved")).isTrue();
        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("riskClass")
                        .singleResult()
                        .getValue())
                .isEqualTo("LOW");
        assertThat(auditLog.entries()).contains("loan of alice approved: 20000");
    }

    @Test
    void aPoorlyRatedApplicantIsDeclined() {
        ProcessInstance instance = apply("carol", 1_000);

        assertThat(ended(instance, "loanDeclined")).isTrue();
    }

    @Test
    void aMediumRiskLoanIsReviewedByAliceAndApproved() {
        ProcessInstance instance = apply("bob", 20_000);

        Task review = taskService
                .createTaskQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(review.getAssignee()).isEqualTo("alice");
        taskService.complete(review.getId(), Map.of("approved", true));

        assertThat(ended(instance, "loanApproved")).isTrue();
    }

    @Test
    void aLargeMediumRiskLoanIsReviewedByBobAndRejected() {
        ProcessInstance instance = apply("bob", 80_000);

        Task review = taskService
                .createTaskQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(review.getAssignee()).isEqualTo("bob");
        taskService.complete(review.getId(), Map.of("approved", false));

        assertThat(ended(instance, "loanRejected")).isTrue();
    }

    @Test
    void anUnknownApplicantIsCheckedManually() {
        ProcessInstance instance = apply("dave", 5_000);

        Task manualCheck = taskService
                .createTaskQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(manualCheck.getTaskDefinitionKey()).isEqualTo("checkCreditManually");
        taskService.complete(manualCheck.getId(), Map.of("creditScore", 750));

        assertThat(ended(instance, "loanApproved")).isTrue();
    }

    /**
     * The Spring expression manager of the engine resolves the mock registry ahead of the Spring beans: a mock
     * registered on the test thread shadows the bean {@code creditScoreDelegate} for this one test.
     */
    @Test
    void aMockRegisteredByNameShadowsTheSpringBeanOfThatName() {
        registerJavaDelegateMock("creditScoreDelegate").onExecutionSetVariable("creditScore", 780);

        ProcessInstance instance = apply("dave", 5_000);

        assertThat(ended(instance, "loanApproved")).isTrue();
        assertThat(taskService
                        .createTaskQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isZero();
        assertThat(verifyJavaDelegateMock("creditScoreDelegate")
                        .executed()
                        .getValue()
                        .getProcessInstanceId())
                .isEqualTo(instance.getId());
    }
}
