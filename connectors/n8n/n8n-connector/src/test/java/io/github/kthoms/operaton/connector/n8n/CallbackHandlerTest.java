/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.n8n;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** The signed callback against a real embedded engine: starting a process, correlating a message, and refusals. */
class CallbackHandlerTest {

    static final String SECRET = "callback-secret-0123456789abcdef0123";
    static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    N8nCallbackHandler handler;

    @BeforeEach
    void setUp() {
        Deployment deployment = engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/callback.bpmn")
                .deploy();
        engine.manageDeployment(deployment);
        handler = handler(config());
    }

    private static CallbackConfig config() {
        CallbackConfig config = new CallbackConfig();
        config.setSecret(SECRET);
        config.setAllowedMessages(Set.of("n8n-result"));
        config.setAllowedProcessDefinitions(Set.of("n8n-started-by-callback"));
        return config;
    }

    private static N8nCallbackHandler handler(CallbackConfig config) {
        return new N8nCallbackHandler(engine.getRuntimeService(), config, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private N8nCallbackHandler.Response send(String json) {
        return send(json, Long.toString(NOW.getEpochSecond()));
    }

    private N8nCallbackHandler.Response send(String json, String timestamp) {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        return handler.handle(timestamp, N8nCallbackHandler.signature(SECRET, timestamp, body), body);
    }

    private ProcessInstance waiting(String businessKey) {
        return engine.getRuntimeService().startProcessInstanceByKey("n8n-wait-for-result", businessKey);
    }

    private long running(String key) {
        return engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processDefinitionKey(key)
                .count();
    }

    // round 1

    @Test
    void aSignedCallbackCorrelatesTheMessageAndSetsTypedVariables() {
        ProcessInstance instance = waiting("emp-1");

        var response = send("{\"messageName\":\"n8n-result\",\"businessKey\":\"emp-1\",\"variables\":"
                + "{\"accountsCreated\":3,\"ok\":true,\"ratio\":0.5,\"note\":\"done\",\"details\":{\"mail\":\"x\"}}}");

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.body()).contains("\"result\":\"correlated\"").contains(instance.getId());
        var history = engine.getHistoryService();
        assertThat(history.createHistoricProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .finished()
                        .count())
                .isEqualTo(1);
        assertThat(value(instance, "accountsCreated")).isEqualTo(3L);
        assertThat(value(instance, "ok")).isEqualTo(true);
        assertThat(value(instance, "ratio")).isEqualTo(0.5);
        assertThat(value(instance, "note")).isEqualTo("done");
        assertThat(value(instance, "details")).isEqualTo("{\"mail\":\"x\"}");
    }

    @Test
    void aSignedCallbackCanCorrelateByProcessInstanceId() {
        ProcessInstance instance = waiting("emp-2");

        var response = send("{\"messageName\":\"n8n-result\",\"processInstanceId\":\"" + instance.getId() + "\"}");

        assertThat(response.status()).isEqualTo(200);
        assertThat(running("n8n-wait-for-result")).isZero();
    }

    @Test
    void aSignedCallbackStartsAnAllowedProcessWithTheBusinessKey() {
        var response = send("{\"processDefinitionKey\":\"n8n-started-by-callback\",\"businessKey\":\"bk-9\","
                + "\"variables\":{\"result\":\"ok\"}}");

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.body()).contains("\"result\":\"started\"");
        ProcessInstance started = engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processInstanceBusinessKey("bk-9")
                .singleResult();
        assertThat(engine.getRuntimeService().getVariable(started.getId(), "result"))
                .isEqualTo("ok");
    }

    @Test
    void aSignatureWithThePrefixAndInUpperCaseIsAccepted() {
        waiting("emp-3");
        byte[] body = "{\"messageName\":\"n8n-result\",\"businessKey\":\"emp-3\"}".getBytes(StandardCharsets.UTF_8);
        String timestamp = Long.toString(NOW.getEpochSecond());
        String signature = "sha256="
                + N8nCallbackHandler.signature(SECRET, timestamp, body).toUpperCase();

        assertThat(handler.handle(timestamp, signature, body).status()).isEqualTo(200);
    }

    // round 2

