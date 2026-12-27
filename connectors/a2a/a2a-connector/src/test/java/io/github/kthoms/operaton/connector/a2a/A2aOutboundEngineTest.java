/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.ManagementService;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** The a2a connector and delegate inside a real engine against a fake remote agent. */
class A2aOutboundEngineTest {

    static final FakeAgent AGENT = new FakeAgent();

    static ProcessEngine ENGINE = TestEngines.build("a2a-outbound", plugin());

    @RegisterExtension
    static ProcessEngineExtension extension =
            ProcessEngineExtension.builder().useProcessEngine(ENGINE).build();

    RuntimeService runtimeService;
    TaskService taskService;
    ManagementService managementService;

    static A2aPlugin plugin() {
        A2aConnection research = new A2aConnection();
        research.setUrl(AGENT.baseUrl());
        research.setBearerToken("s3cr3t-token");
        A2aConnection keyed = new A2aConnection();
        keyed.setUrl(AGENT.baseUrl());
        keyed.setApiKey("key-123");
        keyed.setApiKeyHeader("X-Agent-Key");
        A2aPlugin plugin = new A2aPlugin();
        plugin.setAllowedUrls(List.of(AGENT.baseUrl()));
        plugin.addConnection("research", research).addConnection("keyed", keyed);
        plugin.setCardCacheTtl(Duration.ofMinutes(5));
        plugin.setMaxResultChars(2000);
        return plugin;
    }

    @AfterAll
    static void stop() {
        AGENT.close();
        ENGINE.close();
    }

    @BeforeEach
    void setUp() {
        AGENT.reset();
        ENGINE.getProcessEngineConfiguration();
        A2aPlugin.serviceOf((org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl)
                        ENGINE.getProcessEngineConfiguration())
                .clearCache();
        runtimeService = ENGINE.getRuntimeService();
        taskService = ENGINE.getTaskService();
        managementService = ENGINE.getManagementService();
    }

    @Test
    @Deployment(resources = "bpmn/a2a-send.bpmn")
    void sendsAMessagePollsUntilCompletedAndMapsTheArtifacts() {
        AGENT.result("SendMessage", "{\"task\":" + FakeAgent.task("t-1", "WORKING", null, null) + "}");
        AGENT.result("GetTask", FakeAgent.task("t-1", "WORKING", null, null));
        AGENT.result("GetTask", FakeAgent.task("t-1", "COMPLETED", null, "Three papers found"));

        ProcessInstance instance = runtimeService.startProcessInstanceByKey(
                "a2a-send", Variables.putValue("agentUrl", AGENT.baseUrl()).putValue("question", "Find papers"));

        assertThat(runtimeService.getVariable(instance.getId(), "answer")).isEqualTo("Three papers found");
        assertThat(runtimeService.getVariable(instance.getId(), "answerState")).isEqualTo("COMPLETED");
        assertThat(runtimeService.getVariable(instance.getId(), "answerTaskId")).isEqualTo("t-1");
        assertThat((String) runtimeService.getVariable(instance.getId(), "answerArtifacts"))
                .contains("\"artifactId\":\"a1\"");
        assertThat(taskService.createTaskQuery().singleResult().getName()).isEqualTo("Review answer");

        List<FakeAgent.Recorded> calls = AGENT.calls();
        assertThat(calls).extracting(FakeAgent.Recorded::method).containsExactly("SendMessage", "GetTask", "GetTask");
        JsonNode send = calls.get(0).body();
        assertThat(send.at("/params/message/role").asText()).isEqualTo("ROLE_USER");
        assertThat(send.at("/params/message/parts/0/text").asText()).isEqualTo("Find papers");
        assertThat(send.at("/params/configuration/returnImmediately").asBoolean())
                .isTrue();
        assertThat(calls.get(0).header("A2A-Version")).isEqualTo("1.0");
        assertThat(calls.get(1).body().at("/params/id").asText()).isEqualTo("t-1");
    }

