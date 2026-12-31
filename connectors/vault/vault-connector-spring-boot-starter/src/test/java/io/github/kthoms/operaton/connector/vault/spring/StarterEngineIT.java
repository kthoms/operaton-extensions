/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault.spring;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.Variables;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * The Operaton Spring Boot engine picks up the auto-configured plugin and runs the connectors
 * against a real Vault (dev mode): the plaintext stays transient, the history holds only the
 * ciphertext.
 */
@SpringBootTest(
        classes = StarterEngineIT.App.class,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:vault-starter-engine;DB_CLOSE_DELAY=-1",
            "operaton.bpm.database.schema-update=true",
            "operaton.bpm.history-level=full",
            "operaton.extensions.connector.vault.connections.default.token=" + StarterEngineIT.ROOT_TOKEN
        })
@Testcontainers
class StarterEngineIT {

    /** A throwaway value of the test container. */
    static final String ROOT_TOKEN = "root-token-for-tests";

    static final String DOCUMENT_NUMBER = "L01X00T47";

    @SpringBootApplication
    static class App {}

    @Container
    @SuppressWarnings("resource")
    static GenericContainer<?> vault = new GenericContainer<>("hashicorp/vault:2.2.2")
            .withEnv("VAULT_DEV_ROOT_TOKEN_ID", ROOT_TOKEN)
            .withEnv("SKIP_SETCAP", "true")
            .withExposedPorts(8200)
            .waitingFor(Wait.forHttp("/v1/sys/health").forStatusCode(200));

    @DynamicPropertySource
    static void address(DynamicPropertyRegistry registry) {
        registry.add(
                "operaton.extensions.connector.vault.connections.default.address",
                () -> "http://" + vault.getHost() + ":" + vault.getMappedPort(8200));
    }

    @BeforeAll
    static void transitKey() throws Exception {
        vaultCli("secrets", "enable", "transit");
        vaultCli("write", "-f", "transit/keys/kyc");
    }

    private static void vaultCli(String... args) throws Exception {
        String[] command = new String[args.length + 3];
        command[0] = "env";
        command[1] = "VAULT_ADDR=http://127.0.0.1:8200";
        command[2] = "VAULT_TOKEN=" + ROOT_TOKEN;
        String[] full = new String[command.length + 1];
        System.arraycopy(command, 0, full, 0, 3);
        full[3] = "vault";
        System.arraycopy(args, 0, full, 4, args.length);
        ExecResult result = vault.execInContainer(full);
        assertThat(result.getExitCode()).as(result.getStderr()).isZero();
    }

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    @Test
    void theConnectorsRunInTheSpringBootEngine() {
        ProcessInstance instance = runtimeService.startProcessInstanceByKey(
                "starter-round-trip",
                Variables.createVariables()
                        .putValueTyped("documentNumber", Variables.stringValue(DOCUMENT_NUMBER, true)));
        assertThat((String) runtimeService.getVariable(instance.getId(), "documentCiphertext"))
                .startsWith("vault:v1:");
        taskService.complete(taskService
                .createTaskQuery()
                .processInstanceId(instance.getId())
                .singleResult()
                .getId());

        assertThat(runtimeService.getVariable(instance.getId(), "matches")).isEqualTo(true);
        assertThat(runtimeService.getVariables(instance.getId())).containsOnlyKeys("documentCiphertext", "matches");
        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .list())
                .extracting(variable -> variable.getName())
                .containsExactlyInAnyOrder("documentCiphertext", "matches");
    }
}