    @Test
    void aBadMissingOrWrongSignatureIsRefusedWith401AndNothingHappens() {
        waiting("emp-4");
        byte[] body = "{\"messageName\":\"n8n-result\",\"businessKey\":\"emp-4\"}".getBytes(StandardCharsets.UTF_8);
        String ts = Long.toString(NOW.getEpochSecond());
        String good = N8nCallbackHandler.signature(SECRET, ts, body);
        String flipped = (good.charAt(0) == 'a' ? "b" : "a") + good.substring(1);

        assertThat(handler.handle(ts, flipped, body).status()).isEqualTo(401);
        assertThat(handler.handle(ts, "zz", body).status()).isEqualTo(401);
        assertThat(handler.handle(ts, null, body).body()).contains("missing_signature");
        assertThat(handler.handle(
                                ts,
                                N8nCallbackHandler.signature("another-secret-0123456789abcdef012345", ts, body),
                                body)
                        .body())
                .contains("invalid_signature");
        assertThat(handler.handle(ts, good.substring(0, 20), body).status()).isEqualTo(401);
        assertThat(running("n8n-wait-for-result")).isEqualTo(1);
    }

    @Test
    void aBodyChangedAfterSigningAndATimestampChangedAfterSigningAreRefused() {
        waiting("emp-5");
        byte[] body = "{\"messageName\":\"n8n-result\",\"businessKey\":\"emp-5\"}".getBytes(StandardCharsets.UTF_8);
        String ts = Long.toString(NOW.getEpochSecond());
        String signature = N8nCallbackHandler.signature(SECRET, ts, body);
        byte[] changed = "{\"messageName\":\"n8n-result\",\"businessKey\":\"emp-6\"}".getBytes(StandardCharsets.UTF_8);

        assertThat(handler.handle(ts, signature, changed).status()).isEqualTo(401);
        assertThat(handler.handle(Long.toString(NOW.getEpochSecond() + 1), signature, body)
                        .status())
                .isEqualTo(401);
        assertThat(running("n8n-wait-for-result")).isEqualTo(1);
    }

    @Test
    void aStaleOrFutureTimestampIsRefusedAtTheToleranceBoundary() {
        waiting("emp-7");
        String json = "{\"messageName\":\"n8n-result\",\"businessKey\":\"emp-7\"}";
        long tolerance = Duration.ofMinutes(5).toSeconds();

        var stale = send(json, Long.toString(NOW.getEpochSecond() - tolerance - 1));
        var future = send(json, Long.toString(NOW.getEpochSecond() + tolerance + 1));
        assertThat(stale.status()).isEqualTo(401);
        assertThat(stale.body()).contains("stale_timestamp");
        assertThat(future.body()).contains("stale_timestamp");
        assertThat(running("n8n-wait-for-result")).isEqualTo(1);

        var atTheBoundary = send(json, Long.toString(NOW.getEpochSecond() - tolerance));
        assertThat(atTheBoundary.status()).isEqualTo(200);
    }

    @Test
    void aMissingOrMalformedTimestampIsRefused() {
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        assertThat(handler.handle(null, "ab", body).body()).contains("missing_timestamp");
        assertThat(handler.handle("12x", "ab", body).body()).contains("invalid_timestamp");
        assertThat(handler.handle("1".repeat(13), "ab", body).body()).contains("invalid_timestamp");
        assertThat(handler.handle("-5", "ab", body).body()).contains("invalid_timestamp");
    }

    @Test
    void aBodyOneByteOverTheCapIs413AndOneAtTheCapIsParsed() {
        String prefix = "{\"messageName\":\"n8n-result\",\"businessKey\":\"x\",\"variables\":{\"a\":\"";
        String suffix = "\"}}";
        int fill = CallbackConfig.MAX_BODY_BYTES - prefix.length() - suffix.length();
        byte[] atCap = (prefix + "y".repeat(fill) + suffix).getBytes(StandardCharsets.UTF_8);
        byte[] over = (prefix + "y".repeat(fill + 1) + suffix).getBytes(StandardCharsets.UTF_8);
        String ts = Long.toString(NOW.getEpochSecond());

        assertThat(handler.handle(ts, N8nCallbackHandler.signature(SECRET, ts, over), over)
                        .status())
                .isEqualTo(413);
        // at the cap the body is signed and parsed: the variable is over the string limit, a 400 from the parser stage
        var response = handler.handle(ts, N8nCallbackHandler.signature(SECRET, ts, atCap), atCap);
        assertThat(response.status()).isEqualTo(400);
        assertThat(response.body()).contains("malformed");
    }

    @Test
    void anEmptyNonJsonOrNonUtf8BodyIsMalformed() {
        String ts = Long.toString(NOW.getEpochSecond());
        for (byte[] body : new byte[][] {
            new byte[0],
            "not json".getBytes(StandardCharsets.UTF_8),
            "[1]".getBytes(StandardCharsets.UTF_8),
            new byte[] {'{', (byte) 0xC3, (byte) 0x28, '}'}
        }) {
            var response = handler.handle(ts, N8nCallbackHandler.signature(SECRET, ts, body), body);
            assertThat(response.status()).isEqualTo(400);
            assertThat(response.body()).contains("malformed");
        }
    }

