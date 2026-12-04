/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.mockitohelpers.example;

import static io.github.kthoms.operaton.plugin.mockitohelpers.DelegateExpressions.autoMock;
import static io.github.kthoms.operaton.plugin.mockitohelpers.DelegateExpressions.getJavaDelegateMock;
import static io.github.kthoms.operaton.plugin.mockitohelpers.DelegateExpressions.verifyExecutionListenerMock;
import static io.github.kthoms.operaton.plugin.mockitohelpers.DelegateExpressions.verifyJavaDelegateMock;
import static io.github.kthoms.operaton.plugin.mockitohelpers.DelegateExpressions.verifyTaskListenerMock;
import static io.github.kthoms.operaton.plugin.mockitohelpers.ProcessExpressions.registerCallActivityMock;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.mockitohelpers.MockitoHelpersExtension;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RepositoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.task.Task;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * Tests of the loan approval process in isolation: every delegate, listener and the called process
 * {@code risk-assessment} are mocks, so each test states exactly what the surroundings do and checks what
 * the process does with it. Runs on an embedded engine (no Spring, no database server).
 */
@ExtendWith(MockitoHelpersExtension.class)
class LoanApprovalMockedIT {

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    RuntimeService runtimeService;
    TaskService taskService;
    HistoryService historyService;
    RepositoryService repositoryService;

    private String stubDeployment;

    @AfterEach
    void removeStub() {
        if (stubDeployment != null) {
            repositoryService.deleteDeployment(stubDeployment, true);
        }
    }

    /** Mocks every delegate and listener of the model and the called process, which yields the risk class. */
    private void mockSurroundings(String riskClass) {
        autoMock("bpmn/loan-approval.bpmn");
        stubDeployment = registerCallActivityMock("risk-assessment")
                .onExecutionAddVariable("riskClass", riskClass)
                .deploy(engine.getProcessEngine())
                .getId();
    }

    private ProcessInstance apply(String applicant, int amount) {
        return runtimeService.startProcessInstanceByKey(
                "loan-approval", Map.of("applicantId", applicant, "amount", amount));
    }

    private long ended(ProcessInstance instance, String activityId) {
        return historyService
                .createHistoricActivityInstanceQuery()
                .processInstanceId(instance.getId())
                .activityId(activityId)
                .finished()
                .count();
    }

    @Test
    @Deployment(resources = "bpmn/loan-approval.bpmn")
    void aLowRiskLoanIsApprovedWithoutReview() {
        mockSurroundings("LOW");
        getJavaDelegateMock("creditScoreDelegate").onExecutionSetVariable("creditScore", 780);
        getJavaDelegateMock("approveLoanDelegate").onExecutionSetVariable("approvedAmount", 20_000);

        ProcessInstance instance = apply("alice", 20_000);

        assertThat(ended(instance, "loanApproved")).isEqualTo(1);
        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("approvedAmount")
                        .singleResult()
                        .getValue())
                .isEqualTo(20_000);
        assertThat(verifyJavaDelegateMock("creditScoreDelegate")
                        .executed()
                        .getValue()
                        .getProcessInstanceId())
                .isEqualTo(instance.getId());
        verifyJavaDelegateMock("approveLoanDelegate").executed();
        verifyExecutionListenerMock("auditListener").executed();
        verifyTaskListenerMock("reviewAssignmentListener").executedNever();
    }

    @Test
    @Deployment(resources = "bpmn/loan-approval.bpmn")
    void aMediumRiskLoanWaitsForTheReviewAndIsApproved() {
        mockSurroundings("MEDIUM");
        getJavaDelegateMock("creditScoreDelegate").onExecutionSetVariable("creditScore", 640);

        ProcessInstance instance = apply("bob", 20_000);

        Task review = taskService
                .createTaskQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(review.getTaskDefinitionKey()).isEqualTo("reviewApplication");
        assertThat(verifyTaskListenerMock("reviewAssignmentListener")
                        .executed()
                        .getValue()
                        .getId())
                .isEqualTo(review.getId());
        verifyJavaDelegateMock("approveLoanDelegate").executedNever();

        taskService.complete(review.getId(), Map.of("approved", true));

        assertThat(ended(instance, "loanApproved")).isEqualTo(1);
        verifyJavaDelegateMock("approveLoanDelegate").executed();
    }

    @Test
    @Deployment(resources = "bpmn/loan-approval.bpmn")
    void aMediumRiskLoanIsRejectedWhenTheReviewerSaysNo() {
        mockSurroundings("MEDIUM");
        ProcessInstance instance = apply("bob", 20_000);
        String reviewId = taskService
                .createTaskQuery()
                .processInstanceId(instance.getId())
                .singleResult()
                .getId();

        taskService.complete(reviewId, Map.of("approved", false));

        assertThat(ended(instance, "loanRejected")).isEqualTo(1);
        assertThat(ended(instance, "loanApproved")).isZero();
        verifyJavaDelegateMock("approveLoanDelegate").executedNever();
        verifyExecutionListenerMock("auditListener").executedNever();
    }

    @Test
    @Deployment(resources = "bpmn/loan-approval.bpmn")
    void aHighRiskLoanIsDeclinedAtOnce() {
        mockSurroundings("HIGH");

        ProcessInstance instance = apply("carol", 20_000);

        assertThat(ended(instance, "loanDeclined")).isEqualTo(1);
        assertThat(taskService.createTaskQuery().count()).isZero();
        verifyJavaDelegateMock("approveLoanDelegate").executedNever();
    }

    @Test
    @Deployment(resources = "bpmn/loan-approval.bpmn")
    void anApplicantWithoutCreditRecordIsCheckedManuallyAndThenAssessed() {
        autoMock("bpmn/loan-approval.bpmn");
        getJavaDelegateMock("creditScoreDelegate").onExecutionThrowBpmnError("CREDIT_RECORD_MISSING");
        AtomicReference<Object> scoreSeenByTheCalledProcess = new AtomicReference<>();
        stubDeployment = registerCallActivityMock("risk-assessment")
                .onExecutionDo(execution -> scoreSeenByTheCalledProcess.set(execution.getVariable("creditScore")))
                .onExecutionAddVariable("riskClass", "LOW")
                .deploy(engine.getProcessEngine())
                .getId();

        ProcessInstance instance = apply("dave", 5_000);

        Task manualCheck = taskService
                .createTaskQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(manualCheck.getTaskDefinitionKey()).isEqualTo("checkCreditManually");
        assertThat(scoreSeenByTheCalledProcess.get()).isNull();

        taskService.complete(manualCheck.getId(), Map.of("creditScore", 710));

        assertThat(scoreSeenByTheCalledProcess.get()).isEqualTo(710);
        assertThat(ended(instance, "loanApproved")).isEqualTo(1);
    }

    @Test
    @Deployment(resources = "bpmn/loan-approval.bpmn")
    void theMocksOfTheDelegatesCanBeFetchedByTheTypeOfTheRealBean() {
        mockSurroundings("LOW");

        // CreditScoreDelegate is a @Component("creditScoreDelegate"): the type resolves to that name
        assertThat(io.github.kthoms.operaton.plugin.mockitohelpers.DelegateExpressions.getJavaDelegateMock(
                        CreditScoreDelegate.class))
                .isSameAs(getJavaDelegateMock("creditScoreDelegate"));
    }
}
