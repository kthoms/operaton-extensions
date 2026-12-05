/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webhook.server;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.webhook.WebhookHandler;
import io.github.kthoms.operaton.connector.webhook.WebhookPreset;
import io.github.kthoms.operaton.connector.webhook.WebhookRoute;
import io.github.kthoms.operaton.connector.webhook.auth.HmacVerifier;
import io.github.kthoms.operaton.connector.webhook.auth.SignatureFixtures;
import io.github.kthoms.operaton.connector.webhook.idempotency.InMemoryIdempotencyStore;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** Real HTTP requests against the JDK server in front of an embedded engine. */
@Deployment(resources = "bpmn/starters.bpmn")
class WebhookHttpServerTest {

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    private WebhookHttpServer server;
    private final HttpClient client = HttpClient.newHttpClient();

    @BeforeEach
    void start() throws Exception {
        RuntimeService runtime = engine.getProcessEngine().getRuntimeService();
        WebhookRoute route = WebhookRoute.builder("push")
                .processDefinitionKey("starter")
                .businessKey("$.after")
                .variable("q", "query:env")
                .idempotencyKey("header:X-GitHub-Delivery")
                .maxBodySize(200)
                .verifier(HmacVerifier.builder()
                        .preset(WebhookPreset.GITHUB)
                        .secret("s")
                        .build())
                .build();
        WebhookHandler handler = new WebhookHandler(
                runtime,
                engine.getProcessEngine().getRepositoryService(),
                List.of(route),
                new InMemoryIdempotencyStore(),
                Duration.ofMinutes(1),
                Clock.systemUTC());
        server = WebhookHttpServer.builder(handler).port(0).build();
        server.start();
    }

    @AfterEach
    void stop() {
        server.close();
    }

    private HttpResponse<String> post(String path, String body, String... headers) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path))
                .POST(HttpRequest.BodyPublishers.ofString(body));
        for (int i = 0; i < headers.length; i += 2) {
            b.header(headers[i], headers[i + 1]);
        }
        return client.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> signed(String body, String delivery) throws Exception {
        return post(
                "/operaton-webhooks/push?env=prod%20x",
                body,
                "Content-Type",
                "application/json",
                "X-GitHub-Delivery",
                delivery,
                "X-Hub-Signature-256",
                SignatureFixtures.github("s", body));
    }

    @Test
    void signedDeliveryStartsProcessAndDuplicateIs409() {
        String body = "{\"after\":\"sha1\"}";
        HttpResponse<String> r = assertDo(() -> signed(body, "d1"));
        assertThat(r.statusCode()).isEqualTo(202);
        assertThat(r.headers().firstValue("Content-Type")).contains("application/json");
        assertThat(r.body()).contains("\"status\":\"accepted\"").contains("processInstanceId");
        var pi = engine.getProcessEngine()
                .getRuntimeService()
                .createProcessInstanceQuery()
                .processInstanceBusinessKey("sha1")
                .singleResult();
        assertThat(engine.getProcessEngine().getRuntimeService().getVariable(pi.getId(), "q"))
                .isEqualTo("prod x");
        assertThat(assertDo(() -> signed(body, "d1")).statusCode()).isEqualTo(409);
    }

    @Test
    void errorsOverHttp() throws Exception {
        assertThat(post("/operaton-webhooks/push", "{\"after\":\"a\"}", "Content-Type", "application/json")
                        .statusCode())
                .isEqualTo(401);
        assertThat(post(
                                "/operaton-webhooks/push",
                                "{\"after\":\"a\"}",
                                "Content-Type",
                                "application/json",
                                "X-Hub-Signature-256",
                                "sha256=" + "0".repeat(64))
                        .statusCode())
                .isEqualTo(403);
        assertThat(post("/operaton-webhooks/unknown", "x").statusCode()).isEqualTo(404);
        assertThat(post("/operaton-webhooks/push/extra", "x").statusCode()).isEqualTo(404);
        assertThat(post("/operaton-webhooks/push", "x".repeat(500), "Content-Type", "application/json")
                        .statusCode())
                .isEqualTo(413);
        HttpResponse<String> get = client.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + "/operaton-webhooks/push"))
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(get.statusCode()).isEqualTo(405);
        assertThat(get.headers().firstValue("Allow")).contains("POST");
        assertThat(engine.getProcessEngine()
                        .getRuntimeService()
                        .createProcessInstanceQuery()
                        .count())
                .isZero();
    }

    @FunctionalInterface
    interface Call<T> {
        T run() throws Exception;
    }

    private static <T> T assertDo(Call<T> call) {
        try {
            return call.run();
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }
}
