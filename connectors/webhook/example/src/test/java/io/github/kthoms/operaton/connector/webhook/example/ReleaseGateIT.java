/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webhook.example;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The release gate end to end: real signed HTTP requests against the running application and PostgreSQL. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "operaton.extensions.connector.webhook.routes.github-push.signature.secret=it-github-secret",
            "operaton.extensions.connector.webhook.routes.payments.signature.secret=it-payment-secret"
        })
@Testcontainers
class ReleaseGateIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Value("${local.server.port}")
    int port;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    @Autowired
    DeploymentService deploymentService;

    private final HttpClient client = HttpClient.newHttpClient();

    private static String hmac(String secret, String data) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
    }

    private HttpResponse<String> send(String route, String body, String... headers) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port + "/operaton-webhooks/" + route))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        for (int i = 0; i < headers.length; i += 2) {
            request.header(headers[i], headers[i + 1]);
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> push(String commit, String delivery, String secret) throws Exception {
        String body = "{\"ref\":\"refs/heads/main\",\"after\":\"" + commit + "\","
                + "\"repository\":{\"full_name\":\"acme/shop\"},\"pusher\":{\"name\":\"carol\"}}";
        return send(
                "github-push",
                body,
                "X-GitHub-Event",
                "push",
                "X-GitHub-Delivery",
                delivery,
                "X-Hub-Signature-256",
                "sha256=" + hmac(secret, body));
    }

    private HttpResponse<String> payment(String eventId, String commit, long timestamp, String secret)
            throws Exception {
        String body =
                "{\"id\":\"" + eventId + "\",\"type\":\"payment_succeeded\",\"data\":{\"object\":{\"id\":\"pay_1\","
                        + "\"amount\":4900,\"metadata\":{\"commit\":\"" + commit + "\"}}}}";
        return send(
                "payments", body, "Stripe-Signature", "t=" + timestamp + ",v1=" + hmac(secret, timestamp + "." + body));
    }

    @Test
    void pushApprovePayAndDeploy() throws Exception {
        String commit = "c" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String delivery = UUID.randomUUID().toString();
        long now = Instant.now().getEpochSecond();

        HttpResponse<String> started = push(commit, delivery, "it-github-secret");
        assertThat(started.statusCode()).isEqualTo(202);
        ProcessInstance instance = runtimeService
                .createProcessInstanceQuery()
                .processInstanceBusinessKey(commit)
                .singleResult();
        assertThat(started.body()).contains(instance.getId());
        assertThat(runtimeService.getVariable(instance.getId(), "repository")).isEqualTo("acme/shop");
        assertThat(runtimeService.getVariable(instance.getId(), "pusher")).isEqualTo("carol");

        // GitHub redelivers: no second instance
        assertThat(push(commit, delivery, "it-github-secret").statusCode()).isEqualTo(409);
        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processInstanceBusinessKey(commit)
                        .count())
                .isEqualTo(1);

        // the payment is early: nothing is waiting for it yet, the provider is told to retry
        HttpResponse<String> early = payment("evt_" + commit + "_a", commit, now, "it-payment-secret");
        assertThat(early.statusCode()).isEqualTo(404);
        assertThat(early.body()).contains("no_correlation_target");

        taskService.complete(taskService
                .createTaskQuery()
                .processInstanceId(instance.getId())
                .singleResult()
                .getId());

        // a forged and a replayed payment are refused
        assertThat(payment("evt_" + commit + "_b", commit, now, "wrong-secret").statusCode())
                .isEqualTo(403);
        assertThat(payment("evt_" + commit + "_c", commit, now - 3600, "it-payment-secret")
                        .statusCode())
                .isEqualTo(403);
        assertThat(deploymentService.deployedCommits()).doesNotContain(commit);

        HttpResponse<String> paid = payment("evt_" + commit + "_d", commit, now, "it-payment-secret");
        assertThat(paid.statusCode()).isEqualTo(200);
        assertThat(paid.body()).contains("correlated").contains(instance.getId());
        assertThat(deploymentService.deployedCommits()).contains(commit);
        assertThat(historyService
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .finished()
                        .count())
                .isEqualTo(1);
        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("amount")
                        .singleResult()
                        .getValue())
                .isEqualTo(4900L);
        // the provider redelivers the event: acknowledged with 200, nothing happens twice
        HttpResponse<String> again = payment("evt_" + commit + "_d", commit, now, "it-payment-secret");
        assertThat(again.statusCode()).isEqualTo(200);
        assertThat(again.body()).contains("duplicate");
        assertThat(deploymentService.deployedCommits().stream().filter(commit::equals))
                .hasSize(1);
    }

    @Test
    void badSignatureAndUnmappablePayloadStartNothing() throws Exception {
        String commit = "bad" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        assertThat(push(commit, UUID.randomUUID().toString(), "not-the-secret").statusCode())
                .isEqualTo(403);
        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processInstanceBusinessKey(commit)
                        .count())
                .isZero();
        String body = "{\"ref\":\"refs/heads/main\"}";
        HttpResponse<String> unmappable = send(
                "github-push",
                body,
                "X-GitHub-Delivery",
                UUID.randomUUID().toString(),
                "X-Hub-Signature-256",
                "sha256=" + hmac("it-github-secret", body));
        assertThat(unmappable.statusCode()).isEqualTo(422);
        assertThat(unmappable.body()).contains("unmappable_payload");
    }
}
