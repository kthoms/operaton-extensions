/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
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
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Runs the nightly order file import end to end: a CSV dropped on the partner's FTPS server (explicit TLS, the
 * certificate verified against a trust store) starts the process, the rows land in PostgreSQL, the poller archives
 * the file and the process uploads the result report. PostgreSQL runs in a container; the FTPS server is the
 * embedded stand-in of the example, so the files of the partner are plain files on disk here.
 */
@SpringBootTest(
        properties = {
            "operaton.extensions.connector.ftp.inbound.orders.poll-interval=PT1S",
            "operaton.extensions.connector.ftp.inbound.orders.stable-polls=2"
        })
@Testcontainers
@DirtiesContext
class OrderImportIT {

    private static final String CSV_HEADER = "order_id;customer;sku;quantity\n";

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(java.util.Map.of("/var/lib/postgresql/data", "rw"));

    static final DemoFtpsServer partner = startPartner();

    private static DemoFtpsServer startPartner() {
        try {
            return DemoFtpsServer.start(Path.of("target", "demo-ftps-it"), 0);
        } catch (Exception e) {
            throw new IllegalStateException("Cannot start the embedded FTPS server", e);
        }
    }

    @AfterAll
    static void stopPartner() {
        partner.close();
    }

    @DynamicPropertySource
    static void ftpProperties(DynamicPropertyRegistry registry) {
        String prefix = "operaton.extensions.connector.ftp.servers.partner.";
        registry.add(prefix + "port", partner::port);
        registry.add(prefix + "trust-store", () -> partner.trustStore().toString());
        registry.add(prefix + "trust-store-password", () -> DemoFtpsServer.PASSWORD);
    }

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

    private static void drop(String name, String content) throws IOException {
        Path inbox = partner.root().resolve("inbox");
        Path temp = inbox.resolve(name + ".tmp");
        Files.writeString(temp, content, StandardCharsets.UTF_8);
        // the file appears under its final name when it is complete, as a careful partner does
        Files.move(temp, inbox.resolve(name));
    }

    private static List<String> names(String directory) throws IOException {
        try (Stream<Path> files = Files.list(partner.root().resolve(directory))) {
            return files.map(path -> path.getFileName().toString()).sorted().toList();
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
    void anOrderFileIsImportedArchivedAndReported() throws IOException {
        drop(
                "orders-20260101.csv",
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
        assertThat(names("inbox")).doesNotContain("orders-20260101.csv");
        assertThat(names("archive")).contains("orders-20260101.csv");
        String report = Files.readString(partner.root().resolve("reports/orders-20260101.csv.report.txt"));
        assertThat(report)
                .contains("Imported: 2")
                .contains("Rejected: 2")
                .contains("line 4: quantity 'zero' is not a number")
                .contains("line 5: order_id, customer and sku are required");
    }

    @Test
    void aFileThatIsNotAnOrderFileCreatesAnIncidentAndANewOrderFileStillWorks() throws IOException {
        drop("orders-bad.csv", "this is not an order file\n");

        await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
            List<Incident> incidents = runtimeService.createIncidentQuery().list();
            assertThat(incidents)
                    .anySatisfy(incident ->
                            assertThat(incident.getIncidentMessage()).contains("is not an order file"));
        });
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders", Integer.class))
                .isZero();
        assertThat(names("reports")).doesNotContain("orders-bad.csv.report.txt");
        // the file is archived (the engine call succeeded); the process instance holds it for a retry
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(names("archive")).contains("orders-bad.csv"));

        drop("orders-20260102.csv", CSV_HEADER + "B-1;Initech;WIDGET;1\n");
        await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
            HistoricProcessInstance instance = importOf("orders-20260102");
            assertThat(instance).isNotNull();
            assertThat(instance.getState()).isEqualTo("COMPLETED");
        });
        assertThat(jdbc.queryForList("SELECT order_id FROM orders", String.class))
                .containsExactly("B-1");
    }

    @Test
    void aFileThatDoesNotMatchTheFilterIsLeftAlone() throws IOException {
        drop("notes.txt", "hello");
        await().during(Duration.ofSeconds(5)).atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(names("inbox")).contains("notes.txt");
            assertThat(historyService
                            .createHistoricProcessInstanceQuery()
                            .processInstanceBusinessKey("notes.txt")
                            .count())
                    .isZero();
        });
    }
}
