/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.n8n;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.github.tomakehurst.wiremock.stubbing.Scenario;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/** The connector and the delegate run from BPMN in an embedded engine against WireMock. */
class EngineTest extends AbstractEngineTest {

    @BeforeEach
    void deployProcesses() {
        deploy("n8n-operations");
    }

    // round 1

    @Test
    void theConnectorTriggersTheWorkflowAndMapsTheResult() {
        WIREMOCK.stubFor(post(urlEqualTo("/webhook/onboarding-abc"))
                .willReturn(aResponse().withStatus(200).withBody("{\"executionId\":\"88\",\"ok\":true}")));

        ProcessInstance instance = start("n8n-connector-trigger", Map.of("employee", "alice"));

        assertThat(variable(instance, "n8nStatusCode")).isEqualTo("200");
        assertThat(variable(instance, "n8nExecutionId")).isEqualTo("88");
        WIREMOCK.verify(
                1,
                postRequestedFor(urlEqualTo("/webhook/onboarding-abc"))
                        .withRequestBody(matchingJsonPath("$.data.employee", equalTo("alice")))
                        .withRequestBody(matchingJsonPath("$.processInstanceId", equalTo(instance.getId()))));
    }

    @Test
    void theDelegateSendsTheNamedVariablesAndWritesPrefixedResults() {
        WIREMOCK.stubFor(post(urlEqualTo("/webhook/team/audit"))
                .willReturn(aResponse().withStatus(200).withBody("{\"executionId\":\"90\"}")));

        ProcessInstance instance = start("n8n-delegate-trigger", Map.of("employee", "bob", "department", "it"));
        runJob(instance);

        assertThat(variable(instance, "n8nStatusCode")).isEqualTo("200");
        assertThat(variable(instance, "n8nExecutionId")).isEqualTo("90");
        WIREMOCK.verify(
                1,
                postRequestedFor(urlEqualTo("/webhook/team/audit"))
                        .withRequestBody(matchingJsonPath("$.data.employee", equalTo("bob")))
                        .withRequestBody(matchingJsonPath("$.data.department", equalTo("it"))));
    }

