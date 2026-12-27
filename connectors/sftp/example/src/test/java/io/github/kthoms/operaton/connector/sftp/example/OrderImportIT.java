/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.sftp.SftpResults.Entry;
import io.github.kthoms.operaton.connector.sftp.SftpResults.EntryType;
import io.github.kthoms.operaton.connector.sftp.SftpServerRegistry;
import io.github.kthoms.operaton.connector.sftp.SftpSession;
import io.github.kthoms.operaton.connector.sftp.SftpSession.ListOptions;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.EnumSet;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.history.HistoricProcessInstance;
import org.operaton.bpm.engine.runtime.Incident;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * Runs the nightly order file import end to end: a CSV dropped on a real SFTP server starts the
 * process, the rows land in PostgreSQL, the poller archives the file and the process uploads the
 * result report.
 */
@SpringBootTest(
        properties = {
            "operaton.extensions.connector.sftp.inbound.orders.poll-interval=PT1S",
            "operaton.extensions.connector.sftp.inbound.orders.stable-polls=2"
        })
@Testcontainers
class OrderImportIT {

    private static final String CSV_HEADER = "order_id;customer;sku;quantity\n";

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    // atmoz/sftp:debian (Debian 13, OpenSSH 10.0p2) pinned by digest: the floating :alpine tag moved to
    // OpenSSH 10.6, whose pre-auth seccomp sandbox is fatal since 10.4, so its amd64-only image fails
    // every login when emulated on arm64 hosts (prctl(PR_SET_SECCOMP): Invalid argument [preauth])
    private static final String SFTP_IMAGE =
            "atmoz/sftp@sha256:c460b4d1e358a5eb7a7be41f9f66f8dea86bc39e66f3b0747d054df18d6a33ce";

    @Container
    static GenericContainer<?> sftp = new GenericContainer<>(DockerImageName.parse(SFTP_IMAGE))
            .withExposedPorts(22)
            .withCommand("partner:partner:::inbox,archive,rejected,reports")
            .withCopyFileToContainer(
                    MountableFile.forHostPath("sftp/ssh_host_ed25519_key", 0600), "/etc/ssh/ssh_host_ed25519_key")
            .waitingFor(Wait.forLogMessage(".*Server listening on 0\\.0\\.0\\.0 port 22.*\\n", 1));

    @DynamicPropertySource
    static void sftpProperties(DynamicPropertyRegistry registry) {
        String prefix = "operaton.extensions.connector.sftp.servers.partner.";
        registry.add(prefix + "host", sftp::getHost);
        registry.add(prefix + "port", () -> sftp.getMappedPort(22));
    }

    @Autowired
    SftpServerRegistry sftpServers;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    HistoryService historyService;

    @Autowired
    RuntimeService runtimeService;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM orders");
    }

    private void drop(String path, String content) {
        try (SftpSession session = sftpServers.server("partner").open()) {
            session.put(path, content.getBytes(StandardCharsets.UTF_8), false, true, true, null);
        }
    }

    private List<String> names(String directory) {
        try (SftpSession session = sftpServers.server("partner").open()) {
            return session
                    .list(directory, new ListOptions(e -> true, 1, EnumSet.of(EntryType.FILE), 100))
                    .entries()
                    .stream()
                    .map(Entry::name)
                    .sorted()
                    .toList();
        }
    }

    private String read(String path) {
        try (SftpSession session = sftpServers.server("partner").open()) {
            return new String(session.get(path, 100_000, false).content(), StandardCharsets.UTF_8);
        }
    }

    private HistoricProcessInstance importOf(String businessKey) {
        return historyService
                .createHistoricProcessInstanceQuery()
                .processDefinitionKey("order-file-import")
                .processInstanceBusinessKey(businessKey)
                .singleResult();
    }

    @Test
    void anOrderFileIsImportedArchivedAndReported() {
        drop(
                "/inbox/orders-20260101.csv",
                CSV_HEADER + "A-1;ACME;WIDGET;5\nA-2;Globex;GADGET;2\nA-3;ACME;WIDGET;zero\nA-4;;WIDGET;1\n");

        await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
            HistoricProcessInstance instance = importOf("orders-20260101");
            assertThat(instance).isNotNull();
            assertThat(instance.getState()).isEqualTo("COMPLETED");
        });

        assertThat(jdbc.queryForList("SELECT order_id FROM orders ORDER BY order_id", String.class))
                .containsExactly("A-1", "A-2");
        assertThat(jdbc.queryForObject("SELECT source_file FROM orders WHERE order_id = 'A-1'", String.class))
                .isEqualTo("orders-20260101.csv");
        // the poller moved the file only after the process was started
        assertThat(names("/inbox")).doesNotContain("orders-20260101.csv");
        assertThat(names("/archive")).contains("orders-20260101.csv");
        String report = read("/reports/orders-20260101.csv.report.txt");
        assertThat(report)
                .contains("Imported: 2")
                .contains("Rejected: 2")
                .contains("line 4: quantity 'zero' is not a number")
                .contains("line 5: order_id, customer and sku are required");
    }

    @Test
    void aFileThatIsNotAnOrderFileCreatesAnIncidentAndANewOrderFileStillWorks() {
        drop("/inbox/orders-bad.csv", "this is not an order file\n");

        await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
            List<Incident> incidents = runtimeService.createIncidentQuery().list();
            assertThat(incidents)
                    .anySatisfy(incident ->
                            assertThat(incident.getIncidentMessage()).contains("is not an order file"));
        });
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders", Integer.class))
                .isZero();
        assertThat(names("/archive")).doesNotContain("never-there");
        assertThat(names("/reports")).doesNotContain("orders-bad.csv.report.txt");
        // the file is archived (the engine call succeeded); the process instance holds it for a retry
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(names("/archive")).contains("orders-bad.csv"));

        drop("/inbox/orders-20260102.csv", CSV_HEADER + "B-1;Initech;WIDGET;1\n");
        await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
            HistoricProcessInstance instance = importOf("orders-20260102");
            assertThat(instance).isNotNull();
            assertThat(instance.getState()).isEqualTo("COMPLETED");
        });
        assertThat(jdbc.queryForList("SELECT order_id FROM orders", String.class))
                .containsExactly("B-1");
    }

    @Test
    void aFileThatDoesNotMatchTheFilterIsLeftAlone() throws InterruptedException {
        drop("/inbox/notes.txt", "hello");
        await().during(Duration.ofSeconds(5)).atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(names("/inbox")).contains("notes.txt");
            assertThat(historyService
                            .createHistoricProcessInstanceQuery()
                            .processInstanceBusinessKey("notes.txt")
                            .count())
                    .isZero();
        });
    }
}
