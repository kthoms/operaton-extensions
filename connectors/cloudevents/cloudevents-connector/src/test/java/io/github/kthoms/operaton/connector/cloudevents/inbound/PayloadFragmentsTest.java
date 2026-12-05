/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.inbound;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.cloudevents.LogCapture;
import io.github.kthoms.operaton.connector.cloudevents.inbound.idempotency.InMemoryIdempotencyStore;
import io.github.kthoms.operaton.connector.cloudevents.outbound.CloudEventTarget;
import io.github.kthoms.operaton.connector.cloudevents.outbound.EmitAction;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * The class "a payload fragment ends up in an error": Jackson quotes the offending input in its messages (and its
 * exception carries the source), and event data and process variables may hold secrets. Every site of the extension
 * that reports a JSON failure is one row of the table: the secret must be in none of the response body, the log
 * (message and stack traces) and the exception (message, causes and stack trace). A fresh site that reports a parser
 * message fails here when it is added as a row.
 */
@Deployment(resources = "bpmn/starters.bpmn")
class PayloadFragmentsTest {

    @RegisterExtension
    static ProcessEngineExtension engine =
            ProcessEngineExtension.builder().closeEngineAfterAllTests().build();

    private static final String SECRET = "hunter2";

    /** One site; {@code observe} runs it and returns everything the sender or a user could read. */
    private record Site(String name, Supplier<String> observe) {}

    private CloudEventsHandler handler() {
        return CloudEventsHandler.builder(
                        engine.getProcessEngine().getRuntimeService(),
                        engine.getProcessEngine().getRepositoryService())
                .route(CloudEventRoute.builder("p")
                        .type("com.acme.order.placed")
                        .processDefinitionKey("starter")
                        .businessKey("$.orderId")
                        .build())
                .idempotencyStore(new InMemoryIdempotencyStore())
                .verifier(TokenVerifier.builder().token(Events.TOKEN).build())
                .allowedOrigins(List.of("trusted.example.com"))
                .build();
    }

    private static String response(DeliveryResponse response) {
        return response.status() + " " + response.code() + " " + response.message() + " " + response.body();
    }

    private static String thrown(Runnable action) {
        try {
            action.run();
        } catch (RuntimeException e) {
            StringWriter trace = new StringWriter();
            e.printStackTrace(new PrintWriter(trace));
            return e.getMessage() + "\n" + trace;
        }
        throw new AssertionError("expected a failure");
    }

    private static Map<String, Object> emit(Object data) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("type", "com.acme.order.shipped");
        parameters.put("source", "/operaton");
        parameters.put("data", data);
        return parameters;
    }

    private static CloudEventTarget target() {
        return CloudEventTarget.builder("t").url("http://localhost:1/e").build();
    }

    private static DeliveryRequest structured(String json) {
        return DeliveryRequest.builder()
                .header("Content-Type", "application/cloudevents+json")
                .header("Authorization", "Bearer " + Events.TOKEN)
                .body(json.getBytes(StandardCharsets.UTF_8))
                .build();
    }

    @Test
    void noSiteReportsAFragmentOfTheInput() {
        CloudEventsHandler handler = handler();
        List<Site> sites = List.of(
                new Site(
                        "inbound data, unquoted token",
                        () -> response(handler.handle(Events.binary(Events.event(
                                                "l-1", "com.acme.order.placed", null, "{\"orderId\": " + SECRET + "}")
                                        .build())
                                .build()))),
                new Site(
                        "inbound data, token after a complete value",
                        () -> response(handler.handle(Events.binary(Events.event(
                                                "l-2",
                                                "com.acme.order.placed",
                                                null,
                                                "{\"orderId\": \"1\"} " + SECRET + " trailing")
                                        .build())
                                .build()))),
                new Site(
                        "inbound data, truncated",
                        () -> response(handler.handle(Events.binary(Events.event(
                                                "l-3",
                                                "com.acme.order.placed",
                                                null,
                                                "{\"password\": \"" + SECRET + "\"")
                                        .build())
                                .build()))),
                new Site(
                        "inbound structured envelope, unquoted token",
                        () -> response(handler.handle(structured(
                                "{\"specversion\":\"1.0\",\"id\":\"l-4\",\"type\":\"com.acme.order.placed\",\"source\":\"/s\",\"data\":"
                                        + SECRET + "}")))),
                new Site(
                        "inbound structured envelope, not JSON at all",
                        () -> response(handler.handle(structured(SECRET)))),
                new Site(
                        "outbound data text declared JSON",
                        () -> thrown(() -> EmitAction.buildEvent(emit("{\"k\": " + SECRET + "}"), target(), null))),
                new Site(
                        "outbound data text declared JSON, truncated",
                        () -> thrown(() ->
                                EmitAction.buildEvent(emit("{\"password\": \"" + SECRET + "\""), target(), null))),
                new Site(
                        "outbound data that cannot be serialized",
                        () -> thrown(() -> EmitAction.buildEvent(
                                emit(Map.of("k", new Object() {
                                    @SuppressWarnings("unused")
                                    private final String hidden = SECRET;
                                })),
                                target(),
                                null))));

        for (Site site : sites) {
            String observed;
            String log;
            try (LogCapture capture = new LogCapture()) {
                observed = site.observe().get();
                log = capture.text();
            }
            assertThat(observed).as("%s: response or exception", site.name()).doesNotContain(SECRET);
            assertThat(log).as("%s: log", site.name()).doesNotContain(SECRET);
            assertThat(observed).as("%s: reports something", site.name()).isNotBlank();
        }
    }

    @Test
    void theLocationOfTheFailureIsStillReported() {
        DeliveryResponse r = handler()
                .handle(Events.binary(
                                Events.event("loc-1", "com.acme.order.placed", null, "{\"orderId\": " + SECRET + "}")
                                        .build())
                        .build());

        assertThat(r.status()).isEqualTo(422);
        assertThat(r.message()).contains("not valid JSON").containsPattern("line \\d+, column \\d+");
    }
}
