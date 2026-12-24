/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.awseventbridge.StubEventbridge.Reply;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.AwsDeliveryException;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.PutEventsAction;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.ScheduleAction;
import java.net.ServerSocket;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;

/**
 * The failure paths of {@code eventbridge-schedule} (and of an unreachable endpoint for both operations): the answers
 * AWS gives that LocalStack does not (throttling, a refusal of the time or of the role) come from a local server of
 * the real wire protocol ({@link StubEventbridge}, a stub, with the real SDK client); a refused connection is real.
 */
class ScheduleFailureTest {

    private static final String QUEUE = "arn:aws:sqs:us-east-1:123456789012:delivery-checks";
    private static final String ROLE = "arn:aws:iam::123456789012:role/scheduler-invoke";
    private static final String ARN = "arn:aws:scheduler:us-east-1:123456789012:schedule/default/n";

    private static Map<String, Object> schedule(Instant at, String target, String role) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("name", "n");
        parameters.put("at", at.truncatedTo(ChronoUnit.SECONDS).toString());
        parameters.put("targetArn", target);
        parameters.put("roleArn", role);
        parameters.put("deliveryMode", "IMMEDIATE");
        return parameters;
    }

    private static Instant later() {
        return Instant.now().plus(1, ChronoUnit.DAYS);
    }

    @Test
    void throttlingIsRetriedBySdkWithinTheApiCallTimeoutAndASuccessCreatesOneSchedule() {
        try (StubEventbridge stub = new StubEventbridge();
                AwsEventbridgeRegistry registry = new AwsEventbridgeRegistry(stub.config())) {
            stub.reply(new Reply(429, "ThrottlingException", "{\"Message\":\"slow down\"}"))
                    .reply(new Reply(200, null, "{\"ScheduleArn\":\"" + ARN + "\"}"));

            var outcome = ScheduleAction.execute(registry, schedule(later(), QUEUE, ROLE), true);

            assertThat(outcome.result().scheduleArn()).isEqualTo(ARN);
            assertThat(stub.calls()).isEqualTo(2);
            assertThat(stub.requests().get(0).get("ClientToken").asText())
                    .isEqualTo(stub.requests().get(1).get("ClientToken").asText())
                    .startsWith("operaton-");
        }
    }

    @Test
    void persistentThrottlingFailsTheCallNamingStatusCodeAndRequestIdButNotTheServiceText() {
        try (StubEventbridge stub = new StubEventbridge();
                AwsEventbridgeRegistry registry = new AwsEventbridgeRegistry(stub.config())) {
            for (int i = 0; i < 10; i++) {
                stub.reply(new Reply(429, "ThrottlingException", "{\"Message\":\"slow down secret-text-3\"}"));
            }

            assertThatThrownBy(() -> ScheduleAction.execute(registry, schedule(later(), QUEUE, ROLE), true))
                    .isInstanceOf(AwsDeliveryException.class)
                    .hasMessage(
                            "CreateSchedule failed: AWS answered HTTP 429 ThrottlingException (request id stub-request-1)");
            assertThat(stub.calls()).as("the SDK retried before giving up").isGreaterThan(1);
        }
    }

    @Test
    void aTimeInThePastIsPassedOnAndTheRefusalOfAwsReachesTheCaller() {
        try (StubEventbridge stub = new StubEventbridge();
                AwsEventbridgeRegistry registry = new AwsEventbridgeRegistry(stub.config())) {
            stub.reply(
                    new Reply(400, "ValidationException", "{\"Message\":\"the time is in the past secret-time-4\"}"));
            Instant past = Instant.now().minus(2, ChronoUnit.HOURS);

            assertThatThrownBy(() -> ScheduleAction.execute(registry, schedule(past, QUEUE, ROLE), true))
                    .isInstanceOf(AwsDeliveryException.class)
                    .hasMessage(
                            "CreateSchedule failed: AWS answered HTTP 400 ValidationException (request id stub-request-1)");

            String expression = stub.requests().get(0).get("ScheduleExpression").asText();
            assertThat(expression)
                    .isEqualTo("at("
                            + past.truncatedTo(ChronoUnit.SECONDS).toString().substring(0, 19) + ")");
            assertThat(stub.calls()).isEqualTo(1);
        }
    }

    @Test
    void aMalformedTargetOrRoleFailsBeforeAnyCallWithoutQuotingIt() {
        try (StubEventbridge stub = new StubEventbridge();
                AwsEventbridgeRegistry registry = new AwsEventbridgeRegistry(stub.config())) {

            assertThatThrownBy(() -> ScheduleAction.execute(registry, schedule(later(), "queue-secret-5", ROLE), true))
                    .hasMessageContaining("the target ARN must be an ARN")
                    .hasMessageNotContaining("secret-5");
            assertThatThrownBy(() -> ScheduleAction.execute(registry, schedule(later(), QUEUE, "role-secret-6"), true))
                    .hasMessageContaining("the role ARN must be an ARN")
                    .hasMessageNotContaining("secret-6");
            assertThat(stub.calls()).isZero();
        }
    }

    @Test
    void aRoleOrTargetThatDoesNotExistAtAwsFailsTheCallWithTheCode() {
        try (StubEventbridge stub = new StubEventbridge();
                AwsEventbridgeRegistry registry = new AwsEventbridgeRegistry(stub.config())) {
            stub.reply(new Reply(404, "ResourceNotFoundException", "{\"Message\":\"role secret-role-7 not found\"}"));

            assertThatThrownBy(() -> ScheduleAction.execute(registry, schedule(later(), QUEUE, ROLE), true))
                    .isInstanceOf(AwsDeliveryException.class)
                    .hasMessage(
                            "CreateSchedule failed: AWS answered HTTP 404 ResourceNotFoundException (request id stub-request-1)");
        }
    }

    @Test
    void aRefusedConnectionFailsBothOperationsWithoutAnAnswerOfAws() throws Exception {
        int port;
        try (ServerSocket free = new ServerSocket(0)) {
            port = free.getLocalPort();
        }
        AwsEventbridgeConfig config = new AwsEventbridgeConfig();
        config.setEndpoint("http://localhost:" + port);
        config.setRegion("us-east-1");
        config.setAccessKey("a");
        config.setSecretKey("b");
        config.setRequestTimeout(Duration.ofSeconds(2));
        config.setConnectTimeout(Duration.ofSeconds(2));
        config.setApiCallTimeout(Duration.ofSeconds(6));
        config.setMaxCallDuration(Duration.ofSeconds(10));
        try (AwsEventbridgeRegistry registry = new AwsEventbridgeRegistry(config)) {

            assertThatThrownBy(() -> ScheduleAction.execute(registry, schedule(later(), QUEUE, ROLE), true))
                    .isInstanceOf(AwsDeliveryException.class)
                    .hasMessageStartingWith("CreateSchedule failed: no usable answer from AWS")
                    .hasMessageContaining("ConnectException");
            Map<String, Object> put = new HashMap<>(
                    Map.of("source", "s", "detailType", "t", "detail", "{}", "deliveryMode", "IMMEDIATE"));
            assertThatThrownBy(() -> PutEventsAction.execute(registry, put, true))
                    .isInstanceOf(AwsDeliveryException.class)
                    .hasMessageStartingWith("PutEvents failed: no usable answer from AWS")
                    .hasMessageContaining("ConnectException");
        }
    }

    @Test
    void anAfterCommitScheduleThatAwsRefusesIsLoggedAtErrorWithTheScheduleAndTheCode() {
        try (StubEventbridge stub = new StubEventbridge();
                LogCapture log = new LogCapture()) {
            stub.reply(new Reply(403, "AccessDeniedException", "{\"Message\":\"not allowed secret-text-8\"}"));
            AwsEventbridgePlugin plugin = EngineSupport.plugin(stub.config());
            ProcessEngine engine = EngineSupport.standalone(plugin);
            try {
                String id = ProcessSupport.id("schedule-fail");
                ProcessSupport.deploy(
                        engine,
                        id,
                        EngineSupport.model(
                                id, true, "eventbridge-schedule", EngineSupport.scheduleInputs(), Map.of(), null));
                Map<String, Object> variables =
                        EngineSupport.variables(EngineSupport.scheduleInputs(), new HashMap<>());
                variables.put("name", "late-check");
                variables.put("at", later().toString());
                variables.put("targetArn", QUEUE);
                variables.put("roleArn", ROLE);

                ProcessSupport.start(engine, id, variables);

                await().atMost(Duration.ofSeconds(15)).until(() -> log.text().contains("was NOT delivered"));
                assertThat(log.text())
                        .contains("ERROR")
                        .contains("Schedule 'late-check'")
                        .contains("AccessDeniedException")
                        .doesNotContain("secret-text-8");
            } finally {
                engine.close();
                plugin.close();
            }
        }
    }
}
