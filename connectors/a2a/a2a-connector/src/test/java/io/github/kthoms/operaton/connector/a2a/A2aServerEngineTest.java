/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import io.github.kthoms.operaton.connector.a2a.internal.Json;
import io.github.kthoms.operaton.connector.a2a.server.A2aHttpResponse;
import io.github.kthoms.operaton.connector.a2a.server.A2aServer;
import io.github.kthoms.operaton.connector.a2a.server.A2aServerConfig;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.task.Task;
import org.operaton.bpm.engine.variable.Variables;
import org.slf4j.LoggerFactory;

/** The inbound A2A server against a real embedded engine: the A2A task is the process instance. */
class A2aServerEngineTest {

    static ProcessEngine engine;
    static A2aServer server;
    static int counter;

    static final Map<String, List<String>> V1 = Map.of("A2A-Version", List.of("1.0"));
    static final Map<String, List<String>> AUTH =
            Map.of("A2A-Version", List.of("1.0"), "authorization", List.of("Bearer agent-secret"));

    @BeforeAll
    static void start() {
        engine = TestEngines.build("a2a-server", new A2aPlugin());
        for (String resource : List.of(
                "skill-approval", "skill-auto", "skill-input", "skill-incomplete", "skill-stuck", "not-a-skill")) {
            engine.getRepositoryService()
                    .createDeployment()
                    .addClasspathResource("bpmn/" + resource + ".bpmn")
                    .deploy();
        }
        server = new A2aServer(engine, config(true));
    }

    @AfterAll
    static void stop() {
        engine.close();
    }

    static A2aServerConfig config(boolean anonymous) {
        A2aServerConfig config = new A2aServerConfig();
        config.setName("Operaton agent");
        config.setDescription("Process agent");
        config.setBlockingTimeout(Duration.ofSeconds(5));
        config.setPollInterval(Duration.ofMillis(20));
        if (anonymous) {
            config.setAllowAnonymous(true);
        } else {
            config.setBearerTokens(List.of("agent-secret"));
        }
        config.getSkills().put("approval", skill("skill-approval", "approved"));
        config.getSkills().put("echo", skill("skill-auto", "result"));
        A2aServerConfig.Skill input = skill("skill-input", "result");
        input.setInputMessageName("more-info");
        config.getSkills().put("ask", input);
        config.getSkills().put("incomplete", skill("skill-incomplete", "never-set"));
        config.getSkills().put("stuck", skill("skill-stuck", "result"));
        return config;
    }

    static A2aServerConfig.Skill skill(String key, String output) {
        A2aServerConfig.Skill skill = new A2aServerConfig.Skill();
        skill.setProcessDefinitionKey(key);
        skill.setDescription("Skill " + key);
        skill.setTags(List.of("test"));
        skill.setOutputVariables(List.of(output));
        return skill;
    }