    @Test
    void theDelegateReadsAnExecutionAndStoresALongDataTextAsAJsonValue() {
        String data = "{\"items\":\"" + "y".repeat(3000) + "\"}";
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v1/executions/12"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("{\"id\":12,\"finished\":true,\"status\":\"success\",\"data\":" + data + "}")));

        ProcessInstance instance = start("n8n-delegate-execution", Map.of("executionId", "12"));

        assertThat(variable(instance, "n8nExecutionStatus")).isEqualTo("success");
        assertThat(variable(instance, "n8nFinished")).isEqualTo("true");
        assertThat(variable(instance, "n8nData")).hasToString(data);
    }

    @Test
    void theConnectorReadsAnExecution() {
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v1/executions/13"))
                .willReturn(
                        aResponse().withStatus(200).withBody("{\"id\":13,\"finished\":false,\"status\":\"waiting\"}")));

        ProcessInstance instance = start("n8n-connector-execution", Map.of("executionId", "13"));

        assertThat(variable(instance, "executionStatus")).isEqualTo("waiting");
        assertThat(variable(instance, "finished")).isEqualTo("false");
    }

    // round 2

    @Test
    void aCredentialNamedLocalVariableFailsTheDelegateByNameNotByValue() {
        deploy("n8n-operations");
        var model = org.operaton.bpm.model.bpmn.Bpmn.createExecutableProcess("n8n-forbidden-local")
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .serviceTask("t")
                .operatonClass("io.github.kthoms.operaton.connector.n8n.delegate.N8nDelegate")
                .operatonInputParameter("operation", "get-execution")
                .operatonInputParameter("executionId", "1")
                .operatonInputParameter("apiKey", "super-secret-value")
                .endEvent()
                .done();
        var deployment = engine.getRepositoryService()
                .createDeployment()
                .addModelInstance("forbidden.bpmn", model)
                .deploy();
        engine.manageDeployment(deployment);

        Throwable thrown = catchThrowable(() -> start("n8n-forbidden-local", Map.of()));

        assertThat(thrown).hasStackTraceContaining("parameter 'apiKey' is not accepted");
        assertThat(thrown)
                .hasStackTraceContaining("is not accepted")
                .satisfies(t -> assertThat(stack(t)).doesNotContain("super-secret-value"));
    }

    @Test
    void aMissingNamedVariableFailsTheDelegateWithoutCallingN8n() {
        Throwable thrown = catchThrowable(() -> {
            ProcessInstance instance = start("n8n-delegate-trigger", Map.of("employee", "bob"));
            runJob(instance);
        });

        assertThat(thrown)
                .hasStackTraceContaining("the process variable 'department' named in 'variables' does not exist");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    // round 3

    @Test
    void aRetriedJobSendsTheSameIdempotencyKeyAndTheEngineRecordsTheIncident() {
        WIREMOCK.stubFor(post(urlEqualTo("/webhook/team/audit"))
                .willReturn(aResponse().withStatus(404).withBody("{\"message\":\"not registered\"}")));

        ProcessInstance instance = start("n8n-delegate-trigger", Map.of("employee", "bob", "department", "it"));
        Job first = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        catchThrowable(() -> engine.getManagementService().executeJob(first.getId()));
        Job job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(job.getRetries()).isEqualTo(2);
        WIREMOCK.stubFor(post(urlEqualTo("/webhook/team/audit"))
                .willReturn(aResponse().withStatus(200).withBody("{}")));
        engine.getManagementService().executeJob(job.getId());

        var requests = WIREMOCK.findAll(postRequestedFor(urlEqualTo("/webhook/team/audit")));
        assertThat(requests).hasSize(2);
        List<String> keys =
                requests.stream().map(r -> r.getHeader("Idempotency-Key")).toList();
        assertThat(keys.get(0))
                .startsWith("n8n:" + first.getId() + ":" + instance.getId() + ":n8n-delegate-trigger/dtrigger-task:")
                .isEqualTo(keys.get(1));
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isZero();
    }

    @Test
    void aRateLimitThatStaysFailsTheJobIntoAnIncidentWithTheContext() {
        WIREMOCK.stubFor(post(urlEqualTo("/webhook/team/audit"))
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "0")));

        ProcessInstance instance = start("n8n-delegate-trigger", Map.of("employee", "bob", "department", "it"));
        Job job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        engine.getManagementService().setJobRetries(job.getId(), 1);
        Throwable thrown = catchThrowable(() -> engine.getManagementService().executeJob(job.getId()));

        assertThat(thrown)
                .hasStackTraceContaining("n8n trigger failed with HTTP 429")
                .hasStackTraceContaining("(retryable)");
        List<Incident> incidents = engine.getRuntimeService()
                .createIncidentQuery()
                .processInstanceId(instance.getId())
                .list();
        assertThat(incidents).hasSize(1);
        assertThat(incidents.get(0).getIncidentMessage()).contains("HTTP 429");
    }

    @Test
    void aSuccessfulFirstAttemptIsNeverRepeated() {
        WIREMOCK.stubFor(post(urlEqualTo("/webhook/team/audit"))
                .inScenario("once")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(200).withBody("{}"))
                .willSetStateTo("done"));

        ProcessInstance instance = start("n8n-delegate-trigger", Map.of("employee", "bob", "department", "it"));
        runJob(instance);

        WIREMOCK.verify(1, postRequestedFor(urlEqualTo("/webhook/team/audit")));
    }

    // round 4: a confirmed trigger whose answer carries no execution id

    @Test
    void theRespondImmediatelyAnswerWithoutAnExecutionIdPassesTheTaskWithANullId() {
        // n8n's default "Respond Immediately" answer of a webhook node
        WIREMOCK.stubFor(post(urlEqualTo("/webhook/onboarding-abc"))
                .willReturn(aResponse().withStatus(200).withBody("{\"message\":\"Workflow was started\"}")));

        ProcessInstance instance = start("n8n-connector-trigger", Map.of("employee", "alice"));

        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isZero();
        assertThat(variable(instance, "n8nStatusCode")).isEqualTo("200");
        assertThat(variable(instance, "n8nExecutionId")).isNull();
        WIREMOCK.verify(1, postRequestedFor(urlEqualTo("/webhook/onboarding-abc")));
    }

    @Test
    void aConfirmedTriggerWithAnAnswerOverTheCapPassesTheTaskWithANullId() {
        WIREMOCK.stubFor(post(urlEqualTo("/webhook/onboarding-abc"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("{\"executionId\":\"91\",\"pad\":\"" + "x".repeat(N8nClient.MAX_TRIGGER_ANSWER_BYTES)
                                + "\"}")));

        ProcessInstance instance = start("n8n-connector-trigger", Map.of("employee", "alice"));

        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isZero();
        assertThat(variable(instance, "n8nStatusCode")).isEqualTo("200");
        assertThat(variable(instance, "n8nExecutionId")).isNull();
        WIREMOCK.verify(1, postRequestedFor(urlEqualTo("/webhook/onboarding-abc")));
    }

    @Test
    void theDelegateLeavesTheExecutionIdUnsetWhenTheAnswerHasNone() {
        WIREMOCK.stubFor(post(urlEqualTo("/webhook/team/audit"))
                .willReturn(aResponse().withStatus(200).withBody("{\"message\":\"Workflow was started\"}")));

        ProcessInstance instance = start("n8n-delegate-trigger", Map.of("employee", "bob", "department", "it"));
        runJob(instance);

        assertThat(variable(instance, "n8nStatusCode")).isEqualTo("200");
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("n8nExecutionId")
                        .count())
                .isZero();
        WIREMOCK.verify(1, postRequestedFor(urlEqualTo("/webhook/team/audit")));
    }

    @Test
    void aSynchronousTriggerUsesTheActivityInstanceIdOfItsVisit() {
        WIREMOCK.stubFor(post(urlEqualTo("/webhook/onboarding-abc"))
                .willReturn(aResponse().withStatus(200).withBody("{}")));

        ProcessInstance instance = start("n8n-connector-multi", Map.of());

        List<String> keys = WIREMOCK.findAll(postRequestedFor(urlEqualTo("/webhook/onboarding-abc"))).stream()
                .map(r -> r.getHeader("Idempotency-Key"))
                .toList();
        List<String> activityInstances = engine
                .getHistoryService()
                .createHistoricActivityInstanceQuery()
                .processInstanceId(instance.getId())
                .activityId("multi-task")
                .list()
                .stream()
                .map(a -> instance.getId() + ":" + a.getId())
                .toList();
        assertThat(keys).hasSize(2).doesNotHaveDuplicates();
        assertThat(activityInstances).containsAll(keys);
    }

    @Test
    void aSynchronousTriggerFromANonAsciiActivityIdSendsAHashedPrintableAsciiKey() {
        WIREMOCK.stubFor(post(urlEqualTo("/webhook/onboarding-abc"))
                .willReturn(aResponse().withStatus(200).withBody("{}")));

        ProcessInstance instance = start("n8n-connector-cyrillic", Map.of());

        var requests = WIREMOCK.findAll(postRequestedFor(urlEqualTo("/webhook/onboarding-abc")));
        assertThat(requests).hasSize(1);
        String key = requests.get(0).getHeader("Idempotency-Key");
        String activityInstanceId = engine.getHistoryService()
                .createHistoricActivityInstanceQuery()
                .processInstanceId(instance.getId())
                .activityId("задача-n8n")
                .singleResult()
                .getId();
        assertThat(key)
                .matches("[ -~]+")
                .isEqualTo("n8n:" + TestSupport.sha256Hex(instance.getId() + ":" + activityInstanceId));
        assertThat(key).doesNotContain(instance.getId());
    }

    @Test
    void aSynchronousTriggerFromAnAsciiActivityIdKeepsTheUnchangedKey() {
        WIREMOCK.stubFor(post(urlEqualTo("/webhook/onboarding-abc"))
                .willReturn(aResponse().withStatus(200).withBody("{}")));

        ProcessInstance instance = start("n8n-connector-trigger", Map.of("employee", "alice"));

        String key = WIREMOCK.findAll(postRequestedFor(urlEqualTo("/webhook/onboarding-abc")))
                .get(0)
                .getHeader("Idempotency-Key");
        String activityInstanceId = engine.getHistoryService()
                .createHistoricActivityInstanceQuery()
                .processInstanceId(instance.getId())
                .activityId("trigger-task")
                .singleResult()
                .getId();
        assertThat(key).isEqualTo(instance.getId() + ":" + activityInstanceId);
    }

    @Test
    void outsideAnExecutionTheRegistryNeedsAnExplicitKeyAndNeverFailsWithAnNpe() {
        WIREMOCK.stubFor(post(urlEqualTo("/webhook/onboarding-abc"))
                .willReturn(aResponse().withStatus(200).withBody("{\"executionId\":\"5\"}")));
        var executor = ((ProcessEngineConfigurationImpl)
                        engine.getProcessEngine().getProcessEngineConfiguration())
                .getCommandExecutorTxRequired();

        Map<String, Object> result = executor.execute(commandContext -> N8nRegistry.current()
                .execute(new HashMap<>(
                        Map.of("operation", "trigger", "webhook", "onboarding", "idempotencyKey", "outside-1"))));
        Throwable missing = catchThrowable(() -> executor.execute(commandContext ->
                N8nRegistry.current().execute(new HashMap<>(Map.of("operation", "trigger", "webhook", "onboarding")))));

        assertThat(result).containsEntry("statusCode", "200").containsEntry("executionId", "5");
        WIREMOCK.verify(
                1,
                postRequestedFor(urlEqualTo("/webhook/onboarding-abc"))
                        .withHeader("Idempotency-Key", equalTo("outside-1")));
        assertThat(missing)
                .isInstanceOf(N8nException.class)
                .hasMessageContaining("required when the call runs outside a process instance");
    }

    private static void runJob(ProcessInstance instance) {
        Job job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        engine.getManagementService().executeJob(job.getId());
    }

    private static String stack(Throwable thrown) {
        StringBuilder text = new StringBuilder();
        for (Throwable t = thrown; t != null; t = t.getCause()) {
            text.append(t.getMessage()).append('\n');
        }
        return text.toString();
    }
}
