/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.task.Task;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * Runs the onboarding and the offboarding of the example end to end: the engine on PostgreSQL, the realm
 * {@code acme} of {@code keycloak/acme-realm.json} in a real Keycloak, and Mailpit as the realm's SMTP server.
 * Every effect is checked in Keycloak itself, as its administrator.
 */
@SpringBootTest
@Testcontainers
class EmployeeAccountsIT {

    private static final Network NETWORK = Network.newNetwork();
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    @Container
    static GenericContainer<?> mailpit = new GenericContainer<>("axllent/mailpit:v1.27")
            .withNetwork(NETWORK)
            .withNetworkAliases("mailpit")
            .withExposedPorts(8025)
            .waitingFor(Wait.forHttp("/api/v1/messages").forPort(8025));

    @Container
    static GenericContainer<?> keycloak = new GenericContainer<>("quay.io/keycloak/keycloak:26.8.1")
            .withNetwork(NETWORK)
            .withExposedPorts(8080)
            .withEnv("KC_BOOTSTRAP_ADMIN_USERNAME", "admin")
            .withEnv("KC_BOOTSTRAP_ADMIN_PASSWORD", "admin")
            .withCopyFileToContainer(
                    MountableFile.forHostPath("keycloak/acme-realm.json"), "/opt/keycloak/data/import/acme-realm.json")
            .withCommand("start-dev", "--import-realm", "--db=dev-mem")
            .dependsOn(mailpit)
            .waitingFor(Wait.forHttp("/realms/acme").forPort(8080).withStartupTimeout(Duration.ofMinutes(3)));

    @DynamicPropertySource
    static void keycloakUrl(DynamicPropertyRegistry registry) {
        registry.add("KEYCLOAK_URL", EmployeeAccountsIT::keycloakUrl);
        // the throw-away secret of keycloak/acme-realm.json: application.yaml has no default for it
        registry.add("KEYCLOAK_CLIENT_SECRET", () -> "example-provisioning-secret");
    }

    private static String keycloakUrl() {
        return "http://localhost:" + keycloak.getMappedPort(8080);
    }

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    private static Map<String, Object> hire(String username, String email) {
        return Map.of(
                "username", username,
                "email", email,
                "firstName", "Grace",
                "lastName", "Hopper",
                "department", "engineering",
                "employeeNumber", "E-1906");
    }

    private void awaitEnd(ProcessInstance instance, String endEvent) {
        await().atMost(Duration.ofSeconds(60))
                .untilAsserted(() -> assertThat(historyService
                                .createHistoricActivityInstanceQuery()
                                .processInstanceId(instance.getId())
                                .activityId(endEvent)
                                .finished()
                                .count())
                        .isEqualTo(1));
    }

    @Test
    void onboardsAndOffboardsAnEmployee() {
        ProcessInstance onboarding =
                runtimeService.startProcessInstanceByKey("employee-onboarding", hire("ghopper", "grace@acme.example"));
        awaitEnd(onboarding, "accountReady");

        Map<String, Object> user = user("ghopper");
        String id = (String) user.get("id");
        assertThat(user)
                .containsEntry("email", "grace@acme.example")
                .containsEntry("firstName", "Grace")
                .containsEntry("enabled", true);
        assertThat(user.get("attributes"))
                .isEqualTo(Map.of("department", List.of("engineering"), "employeeNumber", List.of("E-1906")));
        assertThat(names(admin("/users/" + id + "/groups"), "path")).containsExactly("/departments/engineering");
        assertThat(names(admin("/users/" + id + "/role-mappings/realm"), "name"))
                .contains("employee");
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(mailRecipients())
                        .anySatisfy(to -> assertThat(to).contains("grace@acme.example")));

        ProcessInstance offboarding = runtimeService.startProcessInstanceByKey(
                "employee-offboarding", Map.of("username", "ghopper", "retention", "PT1S"));
        awaitEnd(offboarding, "accountRemoved");