    static JsonNode rpc(A2aServer target, Map<String, List<String>> headers, String method, String params) {
        A2aHttpResponse response = target.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"" + method + "\",\"params\":" + params + "}", headers);
        assertThat(response.status()).isEqualTo(200);
        return Json.parse(response.body(), "response");
    }

    static JsonNode rpc(String method, String params) {
        return rpc(server, V1, method, params);
    }

    static String send(String skill, String text, boolean immediately) {
        return "{\"message\":{\"messageId\":\"m-" + (++counter) + "\",\"role\":\"ROLE_USER\",\"parts\":[{\"text\":\""
                + text + "\"}],\"metadata\":{\"skillId\":\"" + skill + "\"}},\"configuration\":{\"returnImmediately\":"
                + immediately + "}}";
    }

    @Test
    void changingTheCallersConfigAfterConstructionDoesNotChangeWhatTheServerUses() {
        A2aServerConfig original = config(false);
        A2aServer snapshotted = new A2aServer(engine, original);
        original.setName("changed");
        original.setBearerTokens(List.of("evil-token"));
        original.getSkills().get("echo").setDescription("changed");
        original.getSkills().remove("approval");

        JsonNode card = Json.parse(snapshotted.agentCard("http://host/a2a").body(), "card");

        assertThat(card.get("name").asText()).isEqualTo("Operaton agent");
        assertThat(card.get("skills")).hasSize(5);
        assertThat(card.at("/skills/0/id").asText()).isEqualTo("approval");
        assertThat(snapshotted.handle("{}", bearer("evil-token")).status()).isEqualTo(401);
    }

    @Test
    void agentCardFollowsTheSpecShape() {
        JsonNode card = Json.parse(server.agentCard("http://host/a2a").body(), "card");
        assertThat(card.at("/supportedInterfaces/0/url").asText()).isEqualTo("http://host/a2a");
        assertThat(card.at("/supportedInterfaces/0/protocolBinding").asText()).isEqualTo("JSONRPC");
        assertThat(card.at("/supportedInterfaces/0/protocolVersion").asText()).isEqualTo("1.0");
        assertThat(card.at("/capabilities/streaming").asBoolean()).isFalse();
        assertThat(card.get("skills")).hasSize(5);
        assertThat(card.at("/skills/0/id").asText()).isEqualTo("approval");
        assertThat(card.at("/skills/0/tags/0").asText()).isEqualTo("test");
        assertThat(card.has("securitySchemes")).isFalse();
        A2aServer secured = new A2aServer(engine, config(false));
        JsonNode securedCard = Json.parse(secured.agentCard("http://host/a2a").body(), "card");
        assertThat(securedCard
                        .at("/securitySchemes/bearer/httpAuthSecurityScheme/scheme")
                        .asText())
                .isEqualTo("Bearer");
        assertThat(securedCard.at("/securityRequirements/0/schemes/bearer/list"))
                .isEmpty();
    }

    @Test
    void anAutomaticProcessCompletesWithinTheBlockingCall() {
        JsonNode response = rpc("SendMessage", send("echo", "hello", false));
        JsonNode task = response.at("/result/task");
        assertThat(response.get("id").asInt()).isEqualTo(7);
        assertThat(task.at("/status/state").asText()).isEqualTo("TASK_STATE_COMPLETED");
        assertThat(task.at("/artifacts/0/artifactId").asText()).isEqualTo("result");
        assertThat(task.at("/artifacts/0/parts/0/text").asText()).isEqualTo("Echo: hello");
        assertThat(task.get("contextId").asText()).isNotBlank();
        assertThat(task.at("/status/timestamp").asText())
                .matches("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d\\.\\d{3}Z");
    }

    @Test
    void aHumanTaskKeepsTheA2aTaskWorkingUntilItEnds() {
        JsonNode created =
                rpc("SendMessage", send("approval", "Expense 500", true)).at("/result/task");
        String id = created.get("id").asText();
        assertThat(created.at("/status/state").asText()).isEqualTo("TASK_STATE_WORKING");

        Task approve =
                engine.getTaskService().createTaskQuery().processInstanceId(id).singleResult();
        assertThat(approve.getName()).isEqualTo("Approve request");
        assertThat(rpc("GetTask", "{\"id\":\"" + id + "\"}")
                        .at("/result/status/state")
                        .asText())
                .isEqualTo("TASK_STATE_WORKING");

        engine.getTaskService().complete(approve.getId(), Variables.putValue("approved", true));
        JsonNode done = rpc("GetTask", "{\"id\":\"" + id + "\"}").get("result");
        assertThat(done.at("/status/state").asText()).isEqualTo("TASK_STATE_COMPLETED");
        assertThat(done.at("/artifacts/0/parts/0/data").asBoolean()).isTrue();
        assertThat(done.at("/artifacts/0/parts/0/mediaType").asText()).isEqualTo("application/json");
    }

    @Test
    void theSameMessageIdReturnsTheSameTask() {
        String params = send("approval", "dup", true);
        String first = rpc("SendMessage", params).at("/result/task/id").asText();
        String second = rpc("SendMessage", params).at("/result/task/id").asText();
        assertThat(second).isEqualTo(first);
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(first)
                        .count())
                .isEqualTo(1);
    }

    @Test
    void inputRequiredAndFollowUpMessage() {
        JsonNode task = rpc("SendMessage", send("ask", "start", false)).at("/result/task");
        String id = task.get("id").asText();
        String contextId = task.get("contextId").asText();
        assertThat(task.at("/status/state").asText()).isEqualTo("TASK_STATE_INPUT_REQUIRED");
        assertThat(task.at("/status/message/parts/0/text").asText()).isEqualTo("Which year?");
        assertThat(task.at("/status/message/role").asText()).isEqualTo("ROLE_AGENT");

        JsonNode done = rpc("SendMessage", followUp("f-1", id, contextId)).at("/result/task");
        assertThat(done.at("/status/state").asText()).isEqualTo("TASK_STATE_COMPLETED");
        assertThat(done.at("/artifacts/0/parts/0/text").asText()).isEqualTo("Year 2024");

        // terminal now: another message is refused
        // built anew, not by a string replace: the random contextId may itself contain "f-1"
        JsonNode again = rpc("SendMessage", followUp("f-2", id, contextId));
        assertThat(again.at("/error/code").asInt()).isEqualTo(-32004);
        assertThat(again.at("/error/data/0/reason").asText()).isEqualTo("UNSUPPORTED_OPERATION");
    }

    private static String followUp(String messageId, String taskId, String contextId) {
        return "{\"message\":{\"messageId\":\"" + messageId + "\",\"role\":\"ROLE_USER\",\"taskId\":\"" + taskId
                + "\",\"contextId\":\"" + contextId + "\",\"parts\":[{\"text\":\"2024\"}]}}";
    }

    @Test
    void aMessageToATaskThatWaitsForNothingIsRefusedAndAWrongContextIsInvalid() {
        String id = rpc("SendMessage", send("approval", "x", true))
                .at("/result/task/id")
                .asText();
        String body = "{\"message\":{\"messageId\":\"w-1\",\"role\":\"ROLE_USER\",\"taskId\":\"" + id
                + "\",\"parts\":[{\"text\":\"hi\"}]}}";
        assertThat(rpc("SendMessage", body).at("/error/code").asInt()).isEqualTo(-32004);
        JsonNode wrong = rpc("SendMessage", body.replace("\"parts\"", "\"contextId\":\"other\",\"parts\""));
        assertThat(wrong.at("/error/code").asInt()).isEqualTo(-32602);
    }

    @Test
    void cancelTaskDeletesTheInstanceAndAFinalTaskIsNotCancelable() {
        String id = rpc("SendMessage", send("approval", "x", true))
                .at("/result/task/id")
                .asText();
        JsonNode canceled = rpc("CancelTask", "{\"id\":\"" + id + "\"}").get("result");
        assertThat(canceled.at("/status/state").asText()).isEqualTo("TASK_STATE_CANCELED");
        assertThat(canceled.at("/status/message/parts/0/text").asText()).isEqualTo("Canceled");
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(id)
                        .count())
                .isZero();
        JsonNode again = rpc("CancelTask", "{\"id\":\"" + id + "\"}");
        assertThat(again.at("/error/code").asInt()).isEqualTo(-32002);
        assertThat(again.at("/error/data/0/reason").asText()).isEqualTo("TASK_NOT_CANCELABLE");
    }

    @Test
    void aMissingOutputVariableFailsTheTaskLoudly() {
        JsonNode task = rpc("SendMessage", send("incomplete", "x", false)).at("/result/task");
        assertThat(task.at("/status/state").asText()).isEqualTo("TASK_STATE_FAILED");
        assertThat(task.at("/status/message/parts/0/text").asText()).contains("never-set");
    }

    @Test
    void onlyTasksStartedThroughA2aAreVisible() {
        String foreign = engine.getRuntimeService()
                .startProcessInstanceByKey("not-a-skill")
                .getId();
        JsonNode response = rpc("GetTask", "{\"id\":\"" + foreign + "\"}");
        assertThat(response.at("/error/code").asInt()).isEqualTo(-32001);
        assertThat(response.at("/error/data/0/reason").asText()).isEqualTo("TASK_NOT_FOUND");
        assertThat(rpc("GetTask", "{\"id\":\"nope\"}").at("/error/code").asInt())
                .isEqualTo(-32001);
    }

    @Test
    void protocolErrorsUseTheSpecCodes() {
        assertThat(rpc("Bogus", "{}").at("/error/code").asInt()).isEqualTo(-32601);
        assertThat(rpc("ListTasks", "{}").at("/error/code").asInt()).isEqualTo(-32004);
        assertThat(rpc("SendStreamingMessage", "{}").at("/error/code").asInt()).isEqualTo(-32004);
        assertThat(rpc("CreateTaskPushNotificationConfig", "{}")
                        .at("/error/code")
                        .asInt())
                .isEqualTo(-32003);
        JsonNode noParts = rpc(
                "SendMessage",
                "{\"message\":{\"messageId\":\"e\",\"role\":\"ROLE_USER\",\"parts\":[],\"metadata\":{\"skillId\":\"echo\"}}}");
        assertThat(noParts.at("/error/code").asInt()).isEqualTo(-32602);
        assertThat(noParts.at("/error/data/0/@type").asText()).isEqualTo("type.googleapis.com/google.rpc.BadRequest");
        assertThat(noParts.at("/error/data/0/fieldViolations/0/field").asText()).isEqualTo("message.parts");
        // several skills and none named
        JsonNode ambiguous = rpc(
                "SendMessage",
                "{\"message\":{\"messageId\":\"e2\",\"role\":\"ROLE_USER\",\"parts\":[{\"text\":\"x\"}]}}");
        assertThat(ambiguous.at("/error/code").asInt()).isEqualTo(-32602);
        JsonNode unknown = rpc("SendMessage", send("nope", "x", true));
        assertThat(unknown.at("/error/message").asText()).contains("unknown skill");
        A2aHttpResponse bad = server.handle("{not json", V1);
        assertThat(Json.parse(bad.body(), "r").at("/error/code").asInt()).isEqualTo(-32700);
        A2aHttpResponse noId = server.handle("{\"jsonrpc\":\"2.0\",\"method\":\"GetTask\"}", V1);
        assertThat(Json.parse(noId.body(), "r").at("/error/code").asInt()).isEqualTo(-32600);
    }

    @Test
    void theVersionHeaderIsRequiredAndMustBe1_0() {
        JsonNode missing = rpc(server, Map.of(), "GetTask", "{\"id\":\"x\"}");
        assertThat(missing.at("/error/code").asInt()).isEqualTo(-32009);
        JsonNode old = rpc(server, Map.of("a2a-version", List.of("0.3")), "GetTask", "{\"id\":\"x\"}");
        assertThat(old.at("/error/data/0/reason").asText()).isEqualTo("VERSION_NOT_SUPPORTED");
        // lower-case header name and a patch level are fine
        JsonNode ok = rpc(server, Map.of("a2a-version", List.of("1.0.1")), "GetTask", "{\"id\":\"x\"}");
        assertThat(ok.at("/error/code").asInt()).isEqualTo(-32001);
    }

    @Test
    void bearerAuthenticationIsEnforcedWhenTokensAreConfigured() {
        A2aServer secured = new A2aServer(engine, config(false));
        A2aHttpResponse none = secured.handle("{}", V1);
        assertThat(none.status()).isEqualTo(401);
        assertThat(none.headers()).containsEntry("WWW-Authenticate", "Bearer");
        A2aHttpResponse wrong = secured.handle("{}", Map.of("Authorization", List.of("Bearer nope")));
        assertThat(wrong.status()).isEqualTo(401);
        assertThat(wrong.body()).doesNotContain("agent-secret");
        JsonNode ok = rpc(secured, AUTH, "GetTask", "{\"id\":\"x\"}");
        assertThat(ok.at("/error/code").asInt()).isEqualTo(-32001);
    }

    // ---------------------------------------------------------------- callers, limits, incidents

    static final Map<String, List<String>> TOKEN_A =
            Map.of("A2A-Version", List.of("1.0"), "Authorization", List.of("Bearer token-a"));
    static final Map<String, List<String>> TOKEN_B =
            Map.of("A2A-Version", List.of("1.0"), "Authorization", List.of("Bearer token-b"));

    static A2aServer twoClients() {
        A2aServerConfig config = config(false);
        config.setBearerTokens(List.of("token-a", "token-b"));
        return new A2aServer(engine, config);
    }

    @Test
    void aTaskIsVisibleOnlyToTheClientThatStartedIt() {
        A2aServer clients = twoClients();
        String send = send("approval", "mine", true);
        String taskA =
                rpc(clients, TOKEN_A, "SendMessage", send).at("/result/task/id").asText();
        assertThat(engine.getRuntimeService().getVariable(taskA, A2aServer.VAR_CLIENT))
                .isEqualTo(clientId("token-a"));

        assertThat(rpc(clients, TOKEN_A, "GetTask", "{\"id\":\"" + taskA + "\"}")
                        .at("/result/status/state")
                        .asText())
                .isEqualTo("TASK_STATE_WORKING");
        // B gets the same answer as for an unknown id
        JsonNode get = rpc(clients, TOKEN_B, "GetTask", "{\"id\":\"" + taskA + "\"}");
        assertThat(get.at("/error/code").asInt()).isEqualTo(-32001);
        assertThat(get.at("/error/data/0/reason").asText()).isEqualTo("TASK_NOT_FOUND");
        assertThat(rpc(clients, TOKEN_B, "CancelTask", "{\"id\":\"" + taskA + "\"}")
                        .at("/error/code")
                        .asInt())
                .isEqualTo(-32001);
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(taskA)
                        .count())
                .isEqualTo(1);

        // B cannot replay A's messageId: it starts a task of its own
        String replay =
                rpc(clients, TOKEN_B, "SendMessage", send).at("/result/task/id").asText();
        assertThat(replay).isNotEqualTo(taskA);
        assertThat(engine.getRuntimeService().getVariable(replay, A2aServer.VAR_CLIENT))
                .isEqualTo(clientId("token-b"));
        // A's replay still finds A's task
        assertThat(rpc(clients, TOKEN_A, "SendMessage", send)
                        .at("/result/task/id")
                        .asText())
                .isEqualTo(taskA);
    }

    static String clientId(String token) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return "client-" + java.util.HexFormat.of().formatHex(digest, 0, 6);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static Map<String, List<String>> bearer(String token) {
        return Map.of("A2A-Version", List.of("1.0"), "Authorization", List.of("Bearer " + token));
    }

    static A2aServer serverWith(List<String> tokens) {
        A2aServerConfig config = config(false);
        config.setBearerTokens(tokens);
        return new A2aServer(engine, config);
    }

    @Test
    void reorderingOrRevokingATokenDoesNotChangeAnotherClientsIdentityOrAccess() {
        A2aServer both = serverWith(List.of("order-a", "order-b"));
        String taskB = rpc(both, bearer("order-b"), "SendMessage", send("approval", "b's", true))
                .at("/result/task/id")
                .asText();
        assertThat(engine.getRuntimeService().getVariable(taskB, A2aServer.VAR_CLIENT))
                .isEqualTo(clientId("order-b"));

        // reordered: B keeps its task, A still does not see it
        A2aServer reordered = serverWith(List.of("order-b", "order-a"));
        assertThat(rpc(reordered, bearer("order-b"), "GetTask", "{\"id\":\"" + taskB + "\"}")
                        .at("/result/status/state")
                        .asText())
                .isEqualTo("TASK_STATE_WORKING");
        assertThat(rpc(reordered, bearer("order-a"), "GetTask", "{\"id\":\"" + taskB + "\"}")
                        .at("/error/code")
                        .asInt())
                .isEqualTo(-32001);

        // A revoked: B keeps its task and its identity, the revoked token is refused
        A2aServer revoked = serverWith(List.of("order-b"));
        assertThat(rpc(revoked, bearer("order-b"), "GetTask", "{\"id\":\"" + taskB + "\"}")
                        .at("/result/status/state")
                        .asText())
                .isEqualTo("TASK_STATE_WORKING");
        assertThat(revoked.handle("{}", bearer("order-a")).status()).isEqualTo(401);

        // A revoked and then a new token added where A was: the newcomer does not inherit B's (or A's) tasks
        A2aServer replaced = serverWith(List.of("order-c", "order-b"));
        assertThat(rpc(replaced, bearer("order-c"), "GetTask", "{\"id\":\"" + taskB + "\"}")
                        .at("/error/code")
                        .asInt())
                .isEqualTo(-32001);
    }

    @Test
    void aNamedClientIsIdentifiedByItsNameAndIsolatedFromOthers() {
        A2aServerConfig config = config(false);
        config.setBearerTokens(List.of("bare-token"));
        A2aServerConfig.Client partner = new A2aServerConfig.Client();
        partner.setToken("partner-token");
        config.getClients().put("partner", partner);
        A2aServer named = new A2aServer(engine, config);

        String task = rpc(named, bearer("partner-token"), "SendMessage", send("approval", "named", true))
                .at("/result/task/id")
                .asText();
        assertThat(engine.getRuntimeService().getVariable(task, A2aServer.VAR_CLIENT))
                .isEqualTo("partner");
        assertThat(rpc(named, bearer("partner-token"), "GetTask", "{\"id\":\"" + task + "\"}")
                        .at("/result/status/state")
                        .asText())
                .isEqualTo("TASK_STATE_WORKING");
        assertThat(rpc(named, bearer("bare-token"), "GetTask", "{\"id\":\"" + task + "\"}")
                        .at("/error/code")
                        .asInt())
                .isEqualTo(-32001);
        // the bare token keeps its derived id next to a named client
        String bare = rpc(named, bearer("bare-token"), "SendMessage", send("approval", "bare", true))
                .at("/result/task/id")
                .asText();
        assertThat(engine.getRuntimeService().getVariable(bare, A2aServer.VAR_CLIENT))
                .isEqualTo(clientId("bare-token"));
        assertThat(named.agentCard("http://host/a2a").body()).contains("Bearer");
    }

    @Test
    void duplicateTokensAndBadClientNamesAreRefusedAtStartup() {
        assertThatThrownBy(() -> serverWith(List.of("dup", "dup")))
                .isInstanceOf(A2aException.class)
                .hasMessageContaining("listed twice");

        A2aServerConfig sameAsBare = config(false);
        sameAsBare.setBearerTokens(List.of("shared"));
        A2aServerConfig.Client client = new A2aServerConfig.Client();
        client.setToken("shared");
        sameAsBare.getClients().put("partner", client);
        assertThatThrownBy(() -> new A2aServer(engine, sameAsBare))
                .isInstanceOf(A2aException.class)
                .hasMessageContaining("also used by another client");

        A2aServerConfig twoClients = config(false);
        twoClients.setBearerTokens(List.of());
        twoClients.getClients().put("one", client);
        twoClients.getClients().put("two", client);
        assertThatThrownBy(() -> new A2aServer(engine, twoClients))
                .isInstanceOf(A2aException.class)
                .hasMessageContaining("also used by another client");

        for (String name : List.of("anonymous", "client-abc", "bad name")) {
            A2aServerConfig bad = config(false);
            bad.setBearerTokens(List.of());
            A2aServerConfig.Client c = new A2aServerConfig.Client();
            c.setToken("tok-" + name);
            bad.getClients().put(name, c);
            assertThatThrownBy(() -> new A2aServer(engine, bad)).isInstanceOf(A2aException.class);
        }
        for (String padded : List.of("x ", " x", "x\n")) {
            assertThatThrownBy(() -> serverWith(List.of("x", padded)))
                    .isInstanceOf(A2aException.class)
                    .hasMessageContaining("whitespace");
            A2aServerConfig paddedClient = config(false);
            paddedClient.setBearerTokens(List.of());
            A2aServerConfig.Client pc = new A2aServerConfig.Client();
            pc.setToken(padded);
            paddedClient.getClients().put("agent", pc);
            assertThatThrownBy(() -> new A2aServer(engine, paddedClient)).hasMessageContaining("whitespace");
        }
        A2aServerConfig noToken = config(false);
        noToken.setBearerTokens(List.of());
        noToken.getClients().put("agent", new A2aServerConfig.Client());
        assertThatThrownBy(() -> new A2aServer(engine, noToken)).hasMessageContaining("token is required");

        A2aServerConfig contradiction = config(true);
        contradiction.getClients().put("agent", client);
        assertThatThrownBy(() -> new A2aServer(engine, contradiction)).hasMessageContaining("contradicts");
    }

    @Test
    void aClientCannotContinueAnotherClientsTask() {
        A2aServer clients = twoClients();
        String taskA = rpc(clients, TOKEN_A, "SendMessage", send("ask", "start", false))
                .at("/result/task/id")
                .asText();
        String followUp = "{\"message\":{\"messageId\":\"b-1\",\"role\":\"ROLE_USER\",\"taskId\":\"" + taskA
                + "\",\"parts\":[{\"text\":\"2024\"}]}}";
        assertThat(rpc(clients, TOKEN_B, "SendMessage", followUp)
                        .at("/error/code")
                        .asInt())
                .isEqualTo(-32001);
        // still waiting for A
        assertThat(rpc(clients, TOKEN_A, "GetTask", "{\"id\":\"" + taskA + "\"}")
                        .at("/result/status/state")
                        .asText())
                .isEqualTo("TASK_STATE_INPUT_REQUIRED");
    }

    @Test
    void aMessageIdOfMoreThan255CharactersIsInvalid() {
        String longId = "x".repeat(256);
        JsonNode response = rpc(
                "SendMessage",
                "{\"message\":{\"messageId\":\"" + longId
                        + "\",\"role\":\"ROLE_USER\",\"parts\":[{\"text\":\"x\"}],\"metadata\":{\"skillId\":\"echo\"}}}");
        assertThat(response.at("/error/code").asInt()).isEqualTo(-32602);
        assertThat(response.at("/error/data/0/fieldViolations/0/field").asText())
                .isEqualTo("message.messageId");
        String max = "y".repeat(255);
        JsonNode accepted = rpc(
                "SendMessage",
                "{\"message\":{\"messageId\":\"" + max
                        + "\",\"role\":\"ROLE_USER\",\"parts\":[{\"text\":\"x\"}],\"metadata\":{\"skillId\":\"echo\"}}}");
        assertThat(accepted.at("/result/task/status/state").asText()).isEqualTo("TASK_STATE_COMPLETED");
    }

    @Test
    void concurrentSendsWithOneMessageIdStartOneInstance() throws Exception {
        String params = send("approval", "race", true);
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<java.util.concurrent.Future<String>> results = new java.util.ArrayList<>();
            for (int i = 0; i < 4; i++) {
                Callable<String> call = () -> {
                    go.await();
                    return rpc("SendMessage", params).at("/result/task/id").asText();
                };
                results.add(pool.submit(call));
            }
            go.countDown();
            String first = results.get(0).get();
            for (java.util.concurrent.Future<String> result : results) {
                assertThat(result.get()).isEqualTo(first);
            }
            String messageId = Json.parse(params, "p").at("/message/messageId").asText();
            assertThat(engine.getRuntimeService()
                            .createProcessInstanceQuery()
                            .processInstanceBusinessKey(messageId)
                            .count())
                    .isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void theStatusMessageNeverCarriesAnOperatorsDeleteReason() {
        String id = rpc("SendMessage", send("approval", "x", true))
                .at("/result/task/id")
                .asText();
        engine.getRuntimeService().deleteProcessInstance(id, "secret operator reason");
        JsonNode task = rpc("GetTask", "{\"id\":\"" + id + "\"}").get("result");
        assertThat(task.at("/status/state").asText()).isEqualTo("TASK_STATE_FAILED");
        assertThat(task.at("/status/message/parts/0/text").asText()).isEqualTo("The process was terminated");
    }

    @Test
    void aMissingOutputIsLoggedOnceNoMatterHowOftenTheTaskIsRead() {
        Logger logger = (Logger) LoggerFactory.getLogger(A2aServer.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            String id = rpc("SendMessage", send("incomplete", "x", false))
                    .at("/result/task/id")
                    .asText();
            for (int i = 0; i < 3; i++) {
                rpc("GetTask", "{\"id\":\"" + id + "\"}");
            }
            assertThat(appender.list)
                    .filteredOn(event -> event.getFormattedMessage().contains(id))
                    .extracting(ILoggingEvent::getLevel)
                    .containsExactly(Level.WARN);
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void anIncidentIsReportedInTheWorkingTasksStatusMessage() {
        String id = rpc("SendMessage", send("stuck", "x", true))
                .at("/result/task/id")
                .asText();
        JsonNode before = rpc("GetTask", "{\"id\":\"" + id + "\"}").get("result");
        assertThat(before.at("/status/state").asText()).isEqualTo("TASK_STATE_WORKING");
        assertThat(before.at("/status/message").isMissingNode()).isTrue();

        Job job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(id)
                .singleResult();
        engine.getManagementService().setJobRetries(job.getId(), 0);
        assertThat(engine.getRuntimeService()
                        .createIncidentQuery()
                        .processInstanceId(id)
                        .count())
                .isEqualTo(1);

        JsonNode after = rpc("GetTask", "{\"id\":\"" + id + "\"}").get("result");
        assertThat(after.at("/status/state").asText()).isEqualTo("TASK_STATE_WORKING");
        assertThat(after.at("/status/message/parts/0/text").asText())
                .isEqualTo("The process is blocked by an incident and waits for an operator");
    }

    @Test
    void theAgentCardIsCacheablePubliclyOnlyWithAConfiguredPublicUrl() {
        A2aHttpResponse derived = server.agentCard("http://evil.example/a2a");
        assertThat(derived.headers())
                .containsEntry("Cache-Control", "private, max-age=60")
                .containsEntry("Vary", "Host");
        A2aServerConfig configured = config(true);
        configured.setPublicUrl("https://agent.example.com/a2a");
        A2aHttpResponse fixed = new A2aServer(engine, configured).agentCard("http://evil.example/a2a");
        assertThat(fixed.headers()).containsEntry("Cache-Control", "max-age=60").doesNotContainKey("Vary");
        assertThat(Json.parse(fixed.body(), "card")
                        .at("/supportedInterfaces/0/url")
                        .asText())
                .isEqualTo("https://agent.example.com/a2a");
    }

    @Test
    void aMalformedPublicUrlStopsTheServer() {
        A2aServerConfig bad = config(true);
        bad.setPublicUrl("not a url");
        assertThatThrownBy(() -> new A2aServer(engine, bad)).hasMessageContaining("public-url");
        A2aServerConfig ftp = config(true);
        ftp.setPublicUrl("ftp://agent.example.com/a2a");
        assertThatThrownBy(() -> new A2aServer(engine, ftp)).hasMessageContaining("public-url");
        A2aServerConfig userInfo = config(true);
        userInfo.setPublicUrl("https://user:pw@agent.example.com/a2a");
        assertThatThrownBy(() -> new A2aServer(engine, userInfo)).hasMessageContaining("public-url");
    }

    @Test
    void invalidConfigurationAndLowHistoryStopTheServer() {
        A2aServerConfig noAuth = config(true);
        noAuth.setAllowAnonymous(false);
        assertThatThrownBy(() -> new A2aServer(engine, noAuth)).hasMessageContaining("allow-anonymous");
        A2aServerConfig noSkills = config(true);
        noSkills.getSkills().clear();
        assertThatThrownBy(() -> new A2aServer(engine, noSkills)).hasMessageContaining("at least one skill");
        A2aServerConfig noOutput = config(true);
        noOutput.getSkills().get("echo").setProcessDefinitionKey(" ");
        assertThatThrownBy(() -> new A2aServer(engine, noOutput)).hasMessageContaining("process-definition-key");

        org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration low =
                new org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration();
        low.setJdbcUrl("jdbc:h2:mem:a2a-low-history;DB_CLOSE_DELAY=1000");
        low.setJobExecutorActivate(false);
        low.setHistory("activity");
        ProcessEngine lowEngine = low.buildProcessEngine();
        try {
            assertThatThrownBy(() -> new A2aServer(lowEngine, config(true))).hasMessageContaining("audit or full");
        } finally {
            lowEngine.close();
        }
    }
}
