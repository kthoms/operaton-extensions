/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.ManagementService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.Variables;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * The KYC scenario end to end against PostgreSQL and a development Vault set up by the same
 * {@code vault-init.sh} as {@code compose.yaml}: the document number is only ever a transient
 * variable, the history holds the ciphertext and the fingerprint.
 */
@SpringBootTest
@Testcontainers
class ExampleApplicationIT {

    static final String VALID = "L01X00T471";
    static final String WRONG_CHECK_DIGIT = "L01X00T470";

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    @Container
    @SuppressWarnings("resource")
    static GenericContainer<?> vault = new GenericContainer<>("hashicorp/vault:2.2.2")
            .withCopyFileToContainer(MountableFile.forHostPath("vault-init.sh"), "/vault-init.sh")
            .withCreateContainerCmdModifier(cmd -> cmd.withEntrypoint("sh", "/vault-init.sh"))
            .withEnv("VAULT_DEV_ROOT_TOKEN_ID", "example-root-token")
            .withEnv("VAULT_TOKEN", "example-root-token")
            .withExposedPorts(8200)
            .waitingFor(Wait.forLogMessage(".*kyc transit keys ready.*", 1));

    @DynamicPropertySource
    static void vaultAddress(DynamicPropertyRegistry registry) {
        registry.add("VAULT_ADDR", () -> "http://" + vault.getHost() + ":" + vault.getMappedPort(8200));
    }

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    @Autowired
    ManagementService managementService;

    private ProcessInstance apply(String customerId, String documentNumber) {
        return runtimeService.startProcessInstanceByKey(
                "kyc-verification",
                Variables.createVariables()
                        .putValue("customerId", customerId)
                        .putValueTyped("documentNumber", Variables.stringValue(documentNumber, true)));
    }

    private void review(ProcessInstance instance) {
        taskService.complete(taskService
                .createTaskQuery()
                .processInstanceId(instance.getId())
                .taskDefinitionKey("review")
                .singleResult()
                .getId());
    }

    private String endOf(ProcessInstance instance) {
        await().atMost(Duration.ofSeconds(30))
                .until(() -> historyService
                                .createHistoricProcessInstanceQuery()
                                .processInstanceId(instance.getId())
                                .finished()
                                .count()
                        == 1);
        return historyService
                .createHistoricProcessInstanceQuery()
                .processInstanceId(instance.getId())
                .singleResult()
                .getEndActivityId();
    }

    private List<HistoricVariableInstance> history(ProcessInstance instance) {
        return historyService
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .list();
    }

    @Test
    void aValidDocumentIsVerifiedAndTheNumberIsNeverStored() {
        ProcessInstance instance = apply("C-1001", VALID);
        assertThat((String) runtimeService.getVariable(instance.getId(), "documentCiphertext"))
                .startsWith("vault:v1:");
        assertThat(runtimeService.getVariables(instance.getId())).doesNotContainKey("documentNumber");

        review(instance);

        assertThat(endOf(instance)).isEqualTo("verified");
        assertThat(history(instance))
                .extracting(HistoricVariableInstance::getName)
                .containsExactlyInAnyOrder("customerId", "documentCiphertext", "documentFingerprint", "documentValid");
        assertThat(history(instance))
                .extracting(variable -> String.valueOf(variable.getValue()))
                .noneMatch(value -> value.contains("L01X00T47"));
    }

    @Test
    void aWrongCheckDigitIsRejectedAndTheFingerprintFindsTheSameNumber() {
        ProcessInstance first = apply("C-2001", WRONG_CHECK_DIGIT);
        ProcessInstance second = apply("C-2002", WRONG_CHECK_DIGIT);
        review(first);

        assertThat(endOf(first)).isEqualTo("rejected");
        assertThat(runtimeService.getVariable(second.getId(), "documentFingerprint"))
                .isEqualTo(historic(first, "documentFingerprint"));
        assertThat(runtimeService.getVariable(second.getId(), "documentCiphertext"))
                .isNotEqualTo(historic(first, "documentCiphertext"));
    }

    private Object historic(ProcessInstance instance, String name) {
        return history(instance).stream()
                .filter(variable -> variable.getName().equals(name))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no historic variable " + name))
                .getValue();
    }

    @Test
    void aCiphertextOfAnotherCustomerBecomesAnIncidentThatARetryResolves() {
        ProcessInstance other = apply("C-3001", VALID);
        ProcessInstance instance = apply("C-3002", VALID);
        Object own = runtimeService.getVariable(instance.getId(), "documentCiphertext");
        // the key is derived per customer: a ciphertext copied from another application does not decrypt
        runtimeService.setVariable(
                instance.getId(),
                "documentCiphertext",
                runtimeService.getVariable(other.getId(), "documentCiphertext"));
        review(instance);

        await().atMost(Duration.ofSeconds(60))
                .until(() -> runtimeService
                                .createIncidentQuery()
                                .processInstanceId(instance.getId())
                                .count()
                        == 1);
        Incident incident = runtimeService
                .createIncidentQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(incident.getActivityId()).isEqualTo("decrypt");
        assertThat(incident.getIncidentMessage())
                .startsWith(
                        "Vault transit decrypt with key 'kyc-documents' (connection 'default') failed with HTTP 400")
                .doesNotContain("L01X00T47");

        runtimeService.setVariable(instance.getId(), "documentCiphertext", own);
        managementService.setJobRetries(incident.getConfiguration(), 1);

        assertThat(endOf(instance)).isEqualTo("verified");
    }
}