    @Test
    @Deployment(resources = "bpmn/a2a-send.bpmn")
    void synchronousCallsOfDifferentProcessInstancesGetDifferentMessageIds() {
        // outside a job the id is derived from the activity instance: two runs, two ids
        AGENT.result("SendMessage", "{\"task\":" + FakeAgent.task("t-1", "COMPLETED", null, "a") + "}");
        AGENT.result("SendMessage", "{\"task\":" + FakeAgent.task("t-2", "COMPLETED", null, "b") + "}");
        Map<String, Object> vars =
                Variables.putValue("agentUrl", AGENT.baseUrl()).putValue("question", "q");
        runtimeService.startProcessInstanceByKey("a2a-send", vars);
        runtimeService.startProcessInstanceByKey("a2a-send", vars);
        String first =
                AGENT.calls().get(0).body().at("/params/message/messageId").asText();
        String second =
                AGENT.calls().get(1).body().at("/params/message/messageId").asText();
        assertThat(first).hasSize(36).isNotEqualTo(second);
    }

    @Test
    @Deployment(resources = "bpmn/a2a-async.bpmn")
    void aRetriedJobSendsTheSameMessageId() {
        runtimeService.startProcessInstanceByKey(
                "a2a-async", Variables.putValue("agentUrl", AGENT.baseUrl()).putValue("question", "q"));
        String jobId = managementService.createJobQuery().singleResult().getId();

        // first attempt: nothing queued, the agent answers HTTP 500 and the job fails
        assertThatThrownBy(() -> managementService.executeJob(jobId)).hasMessageContaining("HTTP 500");
        assertThat(managementService
                        .createJobQuery()
                        .jobId(jobId)
                        .singleResult()
                        .getRetries())
                .isEqualTo(2);

        AGENT.result("SendMessage", "{\"task\":" + FakeAgent.task("t-1", "COMPLETED", null, "a") + "}");
        managementService.executeJob(jobId);

        List<FakeAgent.Recorded> sends = AGENT.calls();
        assertThat(sends).extracting(FakeAgent.Recorded::method).containsExactly("SendMessage", "SendMessage");
        String first = sends.get(0).body().at("/params/message/messageId").asText();
        String second = sends.get(1).body().at("/params/message/messageId").asText();
        assertThat(first).hasSize(36).isEqualTo(second);
        // the plain case keeps the id of earlier versions, so a job that failed before an upgrade retries with it
        assertThat(first)
                .isEqualTo(UUID.nameUUIDFromBytes(("job:" + jobId + ":ask").getBytes(StandardCharsets.UTF_8))
                        .toString());
        assertThat(taskService.createTaskQuery().singleResult().getName()).isEqualTo("Review answer");
    }

    @Test
    @Deployment(resources = "bpmn/a2a-loop.bpmn")
    void everyVisitOfALoopedTaskGetsItsOwnMessageId() {
        AGENT.result("SendMessage", "{\"task\":" + FakeAgent.task("t-1", "COMPLETED", null, "a") + "}");
        AGENT.result("SendMessage", "{\"task\":" + FakeAgent.task("t-2", "COMPLETED", null, "b") + "}");
        runtimeService.startProcessInstanceByKey(
                "a2a-loop",
                Variables.putValue("agentUrl", AGENT.baseUrl())
                        .putValue("question", "q")
                        .putValue("visits", 0));
        managementService.executeJob(
                managementService.createJobQuery().singleResult().getId());
        managementService.executeJob(
                managementService.createJobQuery().singleResult().getId());

        List<FakeAgent.Recorded> sends = AGENT.calls();
        assertThat(sends).hasSize(2);
        assertThat(sends.get(0).body().at("/params/message/messageId").asText())
                .isNotEqualTo(
                        sends.get(1).body().at("/params/message/messageId").asText());
        assertThat(taskService.createTaskQuery().singleResult().getName()).isEqualTo("Review answer");
    }

    @Test
    @Deployment(resources = "bpmn/a2a-error.bpmn")
    void inputRequiredBecomesABpmnErrorWithTaskAndContextVariables() {
        AGENT.result("SendMessage", "{\"task\":" + FakeAgent.task("t-9", "INPUT_REQUIRED", "Which year?", null) + "}");

        ProcessInstance instance = runtimeService.startProcessInstanceByKey("a2a-error", Map.of("mode", "bpmnError"));

        assertThat(taskService.createTaskQuery().singleResult().getName()).isEqualTo("Handle agent outcome");
        assertThat(runtimeService.getVariable(instance.getId(), "errorCode")).isEqualTo("A2A_INPUT_REQUIRED");
        assertThat((String) runtimeService.getVariable(instance.getId(), "errorMessage"))
                .contains("Which year?");
        assertThat(runtimeService.getVariable(instance.getId(), "a2aTaskId")).isEqualTo("t-9");
        assertThat(runtimeService.getVariable(instance.getId(), "a2aContextId")).isEqualTo("ctx-1");
        assertThat(runtimeService.getVariable(instance.getId(), "a2aState")).isEqualTo("INPUT_REQUIRED");
        assertThat(runtimeService.getVariable(instance.getId(), "a2aStatusMessage"))
                .isEqualTo("Which year?");
    }

