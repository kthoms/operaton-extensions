/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.ManagementService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.task.Task;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * Runs the onboarding process end to end on PostgreSQL, with the CRM token in a real Vault (dev mode) and the CRM
 * stub of the example (WireMock, the mappings of {@code example/wiremock}): the token reaches the CRM and is stored
 * nowhere in the database; a token missing from Vault ends in an incident that names it and is resolved by putting
 * the token back and retrying.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class CustomerOnboardingIT {

    static final String ROOT_TOKEN = "dev-only-root-token";
    static final String CRM_TOKEN = "crm-demo-token-2026";

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    @Container
    static GenericContainer<?> vault = new GenericContainer<>("hashicorp/vault:2.2.2")
            .withEnv("VAULT_DEV_ROOT_TOKEN_ID", ROOT_TOKEN)
            .withEnv("SKIP_SETCAP", "true")
            .withExposedPorts(8200)
            .waitingFor(Wait.forHttp("/v1/sys/health").forStatusCode(200));

    @Container
    static GenericContainer<?> crm = new GenericContainer<>("wiremock/wiremock:3.13.2")
            .withCopyFileToContainer(
                    MountableFile.forHostPath("wiremock/mappings/crm-customers.json"),
                    "/home/wiremock/mappings/crm-customers.json")
            .withExposedPorts(8080)
            .waitingFor(Wait.forHttp("/__admin/health").forStatusCode(200));

    @DynamicPropertySource
    static void services(DynamicPropertyRegistry registry) {
        registry.add(
                "operaton.extensions.plugin.secrets-provider.vault.address",
                () -> "http://" + vault.getHost() + ":" + vault.getMappedPort(8200));
        registry.add("crm.base-url", () -> "http://" + crm.getHost() + ":" + crm.getMappedPort(8080));
    }

    @LocalServerPort
    int port;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    @Autowired
    ManagementService managementService;

    @Autowired
    JdbcTemplate jdbc;

    private RestClient app() {
        return RestClient.create("http://localhost:" + port);
    }

    private static RestClient vaultApi() {
        return RestClient.builder()
                .baseUrl("http://" + vault.getHost() + ":" + vault.getMappedPort(8200))
                .defaultHeader("X-Vault-Token", ROOT_TOKEN)
                .build();
    }

    private static void storeCrmToken() {
        vaultApi()
                .post()
                .uri("/v1/secret/data/crm")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("data", Map.of("api-token", CRM_TOKEN)))
                .retrieve()
                .toBodilessEntity();
    }

    private String signUp(String name, String email) {
        Map<?, ?> answer = app().post()
                .uri("/api/customers")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("name", name, "email", email))
                .retrieve()
                .body(Map.class);
        return (String) answer.get("processInstanceId");
    }

    private int crmRequestsWithToken() {
        Map<?, ?> count = RestClient.builder()
                .baseUrl("http://" + crm.getHost() + ":" + crm.getMappedPort(8080))
                .requestFactory(new SimpleClientHttpRequestFactory())
                .build()
                .post()
                .uri("/__admin/requests/count")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of(
                        "method", "POST",
                        "url", "/api/customers",
                        "headers", Map.of("Authorization", Map.of("equalTo", "Bearer " + CRM_TOKEN))))
                .retrieve()
                .body(Map.class);
        return ((Number) count.get("count")).intValue();
    }

    /** Every text and bytea column of the engine's tables that holds the value. */
    private List<String> columnsContaining(String value) {
        List<String> hits = new ArrayList<>();
        List<Map<String, Object>> columns =
                jdbc.queryForList("select table_name, column_name, data_type from information_schema.columns"
                        + " where table_schema = current_schema() and table_name like 'act_%'"
                        + " and data_type in ('character varying', 'text', 'bytea')");
        for (Map<String, Object> column : columns) {
            String table = (String) column.get("table_name");
            String name = (String) column.get("column_name");
            String predicate = "bytea".equals(column.get("data_type"))
                    ? "position(convert_to(?, 'UTF8') in \"" + name + "\") > 0"
                    : "position(? in \"" + name + "\") > 0";
            Integer count = jdbc.queryForObject(
                    "select count(*) from \"" + table + "\" where " + predicate, Integer.class, value);
            if (count != null && count > 0) {
                hits.add(table + "." + name);
            }
        }
        return hits;
    }

    @Test
    void theCustomerIsRegisteredWithTheTokenFromVaultAndTheTokenIsStoredNowhere() {
        storeCrmToken();
        int before = crmRequestsWithToken();

        String instance = signUp("Ada Lovelace", "ada@example.org");

        Task call = await().atMost(Duration.ofSeconds(30))
                .until(
                        () -> taskService
                                .createTaskQuery()
                                .processInstanceId(instance)
                                .taskDefinitionKey("make-welcome-call")
                                .singleResult(),
                        task -> task != null);
        assertThat(call.getName()).isEqualTo("Make welcome call");
        assertThat(runtimeService.getVariable(instance, "crmCustomerId")).isEqualTo("CRM-1001");
        assertThat(crmRequestsWithToken()).isEqualTo(before + 1);
        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance)
                        .variableName("crmApiToken")
                        .count())
                .isZero();
        assertThat(columnsContaining("ada@example.org")).isNotEmpty(); // the search works
        assertThat(columnsContaining(CRM_TOKEN)).isEmpty();

        taskService.complete(call.getId());
        assertThat(historyService
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(instance)
                        .singleResult()
                        .getEndActivityId())
                .isEqualTo("customer-onboarded");
    }

    @Test
    void aTokenMissingFromVaultEndsInAnIncidentUntilItIsBack() {
        vaultApi().delete().uri("/v1/secret/data/crm").retrieve().toBodilessEntity();
        app().post()
                .uri("/api/secrets/invalidate?name=crm/api-token")
                .retrieve()
                .toBodilessEntity();
        try {
            String instance = signUp("Charles Babbage", "charles@example.org");

            Incident incident = await().atMost(Duration.ofSeconds(60))
                    .until(
                            () -> runtimeService
                                    .createIncidentQuery()
                                    .processInstanceId(instance)
                                    .singleResult(),
                            found -> found != null);
            assertThat(incident.getActivityId()).isEqualTo("register-customer-in-crm");
            assertThat(incident.getIncidentMessage())
                    .contains("Secret 'crm/api-token' was not found")
                    .contains("vault has no secret at 'secret/crm'");

            storeCrmToken();
            managementService.setJobRetries(incident.getConfiguration(), 1);

            await().atMost(Duration.ofSeconds(30))
                    .until(() -> taskService
                                    .createTaskQuery()
                                    .processInstanceId(instance)
                                    .taskDefinitionKey("make-welcome-call")
                                    .count()
                            == 1);
            assertThat(runtimeService.getVariable(instance, "crmCustomerId")).isEqualTo("CRM-1001");
            assertThat(columnsContaining(CRM_TOKEN)).isEmpty();
        } finally {
            storeCrmToken();
        }
    }
}