        assertThat(list(admin("/users?exact=true&username=ghopper"))).isEmpty();
    }

    @Test
    void aTakenUsernameIsChosenAgainByTheItService() {
        runtimeService.startProcessInstanceByKey("employee-onboarding", hire("alovelace", "ada@acme.example"));
        await().atMost(Duration.ofSeconds(60))
                .until(() ->
                        !list(admin("/users?exact=true&username=alovelace")).isEmpty());

        ProcessInstance second = runtimeService.startProcessInstanceByKey(
                "employee-onboarding", hire("alovelace", "ada.king@acme.example"));
        Task choose = await().atMost(Duration.ofSeconds(60))
                .until(
                        () -> taskService
                                .createTaskQuery()
                                .processInstanceId(second.getId())
                                .taskDefinitionKey("chooseUsername")
                                .singleResult(),
                        task -> task != null);
        assertThat(choose.getAssignee()).isEqualTo("demo");
        assertThat((String) runtimeService.getVariable(second.getId(), "conflictMessage"))
                .contains("HTTP 409: User exists with same username");

        taskService.complete(choose.getId(), Map.of("username", "aking"));
        awaitEnd(second, "accountReady");

        assertThat(user("aking")).containsEntry("email", "ada.king@acme.example");
    }

    @Test
    void anEmployeeWithAnAccountIsNotProvisionedTwice() {
        ProcessInstance first =
                runtimeService.startProcessInstanceByKey("employee-onboarding", hire("khopper", "kay@acme.example"));
        awaitEnd(first, "accountReady");

        ProcessInstance again =
                runtimeService.startProcessInstanceByKey("employee-onboarding", hire("kay", "kay@acme.example"));
        awaitEnd(again, "alreadyProvisioned");

        assertThat(list(admin("/users?exact=true&username=kay"))).isEmpty();
    }

    @Test
    void aDepartmentFromProcessDataCannotAddAnotherGroup() {
        // "engineering,/departments/finance" must not become two groups, and finance is not the department
        ProcessInstance hostile = runtimeService.startProcessInstanceByKey(
                "employee-onboarding",
                Map.of(
                        "username", "mallory",
                        "email", "mallory@acme.example",
                        "firstName", "Mallory",
                        "lastName", "Mallet",
                        "department", "engineering,/departments/finance",
                        "employeeNumber", "E-6666"));

        await().atMost(Duration.ofSeconds(120))
                .untilAsserted(() -> assertThat(runtimeService
                                .createIncidentQuery()
                                .processInstanceId(hostile.getId())
                                .list())
                        .singleElement()
                        .satisfies(incident -> assertThat(incident.getIncidentMessage())
                                .contains("allowed-group-paths")
                                .doesNotContain("mallory")));

        String id = (String) user("mallory").get("id");
        assertThat(names(admin("/users/" + id + "/groups"), "path")).isEmpty();
    }

    // --- Keycloak and Mailpit as their administrator ---------------------------------------------

    private static Map<String, Object> user(String username) {
        List<Map<String, Object>> users = list(admin("/users?exact=true&briefRepresentation=false&username="
                + URLEncoder.encode(username, StandardCharsets.UTF_8)));
        assertThat(users).hasSize(1);
        return users.get(0);
    }

    private static List<String> names(String json, String field) {
        return list(json).stream()
                .map(entry -> (String) entry.get(field))
                .sorted()
                .toList();
    }

    private static List<String> mailRecipients() throws IOException {
        String body = get(URI.create("http://localhost:" + mailpit.getMappedPort(8025) + "/api/v1/messages"), null);
        Map<String, Object> answer = JSON.readValue(body, new TypeReference<>() {});
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> messages = (List<Map<String, Object>>) answer.get("messages");
        return messages.stream().map(message -> message.get("To").toString()).toList();
    }

    private static String admin(String path) {
        String form = "grant_type=password&client_id=admin-cli&username=admin&password=admin";
        HttpRequest tokenRequest = HttpRequest.newBuilder(
                        URI.create(keycloakUrl() + "/realms/master/protocol/openid-connect/token"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();
        try {
            Map<String, Object> token = JSON.readValue(send(tokenRequest), new TypeReference<>() {});
            return get(URI.create(keycloakUrl() + "/admin/realms/acme" + path), (String) token.get("access_token"));
        } catch (IOException e) {
            throw new IllegalStateException("cannot read Keycloak's answer", e);
        }
    }

    private static String get(URI uri, String token) {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri).GET();
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return send(request.build());
    }

    private static String send(HttpRequest request) {
        try {
            HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 300) {
                throw new IllegalStateException(request.uri().getPath() + " answered HTTP " + response.statusCode());
            }
            return response.body();
        } catch (IOException e) {
            throw new IllegalStateException("request to the test containers failed", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted", e);
        }
    }

    private static List<Map<String, Object>> list(String json) {
        try {
            return JSON.readValue(json, new TypeReference<>() {});
        } catch (IOException e) {
            throw new IllegalStateException("not a JSON array", e);
        }
    }
}