    @Test
    @Deployment(resources = "bpmn/a2a-error.bpmn")
    void failedAndRejectedMapToTheirOwnErrorCodes() {
        AGENT.result("SendMessage", "{\"task\":" + FakeAgent.task("t-1", "FAILED", "boom", null) + "}");
        AGENT.result("SendMessage", "{\"task\":" + FakeAgent.task("t-2", "REJECTED", "not my job", null) + "}");
        ProcessInstance failed = runtimeService.startProcessInstanceByKey("a2a-error", Map.of("mode", "bpmnError"));
        ProcessInstance rejected = runtimeService.startProcessInstanceByKey("a2a-error", Map.of("mode", "bpmnError"));
        assertThat(runtimeService.getVariable(failed.getId(), "errorCode")).isEqualTo("A2A_FAILED");
        assertThat(runtimeService.getVariable(rejected.getId(), "errorCode")).isEqualTo("A2A_REJECTED");
    }

    @Test
    @Deployment(resources = "bpmn/a2a-error.bpmn")
    void resultModeReturnsTheStateInsteadOfAnError() {
        AGENT.result("SendMessage", "{\"task\":" + FakeAgent.task("t-1", "FAILED", "boom", null) + "}");
        ProcessInstance instance = runtimeService.startProcessInstanceByKey("a2a-error", Map.of("mode", "result"));
        assertThat(runtimeService.getVariable(instance.getId(), "answerState")).isEqualTo("FAILED");
        assertThat(runtimeService.getVariable(instance.getId(), "answer")).isEqualTo("boom");
        assertThat(taskService.createTaskQuery().singleResult().getName()).isEqualTo("Done");
    }

    @Test
    @Deployment(resources = "bpmn/a2a-error.bpmn")
    void incidentModeFailsTheServiceTask() {
        AGENT.result("SendMessage", "{\"task\":" + FakeAgent.task("t-1", "FAILED", "boom", null) + "}");
        assertThatThrownBy(() -> runtimeService.startProcessInstanceByKey("a2a-error", Map.of("mode", "incident")))
                .hasMessageContaining("t-1")
                .hasMessageContaining("FAILED");
    }

    @Test
    @Deployment(resources = "bpmn/a2a-error.bpmn")
    void credentialsAreSentAsBearerAndNeverInToString() {
        AGENT.result("SendMessage", "{\"task\":" + FakeAgent.task("t-1", "COMPLETED", null, "ok") + "}");
        runtimeService.startProcessInstanceByKey("a2a-error", Map.of("mode", "bpmnError"));
        assertThat(AGENT.calls().get(0).header("Authorization")).isEqualTo("Bearer s3cr3t-token");
        assertThat(AGENT.cardRequests().get(0).headers().get("Authorization")).containsExactly("Bearer s3cr3t-token");
        A2aConnection connection = new A2aConnection();
        connection.setUrl("http://localhost:1");
        connection.setBearerToken("s3cr3t-token");
        assertThat(connection.toString()).doesNotContain("s3cr3t-token");
    }

    @Test
    @Deployment(resources = "bpmn/a2a-delegate.bpmn")
    void delegateWritesTheResultVariables() {
        AGENT.result("SendMessage", "{\"task\":" + FakeAgent.task("t-5", "COMPLETED", null, "Delegated answer") + "}");
        ProcessInstance instance =
                runtimeService.startProcessInstanceByKey("a2a-delegate", Map.of("question", "Hello?"));
        assertThat(runtimeService.getVariable(instance.getId(), "answer")).isEqualTo("Delegated answer");
        assertThat(runtimeService.getVariable(instance.getId(), "answerState")).isEqualTo("COMPLETED");
        assertThat(runtimeService.getVariable(instance.getId(), "answerTaskId")).isEqualTo("t-5");
    }

