/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.ftp.FtpResults;
import io.github.kthoms.operaton.connector.ftp.FtpServer;
import io.github.kthoms.operaton.connector.ftp.FtpServerConfig;
import io.github.kthoms.operaton.connector.ftp.FtpSession;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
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
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Runs the nightly order file import end to end: a CSV dropped on the partner's FTPS server (explicit TLS, the
 * certificate verified against a trust store) starts the process, the rows land in PostgreSQL, the poller archives
 * the file and the process uploads the result report. PostgreSQL and the partner's FTPS server (the vsftpd image of
 * compose.yaml, with the configuration of {@link DemoSetup}) run in containers: Docker is required.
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

    /** The passive data ports of the partner's server, published to the same host ports. */
    private static final int PASSIVE_FROM = 21200;

    private static final int PASSIVE_TO = 21209;

    private static final Path DIRECTORY = Path.of("target", "demo-ftps-it");

    private static final DemoSetup.Prepared SETUP = prepareSetup();

    /** The partner's FTPS server: the vsftpd image of compose.yaml with the configuration of DemoSetup. */
    @Container
    static final GenericContainer<?> partner = partnerContainer();

    private static DemoSetup.Prepared prepareSetup() {
        try {
            return DemoSetup.prepare(DIRECTORY, PASSIVE_FROM, PASSIVE_TO);
        } catch (Exception e) {
            throw new IllegalStateException("Cannot prepare the key material of the FTPS server", e);
        }
    }

    private static GenericContainer<?> partnerContainer() {
        try {
            GenericContainer<?> container = new GenericContainer<>("garethflowers/ftp-server:0.10.0")
                    .withEnv("FTP_USER", DemoSetup.USER)
                    .withEnv("FTP_PASS", DemoSetup.PASSWORD)
                    .withCopyToContainer(Transferable.of(Files.readAllBytes(SETUP.config())), "/etc/vsftpd-demo.conf")
                    .withCopyToContainer(
                            Transferable.of(Files.readAllBytes(SETUP.certificate()), 0644), "/certs/cert.pem")
                    .withCopyToContainer(
                            Transferable.of(Files.readAllBytes(SETUP.privateKey()), 0600), "/certs/key.pem")
                    .withCommand("/usr/sbin/vsftpd", "/etc/vsftpd-demo.conf")
                    .withCreateContainerCmdModifier(
                            command -> command.getHostConfig().withInit(true))
                    .withExposedPorts(21)
                    .waitingFor(Wait.forListeningPort().withStartupTimeout(Duration.ofMinutes(2)));
            List<String> bindings = new ArrayList<>();
            for (int port = PASSIVE_FROM; port <= PASSIVE_TO; port++) {
                bindings.add(port + ":" + port);
            }
            container.setPortBindings(bindings);
            return container;
        } catch (IOException e) {
            throw new IllegalStateException("Cannot configure the FTPS container", e);
        }
    }

    @DynamicPropertySource
    static void ftpProperties(DynamicPropertyRegistry registry) {
        String prefix = "operaton.extensions.connector.ftp.servers.partner.";
        registry.add(prefix + "host", partner::getHost);
        registry.add(prefix + "port", () -> partner.getMappedPort(21));
        registry.add(prefix + "trust-store", () -> SETUP.trustStore().toString());
    }

    /** The partner's files, seen and changed the way any FTPS client does: through the connector's own session. */
    private static FtpServer partnerServer;

    @BeforeAll
    static void connectAsThePartner() throws IOException {
        FtpServerConfig config = new FtpServerConfig();
        config.setHost(partner.getHost());
        config.setPort(partner.getMappedPort(21));
        config.setUsername(DemoSetup.USER);
        config.setPassword(DemoSetup.PASSWORD);
        config.setTrustStore(SETUP.trustStore().toString());
        config.setTrustStorePassword(DemoSetup.STORE_PASSWORD);
        config.setTlsProtocols("TLSv1.2");
        partnerServer = new FtpServer("partner-it", config);
        try (FtpSession session = partnerServer.open()) {
            for (String folder : DemoSetup.FOLDERS) {
                session.mkdir("/" + folder, true);
            }
        }
    }

    @AfterAll
    static void disconnect() {
        partnerServer.close();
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

    private static void drop(String name, String content) {
        // the file appears under its final name when it is complete, as a careful partner does (atomic upload)
        try (FtpSession session = partnerServer.open()) {
            session.put("/inbox/" + name, content.getBytes(StandardCharsets.UTF_8), false, true, true);
        }
    }

    private static List<String> names(String directory) {
        try (FtpSession session = partnerServer.open()) {
            return session.list("/" + directory, FtpSession.ListOptions.filesIn(100)).entries().stream()
                    .map(FtpResults.Entry::name)
                    .sorted()
                    .toList();
        }
    }

    private static String read(String path) {
        try (FtpSession session = partnerServer.open()) {
            return new String(session.get(path, 1_000_000, false).content(), StandardCharsets.UTF_8);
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
        String report = read("/reports/orders-20260101.csv.report.txt");
        assertThat(report)
                .contains("Imported: 2")
                .contains("Rejected: 2")
                .contains("line 4: quantity 'zero' is not a number")
                .contains("line 5: order_id, customer and sku are required");
    }

    @Test
    void aFileThatIsNotAnOrderFileCreatesAnIncidentAndANewOrderFileStillWorks() {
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
    void aFileThatDoesNotMatchTheFilterIsLeftAlone() {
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
