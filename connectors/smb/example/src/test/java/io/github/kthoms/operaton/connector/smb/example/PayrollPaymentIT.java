/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.smb.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.smb.SmbResults.Entry;
import io.github.kthoms.operaton.connector.smb.SmbResults.EntryType;
import io.github.kthoms.operaton.connector.smb.SmbServer;
import io.github.kthoms.operaton.connector.smb.SmbServerConfig;
import io.github.kthoms.operaton.connector.smb.SmbServerRegistry;
import io.github.kthoms.operaton.connector.smb.SmbSession;
import io.github.kthoms.operaton.connector.smb.SmbSession.ListOptions;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.history.HistoricProcessInstance;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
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
import org.testcontainers.utility.DockerImageName;

/**
 * Runs the payroll payment end to end: the process exports the payroll from PostgreSQL, uploads it to a real
 * Samba share, waits for the bank's acknowledgement file, which the inbound poller correlates, and archives
 * or withdraws the export depending on the answer.
 */
@SpringBootTest(
        properties = {
            "operaton.extensions.connector.smb.inbound.acknowledgements.poll-interval=PT1S",
            "operaton.extensions.connector.smb.inbound.acknowledgements.stable-polls=1"
        })
@Testcontainers
class PayrollPaymentIT {

    private static final String CONFIG = readConfig();

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    // the image's /data is a volume, so the configuration file cannot be copied in before the start: it travels in
    // an environment variable and an entrypoint wrapper writes it (compose.yaml mounts the same file instead)
    @Container
    static GenericContainer<?> samba = new GenericContainer<>(DockerImageName.parse("crazymax/samba:4.23.8"))
            .withExposedPorts(445)
            .withEnv("SAMBA_TEST_CONFIG", CONFIG)
            .withCreateContainerCmdModifier(cmd -> cmd.withEntrypoint(
                    "sh", "-c", "printf '%s\\n' \"$SAMBA_TEST_CONFIG\" > /data/config.yml && exec /init"))
            .withTmpFs(Map.of("/samba/bank", "rw,uid=1000,gid=1000,mode=0775", "/data", "rw"))
            .waitingFor(
                    Wait.forLogMessage(".*smbd version .* started.*\\n", 1).withStartupTimeout(Duration.ofMinutes(3)));

    /**
     * The bank's share already has its folder when the application starts, as in production: the poller reads it from
     * its first poll on. Runs before the Spring context is created.
     */
    @BeforeAll
    static void bankCreatesItsFolder() {
        SmbServerConfig config = new SmbServerConfig();
        config.setHost(samba.getHost());
        config.setPort(samba.getMappedPort(445));
        config.setShare("bank");
        config.setUsername("payroll");
        config.setPassword("payroll");
        try (SmbServer bank = new SmbServer("bank", config);
                SmbSession session = bank.open()) {
            session.mkdir("/acknowledgements", true);
        }
    }

    @DynamicPropertySource
    static void sambaProperties(DynamicPropertyRegistry registry) {
        String prefix = "operaton.extensions.connector.smb.servers.bank.";
        registry.add(prefix + "host", samba::getHost);
        registry.add(prefix + "port", () -> samba.getMappedPort(445));
    }

    @Autowired
    SmbServerRegistry smbServers;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    HistoryService historyService;