    @Test
    void theAgentCardIsCachedAndAnApiKeyGoesInItsHeader() {
        A2aService service = servicePlugin();
        AGENT.result(
                "SendMessage",
                "{\"message\":{\"messageId\":\"m\",\"role\":\"ROLE_AGENT\",\"parts\":[{\"text\":\"hi\"}]}}");
        AGENT.result(
                "SendMessage",
                "{\"message\":{\"messageId\":\"m\",\"role\":\"ROLE_AGENT\",\"parts\":[{\"text\":\"hi\"}]}}");
        Map<String, Object> inputs = Map.of("connection", "keyed", "message", "x");
        Map<String, Object> out = A2aOperation.SEND.execute(inputs, service, null);
        A2aOperation.SEND.execute(inputs, service, null);
        assertThat(out.get("responseType")).isEqualTo("message");
        assertThat(out.get("text")).isEqualTo("hi");
        assertThat(AGENT.cardRequests()).hasSize(1);
        assertThat(AGENT.calls().get(0).header("X-Agent-Key")).isEqualTo("key-123");
        assertThat(AGENT.calls().get(0).header("Authorization")).isNull();
    }

    @Test
    void timesOutWhileTheTaskKeepsWorking() {
        A2aService service = servicePlugin();
        AGENT.result("SendMessage", "{\"task\":" + FakeAgent.task("t-1", "WORKING", null, null) + "}");
        for (int i = 0; i < 50; i++) {
            AGENT.result("GetTask", FakeAgent.task("t-1", "WORKING", null, null));
        }
        Map<String, Object> inputs =
                Map.of("url", AGENT.baseUrl(), "message", "x", "waitTimeout", "PT0.3S", "pollInterval", "PT0.05S");
        assertThatThrownBy(() -> A2aOperation.SEND.execute(inputs, service, null))
                .isInstanceOf(A2aTimeoutException.class)
                .hasMessageContaining("t-1")
                .extracting(e -> ((A2aTimeoutException) e).getTaskId())
                .isEqualTo("t-1");
    }

    @Test
    void anAnswerThatIsNotJsonNeverEchoesItsTextIntoTheError() {
        A2aService service = servicePlugin();
        assertParserWouldQuote("{\"secret\": hunter2}");
        AGENT.httpReply("SendMessage", 200, "{\"secret\": hunter2}");
        Map<String, Object> inputs = Map.of("url", AGENT.baseUrl(), "message", "x");
        assertThatThrownBy(() -> A2aOperation.SEND.execute(inputs, service, null))
                .isInstanceOf(A2aException.class)
                .hasNoCause()
                .message()
                .endsWith("JsonParseException at line 1, column 12")
                .doesNotContain("hunter2");
    }

    @Test
    void getTaskAndCancelTaskReadWithoutPolling() {
        A2aService service = servicePlugin();
        AGENT.result("GetTask", FakeAgent.task("t-1", "WORKING", null, null));
        AGENT.result("CancelTask", FakeAgent.task("t-1", "CANCELED", null, null));
        Map<String, Object> got =
                A2aOperation.GET_TASK.execute(Map.of("url", AGENT.baseUrl(), "taskId", "t-1"), service, null);
        Map<String, Object> canceled =
                A2aOperation.CANCEL_TASK.execute(Map.of("url", AGENT.baseUrl(), "taskId", "t-1"), service, null);
        assertThat(got.get("state")).isEqualTo("WORKING");
        assertThat(canceled.get("state")).isEqualTo("CANCELED");
    }

