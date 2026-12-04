/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.cloudevents.CloudEventsConnectorPlugin;
import io.github.kthoms.operaton.connector.cloudevents.EngineSupport;
import io.github.kthoms.operaton.connector.cloudevents.outbound.CloudEventTarget;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * Both directions over real HTTP: a process sends a CloudEvent (binary or structured) to the JDK server of the same
 * plugin, which starts another process. Also the server's own behaviour at the HTTP level.
 */
@Deployment(resources = {"bpmn/emit.bpmn", "bpmn/starters.bpmn"})
class RoundTripTest {

    private static final String TOKEN = "round-trip-token";
    private static final CloudEventsConnectorPlugin PLUGIN = new CloudEventsConnectorPlugin();
    private static int port;

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(() -> {
        try (ServerSocket socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException("cannot find a free port", e);
        }
        PLUGIN.setTargets(List.of(CloudEventTarget.builder("loop")
                .url("http://localhost:" + port + "/operaton-cloudevents")
                .bearerToken(TOKEN)
                .defaultSource("/operaton/loop")
                .build()));
        PLUGIN.setRoutes(List.of(CloudEventRoute.builder("placed")
                .type("com.acme.order.placed")
                .processDefinitionKey("starter")
                .businessKey("$.orderId")
                .variable("customer", "$.customer.name")
                .variable("origin", "source")
                .build()));
        PLUGIN.setToken(TOKEN);
        PLUGIN.setServerEnabled(true);
        PLUGIN.setServerHost("localhost");
        PLUGIN.setServerPort(port);
        return PLUGIN;
    });

    private final HttpClient http = HttpClient.newHttpClient();

    @AfterAll
    static void stop() {
        PLUGIN.close();
    }

    private static Map<String, Object> variables(String mode, String id, String orderId) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("type", "com.acme.order.placed");
        variables.put("id", id);
        variables.put("subject", "order/" + orderId);
        variables.put("data", Map.of("orderId", orderId, "customer", Map.of("name", "Ada")));
        variables.put("mode", mode);
        return variables;
    }

    private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest.Builder request() {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/operaton-cloudevents"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"BINARY", "STRUCTURED"})
    void aProcessSendsAnEventThatStartsAnotherProcess(String mode) {
        RuntimeService runtime = engine.getProcessEngine().getRuntimeService();
        String orderId = "o-" + mode;

        runtime.startProcessInstanceByKey("emit-delegate", variables(mode, "rt-" + mode, orderId));

        // the default AFTER_COMMIT send runs on the sender threads: wait for the event to arrive
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(runtime.createProcessInstanceQuery()
                                .processDefinitionKey("starter")
                                .processInstanceBusinessKey(orderId)
                                .count())
                        .isEqualTo(1));
        ProcessInstance started = runtime.createProcessInstanceQuery()
                .processDefinitionKey("starter")
                .processInstanceBusinessKey(orderId)
                .singleResult();
        assertThat(started).isNotNull();
        assertThat(runtime.getVariable(started.getId(), "customer")).isEqualTo("Ada");
        assertThat(runtime.getVariable(started.getId(), "origin")).isEqualTo("/operaton/loop");

        // sending the same event again (a retry of the sender) starts nothing; sent IMMEDIATE to see the answer
        Map<String, Object> again = variables(mode, "rt-" + mode, orderId);
        again.put("deliveryMode", "IMMEDIATE");
        ProcessInstance emitter = runtime.startProcessInstanceByKey("emit-delegate", again);
        assertThat(runtime.getVariable(emitter.getId(), "eventStatus")).isEqualTo(200); // duplicate, not 202
        assertThat(runtime.createProcessInstanceQuery()
                        .processDefinitionKey("starter")
                        .processInstanceBusinessKey(orderId)
                        .count())
                .isEqualTo(1);
    }

    @Test
    void theServerSpeaksTheWebhookValidationHandshake() throws Exception {
        HttpResponse<String> response = send(request()
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                .header("WebHook-Request-Origin", "emitter.example.com"));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("WebHook-Allowed-Origin")).contains("emitter.example.com");
        assertThat(response.headers().firstValue("WebHook-Allowed-Rate")).contains("*");
    }

    @Test
    void theServerAnswersWithTheStatusesOfTheHandler() throws Exception {
        String event = "{\"specversion\":\"1.0\",\"id\":\"h-1\",\"source\":\"/s\",\"type\":\"com.acme.order.placed\","
                + "\"data\":{\"orderId\":\"o-http\",\"customer\":{\"name\":\"Bo\"}}}";

        HttpResponse<String> noToken = send(request()
                .header("Content-Type", "application/cloudevents+json")
                .POST(HttpRequest.BodyPublishers.ofString(event)));
        assertThat(noToken.statusCode()).isEqualTo(401);
        assertThat(noToken.headers().firstValue("WWW-Authenticate")).contains("Bearer");
        assertThat(noToken.headers().firstValue("Content-Type")).contains("application/json");

        HttpResponse<String> accepted = send(request()
                .header("Content-Type", "application/cloudevents+json; charset=UTF-8")
                .header("Authorization", "Bearer " + TOKEN)
                .POST(HttpRequest.BodyPublishers.ofString(event, StandardCharsets.UTF_8)));
        assertThat(accepted.statusCode()).isEqualTo(202);
        assertThat(accepted.body()).contains("\"eventId\":\"h-1\"").contains("\"processInstanceId\"");

        HttpResponse<String> wrongMethod = send(request().GET().header("Authorization", "Bearer " + TOKEN));
        assertThat(wrongMethod.statusCode()).isEqualTo(405);
        assertThat(wrongMethod.headers().firstValue("Allow")).contains("POST, OPTIONS");

        HttpResponse<String> notAnEvent = send(request()
                .header("Content-Type", "text/plain")
                .header("Authorization", "Bearer " + TOKEN)
                .POST(HttpRequest.BodyPublishers.ofString("hello")));
        assertThat(notAnEvent.statusCode()).isEqualTo(415);

        HttpResponse<String> otherPath =
                send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/operaton-cloudevents/extra"))
                        .header("Authorization", "Bearer " + TOKEN)
                        .POST(HttpRequest.BodyPublishers.ofString(event)));
        assertThat(otherPath.statusCode()).isEqualTo(404);
    }

    @Test
    void thePluginRefusesAnEndpointWithoutAuthentication() {
        CloudEventsConnectorPlugin open = new CloudEventsConnectorPlugin();
        open.setRoutes(List.of(CloudEventRoute.builder("r")
                .type("t")
                .processDefinitionKey("starter")
                .build()));

        assertThatThrownBy(() -> open.postProcessEngineBuild(engine.getProcessEngine()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no authentication");
        assertThatThrownBy(() -> new CloudEventsConnectorPlugin()
                        .preInit((org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl)
                                engine.getProcessEngine().getProcessEngineConfiguration()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("nothing to do");
    }
}