    private static String readConfig() {
        try {
            return Files.readString(Path.of("samba", "config.yml"), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read example/samba/config.yml (run from the example module)", e);
        }
    }

    private void bankWrites(String path, String content) {
        try (SmbSession session = smbServers.server("bank").open()) {
            session.put(path, content.getBytes(StandardCharsets.UTF_8), true, true, true);
        }
    }

    private String read(String path) {
        try (SmbSession session = smbServers.server("bank").open()) {
            return new String(session.get(path, 100_000, false).content(), StandardCharsets.UTF_8);
        }
    }

    private List<String> names(String directory) {
        try (SmbSession session = smbServers.server("bank").open()) {
            if (!session.exists(directory)) {
                return List.of();
            }
            return session
                    .list(directory, new ListOptions(e -> true, 1, EnumSet.of(EntryType.FILE), 100))
                    .entries()
                    .stream()
                    .map(Entry::name)
                    .sorted()
                    .toList();
        }
    }

    private void startPayroll(String period) {
        runtimeService.startProcessInstanceByKey("payroll-payment", period, Map.of("period", period));
    }

    private void awaitWaitingForTheBank(String period) {
        await().atMost(Duration.ofSeconds(60))
                .untilAsserted(() -> assertThat(runtimeService
                                .createExecutionQuery()
                                .processInstanceBusinessKey(period)
                                .messageEventSubscriptionName("bank-acknowledgement")
                                .count())
                        .isEqualTo(1));
    }

    private HistoricProcessInstance awaitCompleted(String period) {
        await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
            HistoricProcessInstance instance = historyService
                    .createHistoricProcessInstanceQuery()
                    .processDefinitionKey("payroll-payment")
                    .processInstanceBusinessKey(period)
                    .singleResult();
            assertThat(instance).isNotNull();
            assertThat(instance.getState()).isEqualTo("COMPLETED");
        });
        return historyService
                .createHistoricProcessInstanceQuery()
                .processInstanceBusinessKey(period)
                .singleResult();
    }

    private String endEvent(HistoricProcessInstance instance) {
        return historyService
                .createHistoricActivityInstanceQuery()
                .processInstanceId(instance.getId())
                .activityType("noneEndEvent")
                .list()
                .stream()
                .map(HistoricActivityInstance::getActivityId)
                .findFirst()
                .orElseThrow();
    }

    private Object variable(HistoricProcessInstance instance, String name) {
        HistoricVariableInstance value = historyService
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(name)
                .singleResult();
        return value == null ? null : value.getValue();
    }

    @Test
    void anAcceptedPayrollIsUploadedAcknowledgedAndArchived() {
        startPayroll("2026-12");

        awaitWaitingForTheBank("2026-12");
        assertThat(read("/outbox/payroll-2026-12.csv"))
                .isEqualTo("employee_id;name;amount\nE-001;alice;4200.00\nE-002;bob;3850.50\nE-003;carol;5100.00\n");
        // the upload is atomic: no temporary name is left behind
        assertThat(names("/outbox")).containsExactly("payroll-2026-12.csv");

        bankWrites("/acknowledgements/payroll-2026-12.ack", "STATUS=ACCEPTED;TOTAL=13150.50");

        HistoricProcessInstance instance = awaitCompleted("2026-12");
        assertThat(endEvent(instance)).isEqualTo("paid");
        assertThat(variable(instance, "accepted")).isEqualTo(true);
        assertThat(variable(instance, "total")).isEqualTo("13150.50");
        assertThat(names("/outbox")).isEmpty();
        assertThat(names("/archive")).contains("payroll-2026-12.csv");
        // the poller moved the acknowledgement only after the process continued
        assertThat(names("/acknowledgements")).doesNotContain("payroll-2026-12.ack");
        assertThat(names("/acknowledgements/processed")).contains("payroll-2026-12.ack");
    }

    @Test
    void aRejectedPayrollIsWithdrawnFromTheOutbox() {
        startPayroll("2026-11");
        awaitWaitingForTheBank("2026-11");
        assertThat(names("/outbox")).contains("payroll-2026-11.csv");

        bankWrites("/acknowledgements/payroll-2026-11.ack", "STATUS=REJECTED;REASON=Account of E-002 is closed");

        HistoricProcessInstance instance = awaitCompleted("2026-11");
        assertThat(endEvent(instance)).isEqualTo("rejected");
        assertThat(variable(instance, "rejectionReason")).isEqualTo("Account of E-002 is closed");
        assertThat(names("/outbox")).doesNotContain("payroll-2026-11.csv");
        assertThat(names("/archive")).doesNotContain("payroll-2026-11.csv");
    }

    @Test
    void anAcceptedPayrollWithAnotherTotalIsRejected() {
        startPayroll("2026-10");
        awaitWaitingForTheBank("2026-10");

        bankWrites("/acknowledgements/payroll-2026-10.ack", "STATUS=ACCEPTED;TOTAL=8000.00");

        HistoricProcessInstance instance = awaitCompleted("2026-10");
        assertThat(endEvent(instance)).isEqualTo("rejected");
        assertThat(variable(instance, "rejectionReason"))
                .isEqualTo("total mismatch: the bank has 8000.00, we exported 8050.50");
        assertThat(names("/outbox")).doesNotContain("payroll-2026-10.csv");
    }

    @Test
    void aPeriodWithoutPayrollLinesCreatesAnIncidentAndUploadsNothing() {
        startPayroll("2027-01");

        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(
                        () -> assertThat(runtimeService.createIncidentQuery().list())
                                .anySatisfy(incident -> assertThat(incident.getIncidentMessage())
                                        .contains("There are no payroll lines for period 2027-01")));
        assertThat(names("/outbox")).doesNotContain("payroll-2027-01.csv");
    }

    @Test
    void aFileThatIsNotAnAcknowledgementCreatesAnIncident() {
        runtimeService.startProcessInstanceByKey("payroll-payment", "2026-09", Map.of("period", "2026-12"));
        awaitWaitingForTheBank("2026-09");

        bankWrites("/acknowledgements/payroll-2026-09.ack", "hello bank");

        await().atMost(Duration.ofSeconds(60))
                .untilAsserted(
                        () -> assertThat(runtimeService.createIncidentQuery().list())
                                .anySatisfy(
                                        incident -> assertThat(incident.getIncidentMessage())
                                                .contains(
                                                        "'payroll-2026-09.ack' is not a valid acknowledgement: 'hello bank' is not KEY=VALUE")));
    }
}