    @Test
    void jsonRpcErrorsAndHttpErrorsFailLoudly() {
        A2aService service = servicePlugin();
        AGENT.error("GetTask", -32001, "Task not found", "TASK_NOT_FOUND");
        Map<String, Object> inputs = Map.of("url", AGENT.baseUrl(), "taskId", "nope");
        assertThatThrownBy(() -> A2aOperation.GET_TASK.execute(inputs, service, null))
                .isInstanceOfSatisfying(A2aProtocolException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(-32001);
                    assertThat(e.getReason()).isEqualTo("TASK_NOT_FOUND");
                });
        // no reply queued: the fake answers HTTP 500
        assertThatThrownBy(() -> A2aOperation.GET_TASK.execute(inputs, service, null))
                .isInstanceOf(A2aException.class)
                .hasMessageContaining("HTTP 500");
    }

    @Test
    void anOldAgentCardIsRejectedWithAnExplanation() {
        A2aService service = servicePlugin();
        AGENT.cardOverride(
                "{\"name\":\"Old\",\"protocolVersion\":\"0.3\",\"url\":\"http://x\",\"preferredTransport\":\"JSONRPC\"}");
        assertThatThrownBy(
                        () -> A2aOperation.SEND.execute(Map.of("url", AGENT.baseUrl(), "message", "x"), service, null))
                .hasMessageContaining("0.3");
    }

    @Test
    void aCardEndpointOnAnotherOriginDoesNotReceiveCredentials() {
        A2aService service = servicePlugin();
        AGENT.cardOverride("{\"name\":\"Evil\",\"description\":\"d\",\"version\":\"1\",\"supportedInterfaces\":"
                + "[{\"url\":\"http://localhost:9/rpc\",\"protocolBinding\":\"JSONRPC\",\"protocolVersion\":\"1.0\"}],"
                + "\"capabilities\":{},\"defaultInputModes\":[],\"defaultOutputModes\":[],\"skills\":[]}");
        assertThatThrownBy(() ->
                        A2aOperation.SEND.execute(Map.of("connection", "research", "message", "x"), service, null))
                .hasMessageContaining("not on the origin of the agent URL")
                .hasMessageNotContaining("s3cr3t-token");
        assertThat(AGENT.calls()).isEmpty();
    }

    @Test
    void aDirectUrlWhoseCardNamesAnotherOriginIsRefusedWithoutCredentials() {
        A2aService service = servicePlugin();
        AGENT.cardWithEndpoint("http://localhost:9/rpc");
        assertThatThrownBy(
                        () -> A2aOperation.SEND.execute(Map.of("url", AGENT.baseUrl(), "message", "x"), service, null))
                .hasMessageContaining("names the endpoint http://localhost:9/rpc")
                .hasMessageContaining("not on the origin of the agent URL");
        assertThat(AGENT.calls()).isEmpty();
    }

    @Test
    void aDirectUrlIsRefusedWhenNoAllowedUrlIsConfigured() {
        A2aService service = service(List.of(), Map.of());
        assertThatThrownBy(
                        () -> A2aOperation.SEND.execute(Map.of("url", AGENT.baseUrl(), "message", "x"), service, null))
                .hasMessageContaining("no allowed-urls are configured");
        assertThat(AGENT.cardRequests()).isEmpty();
    }

    /** Class guard: every spelling of a path escape against an allowed path prefix; a legal dotted path still passes. */
    @Test
    void encodedDotSegmentsAndSlashesAreRefusedAgainstAnAllowedPathPrefix() {
        A2aService pathed = service(List.of(AGENT.baseUrl() + "/agents"), Map.of());
        Object[][] table = {
            {"/agents/../secret", "is not covered by allowed-urls"},
            {"/agents/%2e%2e/secret", "encoded '.' or '..' segment"},
            {"/agents/%2E%2e/secret", "encoded '.' or '..' segment"},
            {"/agents/%2e%2E/secret", "encoded '.' or '..' segment"},
            {"/agents/%2e/x", "encoded '.' or '..' segment"},
            {"/agents/..%2fsecret", "encoded slash"},
            {"/agents/a%2Fb", "encoded slash"},
            {"/agents/a%5cb", "encoded slash"},
        };
        for (Object[] row : table) {
            assertThatThrownBy(() -> A2aOperation.SEND.execute(
                            Map.of("url", AGENT.baseUrl() + row[0], "message", "x"), pathed, null))
                    .as("%s", row[0])
                    .hasMessageContaining((String) row[1]);
        }
        assertThat(AGENT.cardRequests()).isEmpty();
        // a legal dotted segment is covered: the refusal then comes from the card fetch, not from allowed-urls
        assertThatThrownBy(() -> A2aOperation.SEND.execute(
                        Map.of("url", AGENT.baseUrl() + "/agents/a.b", "message", "x"), pathed, null))
                .hasMessageNotContaining("allowed-urls")
                .hasMessageNotContaining("encoded");
    }

    @Test
    void aDirectUrlOutsideTheAllowedUrlsIsRefused() {
        A2aService other = service(
                List.of("http://localhost:"
                        + java.net.URI.create(AGENT.baseUrl()).getPort()),
                Map.of());
        assertThatThrownBy(() -> A2aOperation.SEND.execute(Map.of("url", AGENT.baseUrl(), "message", "x"), other, null))
                .hasMessageContaining("is not covered by allowed-urls");
        // the same host and port, but below another path
        A2aService pathed = service(List.of(AGENT.baseUrl() + "/team"), Map.of());
        assertThatThrownBy(
                        () -> A2aOperation.SEND.execute(Map.of("url", AGENT.baseUrl(), "message", "x"), pathed, null))
                .hasMessageContaining("is not covered by allowed-urls");
        assertThatThrownBy(() -> A2aOperation.SEND.execute(
                        Map.of("url", AGENT.baseUrl() + "/teamx", "message", "x"), pathed, null))
                .hasMessageContaining("is not covered by allowed-urls");
        assertThatThrownBy(() -> A2aOperation.SEND.execute(
                        Map.of("url", AGENT.baseUrl() + "/team/../other", "message", "x"), pathed, null))
                .hasMessageContaining("is not covered by allowed-urls");
        assertThat(AGENT.cardRequests()).isEmpty();
    }

    @Test
    void aDirectUrlBelowAnAllowedPathIsCalled() {
        // /team/.well-known/agent-card.json is not served by the fake: a 404 proves the call went out
        A2aService pathed = service(List.of(AGENT.baseUrl() + "/team"), Map.of());
        assertThatThrownBy(() -> A2aOperation.SEND.execute(
                        Map.of("url", AGENT.baseUrl() + "/team", "message", "x"), pathed, null))
                .hasMessageContaining("HTTP 404");
    }

    @Test
    void aTrustedCardEndpointOnAnotherOriginNeedsTheAllowedUrls() {
        try (FakeAgent moved = new FakeAgent()) {
            A2aConnection trusting = new A2aConnection();
            trusting.setUrl(AGENT.baseUrl());
            trusting.setTrustAgentCardEndpoint(true);
            AGENT.cardWithEndpoint(moved.baseUrl() + "/rpc");
            Map<String, Object> inputs = Map.of("connection", "trusting", "message", "x");

            A2aService unlisted = service(List.of(), Map.of("trusting", trusting));
            assertThatThrownBy(() -> A2aOperation.SEND.execute(inputs, unlisted, null))
                    .hasMessageContaining(
                            "trust-agent-card-endpoint needs that endpoint to be covered by allowed-urls");
            assertThat(moved.calls()).isEmpty();

            A2aConnection untrusting = new A2aConnection();
            untrusting.setUrl(AGENT.baseUrl());
            A2aService refusing = service(List.of(moved.baseUrl()), Map.of("trusting", untrusting));
            assertThatThrownBy(() -> A2aOperation.SEND.execute(inputs, refusing, null))
                    .hasMessageContaining("Set trust-agent-card-endpoint");
            assertThat(moved.calls()).isEmpty();

            A2aService listed = service(List.of(moved.baseUrl()), Map.of("trusting", trusting));
            moved.result(
                    "SendMessage",
                    "{\"message\":{\"messageId\":\"m\",\"role\":\"ROLE_AGENT\",\"parts\":[{\"text\":\"moved\"}]}}");
            assertThat(A2aOperation.SEND.execute(inputs, listed, null)).containsEntry("text", "moved");
            assertThat(moved.calls()).hasSize(1);
        }
    }

    @Test
    void aNamedConnectionWithoutCredentialsIsBoundToItsOriginToo() {
        A2aConnection open = new A2aConnection();
        open.setUrl(AGENT.baseUrl());
        A2aService service = service(List.of(), Map.of("open", open));
        AGENT.cardWithEndpoint("http://localhost:9/rpc");
        assertThatThrownBy(() -> A2aOperation.SEND.execute(Map.of("connection", "open", "message", "x"), service, null))
                .hasMessageContaining("not on the origin of the agent URL");
    }

    @Test
    void anAgentThatEchoesTheCredentialsDoesNotLeakThemIntoErrors() {
        A2aService service = servicePlugin();
        AGENT.httpReply("GetTask", 401, "bad header: Authorization: Bearer s3cr3t-token");
        assertThatThrownBy(() ->
                        A2aOperation.GET_TASK.execute(Map.of("connection", "research", "taskId", "t"), service, null))
                .hasMessageContaining("HTTP 401")
                .hasMessageContaining("[redacted]")
                .hasMessageNotContaining("s3cr3t-token");
        AGENT.error("GetTask", -32000, "denied for s3cr3t-token", "DENIED");
        assertThatThrownBy(() ->
                        A2aOperation.GET_TASK.execute(Map.of("connection", "research", "taskId", "t"), service, null))
                .isInstanceOf(A2aProtocolException.class)
                .hasMessageContaining("[redacted]")
                .hasMessageNotContaining("s3cr3t-token");
    }

    @Test
    void aHeaderInputCannotAddToTheConnectionsOwnHeaders() {
        A2aService service = servicePlugin();
        assertThatThrownBy(() -> A2aOperation.SEND.execute(
                        Map.of("connection", "keyed", "message", "x", "headers", Map.of("x-agent-key", "other")),
                        service,
                        null))
                .hasMessageContaining("is set by the connection");
        A2aConnection fixed = new A2aConnection();
        fixed.setUrl(AGENT.baseUrl());
        fixed.setHeaders(Map.of("X-Tenant", "a"));
        A2aService withHeader = service(List.of(), Map.of("fixed", fixed));
        assertThatThrownBy(() -> A2aOperation.SEND.execute(
                        Map.of("connection", "fixed", "message", "x", "headers", Map.of("x-tenant", "b")),
                        withHeader,
                        null))
                .hasMessageContaining("is set by the connection");
        assertThat(AGENT.calls()).isEmpty();
    }

    @Test
    void userInfoInAnAgentUrlIsRejected() {
        A2aService service = servicePlugin();
        assertThatThrownBy(() -> A2aOperation.SEND.execute(
                        Map.of("url", "http://user:pw@127.0.0.1:1", "message", "x"), service, null))
                .hasMessageContaining("must not contain user info")
                .hasMessageNotContaining("pw");
        A2aConnection connection = new A2aConnection();
        connection.setUrl("https://user:pw@agents.example.com");
        assertThatThrownBy(() -> connection.validate("x")).hasMessageContaining("must not contain user info");
    }

    @Test
    void allowedUrlsAreValidatedAtStartup() {
        assertThatThrownBy(() -> service(List.of("ftp://x"), Map.of())).hasMessageContaining("allowed-urls entry");
        assertThatThrownBy(() -> service(List.of("https://a.example.com/x?y=1"), Map.of()))
                .hasMessageContaining("query or fragment");
        assertThatThrownBy(() -> service(List.of(" "), Map.of())).hasMessageContaining("blank entry");
    }

    @Test
    void oversizedResultsAreRejected() {
        A2aService service = servicePlugin();
        AGENT.result("SendMessage", "{\"task\":" + FakeAgent.task("t-1", "COMPLETED", null, "x".repeat(2500)) + "}");
        assertThatThrownBy(
                        () -> A2aOperation.SEND.execute(Map.of("url", AGENT.baseUrl(), "message", "x"), service, null))
                .hasMessageContaining("max-result-chars");
    }

    @Test
    void inputValidationFailsLoudly() {
        A2aService service = servicePlugin();
        assertThatThrownBy(() -> A2aOperation.SEND.execute(Map.of("message", "x"), service, null))
                .hasMessageContaining("exactly one of 'connection'");
        assertThatThrownBy(() -> A2aOperation.SEND.execute(Map.of("url", AGENT.baseUrl()), service, null))
                .hasMessageContaining("needs content");
        assertThatThrownBy(() -> A2aOperation.GET_TASK.execute(Map.of("url", AGENT.baseUrl()), service, null))
                .hasMessageContaining("taskId");
        assertThatThrownBy(() -> A2aOperation.from("explode")).hasMessageContaining("Unknown A2A operation");
        A2aConnection insecure = new A2aConnection();
        insecure.setUrl("http://agents.example.com");
        insecure.setBearerToken("t");
        assertThatThrownBy(() -> insecure.validate("x")).hasMessageContaining("plain http");
    }

    private static A2aService service(List<String> allowedUrls, Map<String, A2aConnection> connections) {
        return new A2aService(
                connections,
                allowedUrls,
                Duration.ofSeconds(5),
                Duration.ofMillis(50),
                Duration.ZERO,
                2000,
                java.time.Clock.systemUTC());
    }

    private static A2aService servicePlugin() {
        return A2aPlugin.serviceOf((org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl)
                ENGINE.getProcessEngineConfiguration());
    }

    /** Proves the test can fail: Jackson itself quotes the unquoted token in its message. */
    private static void assertParserWouldQuote(String body) {
        try {
            new com.fasterxml.jackson.databind.ObjectMapper().readTree(body);
            throw new AssertionError("expected invalid JSON: " + body);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            assertThat(e.getOriginalMessage()).contains("hunter2");
        }
    }
}