    @Test
    void invalidRequestShapesAreRefused() {
        assertThat(send("{}").body()).contains("malformed");
        assertThat(send("{\"messageName\":\"n8n-result\",\"processDefinitionKey\":\"n8n-started-by-callback\"}")
                        .body())
                .contains("malformed");
        assertThat(send("{\"messageName\":\"n8n-result\"}").body()).contains("malformed");
        assertThat(send("{\"processDefinitionKey\":\"n8n-started-by-callback\",\"processInstanceId\":\"1\"}")
                        .body())
                .contains("malformed");
        assertThat(send("{\"processDefinitionKey\":\"n8n-started-by-callback\",\"extra\":1}")
                        .body())
                .contains("malformed");
        assertThat(send("{\"processDefinitionKey\":\"n8n-started-by-callback\",\"variables\":{\"bad name\":1}}")
                        .body())
                .contains("malformed");
        assertThat(send("{\"processDefinitionKey\":\"n8n-started-by-callback\",\"variables\":[1]}")
                        .body())
                .contains("malformed");
        assertThat(
                        send("{\"processDefinitionKey\":\"n8n-started-by-callback\",\"variables\":{\"n\":12345678901234567890}}")
                                .body())
                .contains("malformed");
        assertThat(running("n8n-started-by-callback")).isZero();
    }

    @Test
    void aDecimalADoubleHoldsExactlyIsAcceptedAndOneItWouldRoundIsRefused() {
        assertThat(send("{\"processDefinitionKey\":\"n8n-started-by-callback\",\"businessKey\":\"d1\","
                                + "\"variables\":{\"a\":0.1,\"b\":0.5}}")
                        .status())
                .isEqualTo(200);
        ProcessInstance started = engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processInstanceBusinessKey("d1")
                .singleResult();
        assertThat(engine.getRuntimeService().getVariable(started.getId(), "a")).isEqualTo(0.1);
        assertThat(engine.getRuntimeService().getVariable(started.getId(), "b")).isEqualTo(0.5);

        for (String refused : new String[] {"1e-400", "12345678901234567890.5"}) {
            var response = send("{\"processDefinitionKey\":\"n8n-started-by-callback\",\"businessKey\":\"d2\","
                    + "\"variables\":{\"x\":" + refused + "}}");
            assertThat(response.status()).as(refused).isEqualTo(400);
            assertThat(response.body()).as(refused).contains("malformed");
        }
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceBusinessKey("d2")
                        .count())
                .isZero();
    }

    @Test
    void oneHundredVariablesAreAcceptedAndOneHundredAndOneAreRefused() {
        assertThat(send(withVariables("v100", 100)).status()).isEqualTo(200);
        var refused = send(withVariables("v101", 101));
        assertThat(refused.status()).isEqualTo(400);
        assertThat(refused.body()).contains("malformed");
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceBusinessKey("v101")
                        .count())
                .isZero();
    }

    private static String withVariables(String businessKey, int count) {
        StringBuilder json = new StringBuilder(
                        "{\"processDefinitionKey\":\"n8n-started-by-callback\",\"businessKey\":\"")
                .append(businessKey)
                .append("\",\"variables\":{");
        for (int i = 0; i < count; i++) {
            json.append(i == 0 ? "" : ",").append("\"v").append(i).append("\":").append(i);
        }
        return json.append("}}").toString();
    }

    @Test
    void aTextVariableOneOverTheLimitIsRefusedAndOneAtTheLimitIsAccepted() {
        CallbackConfig config = config();
        config.setStringVariableLimit(10);
        handler = handler(config);

        assertThat(send("{\"processDefinitionKey\":\"n8n-started-by-callback\",\"variables\":{\"v\":\"" + "a".repeat(11)
                                + "\"}}")
                        .status())
                .isEqualTo(400);
        assertThat(send("{\"processDefinitionKey\":\"n8n-started-by-callback\",\"variables\":{\"v\":\"" + "a".repeat(10)
                                + "\"}}")
                        .status())
                .isEqualTo(200);
    }

    @Test
    void aMessageOrProcessThatIsNotAllowListedIs403() {
        waiting("emp-8");
        var message = send("{\"messageName\":\"n8n-other\",\"businessKey\":\"emp-8\"}");
        var process = send("{\"processDefinitionKey\":\"n8n-not-allowed\"}");

        assertThat(message.status()).isEqualTo(403);
        assertThat(process.status()).isEqualTo(403);
        assertThat(running("n8n-not-allowed")).isZero();
        assertThat(running("n8n-wait-for-result")).isEqualTo(1);
    }

    @Test
    void aCorrelationNeverStartsAProcessThroughAMessageStartEventOfTheSameName() {
        var model = org.operaton.bpm.model.bpmn.Bpmn.createExecutableProcess("n8n-message-start")
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .message("n8n-result")
                .userTask()
                .endEvent()
                .done();
        engine.manageDeployment(engine.getRepositoryService()
                .createDeployment()
                .addModelInstance("message-start.bpmn", model)
                .deploy());

        var response = send("{\"messageName\":\"n8n-result\",\"businessKey\":\"nobody\"}");

        assertThat(response.status()).isEqualTo(404);
        assertThat(response.body()).contains("no_match");
        assertThat(running("n8n-message-start")).isZero();
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processDefinitionKey("n8n-message-start")
                        .count())
                .isZero();
    }

    @Test
    void aMessageNobodyWaitsForIs404SoThatN8nCanRetry() {
        var response = send("{\"messageName\":\"n8n-result\",\"businessKey\":\"nobody\"}");

        assertThat(response.status()).isEqualTo(404);
        assertThat(response.body()).contains("no_match");
        // the refused attempt is not remembered: the same callback works once the process waits
        waiting("nobody");
        assertThat(send("{\"messageName\":\"n8n-result\",\"businessKey\":\"nobody\"}")
                        .status())
                .isEqualTo(200);
    }

    // round 3

    @Test
    void aRepeatedSignatureIsADuplicateAndCorrelatesNothingTwice() {
        waiting("emp-9");
        String json = "{\"messageName\":\"n8n-result\",\"businessKey\":\"emp-9\"}";

        assertThat(send(json).body()).contains("correlated");
        // a second process with the same business key waits: a repeat must not touch it
        waiting("emp-9");
        var repeat = send(json);

        assertThat(repeat.status()).isEqualTo(200);
        assertThat(repeat.body()).contains("duplicate");
        assertThat(running("n8n-wait-for-result")).isEqualTo(1);
    }

    @Test
    void aStartThatFailsIsNotRememberedAndCanBeRepeated() {
        String json = "{\"processDefinitionKey\":\"n8n-started-by-callback\",\"businessKey\":\"bk-f\"}";
        engine.getRepositoryService()
                .createProcessDefinitionQuery()
                .processDefinitionKey("n8n-started-by-callback")
                .list();
        engine.getRepositoryService()
                .deleteDeployment(
                        engine.getRepositoryService()
                                .createDeploymentQuery()
                                .list()
                                .get(0)
                                .getId(),
                        true);

        assertThatThrownBy(() -> send(json)).hasMessageContaining("n8n-started-by-callback");

        Deployment deployment = engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/callback.bpmn")
                .deploy();
        engine.manageDeployment(deployment);
        assertThat(send(json).body()).contains("started");
    }

    // configuration

    @Test
    void theHandlerRefusesAnInvalidConfigurationAtStartup() {
        CallbackConfig noSecret = config();
        noSecret.setSecret(null);
        assertThatThrownBy(() -> handler(noSecret)).hasMessageContaining("callback.secret is required");
        CallbackConfig shortSecret = config();
        shortSecret.setSecret("short");
        assertThatThrownBy(() -> handler(shortSecret)).hasMessageContaining("at least 32");
        CallbackConfig nothingAllowed = config();
        nothingAllowed.setAllowedMessages(Set.of());
        nothingAllowed.setAllowedProcessDefinitions(Set.of());
        assertThatThrownBy(() -> handler(nothingAllowed)).hasMessageContaining("allowed-messages");
        CallbackConfig badTolerance = config();
        badTolerance.setTimestampTolerance(Duration.ZERO);
        assertThatThrownBy(() -> handler(badTolerance)).hasMessageContaining("timestamp-tolerance");
        CallbackConfig badRemembered = config();
        badRemembered.setRememberedSignatures(0);
        assertThatThrownBy(() -> handler(badRemembered)).hasMessageContaining("remembered-signatures");
        CallbackConfig badLimit = config();
        badLimit.setStringVariableLimit(4001);
        assertThatThrownBy(() -> handler(badLimit)).hasMessageContaining("string-variable-limit");
    }

    @Test
    void theSecretNeverAppearsInToStringOrInARefusalMessage() {
        assertThat(config().toString()).doesNotContain(SECRET).contains("secret hidden");
        CallbackConfig shortSecret = config();
        shortSecret.setSecret("short-secret-value");
        assertThatThrownBy(() -> handler(shortSecret)).hasMessageNotContaining("short-secret-value");
    }

    private Object value(ProcessInstance instance, String name) {
        return engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(name)
                .singleResult()
                .getValue();
    }
}
