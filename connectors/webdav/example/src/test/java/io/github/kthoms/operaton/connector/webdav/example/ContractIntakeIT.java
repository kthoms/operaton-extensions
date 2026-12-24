/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.webdav.WebdavResults.Entry;
import io.github.kthoms.operaton.connector.webdav.WebdavResults.EntryType;
import io.github.kthoms.operaton.connector.webdav.WebdavServerRegistry;
import io.github.kthoms.operaton.connector.webdav.WebdavSession;
import io.github.kthoms.operaton.connector.webdav.WebdavSession.ListOptions;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.history.HistoricProcessInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * Runs the contract scan intake end to end: a scan dropped in the inbox of a real WebDAV server (the same Apache httpd
 * with mod_dav and the same configuration files as {@code compose.yaml}) starts the process, the contract is
 * registered in PostgreSQL, the scan is stored in the customer folder and the poller moves the dropped file to
 * {@code /processed}. The credentials are the throwaway values of the stand-in.
 */
@SpringBootTest(
        properties = {
            "operaton.extensions.connector.webdav.inbound.contracts.poll-interval=PT1S",
            "operaton.extensions.connector.webdav.inbound.contracts.stable-polls=2"
        })
class ContractIntakeIT {

    // one container per JVM, started here and stopped by the Testcontainers resource reaper
    @ServiceConnection
    static final PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    static final GenericContainer<?> webdav = new GenericContainer<>(DockerImageName.parse("httpd:2.4.62"))
            .withExposedPorts(80)
            .withCopyFileToContainer(
                    MountableFile.forHostPath("webdav/httpd.conf"), "/usr/local/apache2/conf/httpd.conf")
            .withCopyFileToContainer(MountableFile.forHostPath("webdav/htpasswd"), "/usr/local/apache2/conf/htpasswd")
            .withCommand(
                    "sh",
                    "-c",
                    "cd /usr/local/apache2/htdocs && mkdir -p dav/inbox dav/processed dav/rejected dav/contracts"
                            + " && chown -R daemon:daemon . && exec httpd-foreground")
            .waitingFor(Wait.forHttp("/").forStatusCode(200));

    static {
        postgres.start();
        webdav.start();
    }

    @DynamicPropertySource
    static void webdavProperties(DynamicPropertyRegistry registry) {
        registry.add(
                "operaton.extensions.connector.webdav.servers.files.base-url",
                () -> "http://127.0.0.1:" + webdav.getMappedPort(80) + "/dav/");
    }

    @Autowired
    WebdavServerRegistry webdavServers;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    HistoryService historyService;

    @Autowired
    RuntimeService runtimeService;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM contracts");
    }

    private WebdavSession session() {
        return webdavServers.server("files").open();
    }

    private void drop(String path, String content) {
        session().put(path, content.getBytes(StandardCharsets.UTF_8), false, true);
    }

    private List<String> names(String directory) {
        return session()
                .list(directory, new ListOptions(e -> true, 1, EnumSet.of(EntryType.FILE), 100))
                .entries()
                .stream()
                .map(Entry::name)
                .sorted()
                .toList();
    }

    private HistoricProcessInstance intakeOf(String businessKey) {
        return historyService
                .createHistoricProcessInstanceQuery()
                .processDefinitionKey("contract-intake")
                .processInstanceBusinessKey(businessKey)
                .singleResult();
    }

    @Test
    void aContractScanIsRegisteredStoredInTheCustomerFolderAndTheDroppedFileMoved() {
        drop("/inbox/contract-ACME-2026-001.pdf", "%PDF-1.7 scan of the signed contract");

        await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
            HistoricProcessInstance instance = intakeOf("contract-ACME-2026-001");
            assertThat(instance).isNotNull();
            assertThat(instance.getState()).isEqualTo("COMPLETED");
        });

        assertThat(jdbc.queryForObject(
                        "SELECT customer || '|' || size_bytes FROM contracts WHERE contract_no = 'ACME-2026-001'",
                        String.class))
                .isEqualTo("ACME|36");
        assertThat(names("/contracts/ACME")).containsExactly("contract-ACME-2026-001.pdf");
        assertThat(new String(
                        session()
                                .get("/contracts/ACME/contract-ACME-2026-001.pdf", 1000, false)
                                .content(),
                        StandardCharsets.UTF_8))
                .isEqualTo("%PDF-1.7 scan of the signed contract");
        // the poller moved the dropped file only after the process was started
        await().atMost(Duration.ofSeconds(20))
                .untilAsserted(() -> assertThat(names("/inbox")).doesNotContain("contract-ACME-2026-001.pdf"));
        assertThat(names("/processed")).contains("contract-ACME-2026-001.pdf");
    }

    @Test
    void aSecondContractOfTheSameCustomerReusesTheFolder() {
        drop("/inbox/contract-GLOBEX-2026-002.pdf", "first");
        await().atMost(Duration.ofSeconds(60))
                .untilAsserted(() -> assertThat(intakeOf("contract-GLOBEX-2026-002"))
                        .isNotNull()
                        .extracting(HistoricProcessInstance::getState)
                        .isEqualTo("COMPLETED"));

        drop("/inbox/contract-GLOBEX-2026-003.pdf", "second");

        await().atMost(Duration.ofSeconds(60))
                .untilAsserted(() -> assertThat(intakeOf("contract-GLOBEX-2026-003"))
                        .isNotNull()
                        .extracting(HistoricProcessInstance::getState)
                        .isEqualTo("COMPLETED"));
        assertThat(names("/contracts/GLOBEX"))
                .containsExactly("contract-GLOBEX-2026-002.pdf", "contract-GLOBEX-2026-003.pdf");
    }

    @Test
    void aFileWithAnInvalidNameCreatesAnIncidentAndStoresNothing() {
        drop("/inbox/contract-bad_name-2026.pdf", "x");

        await().atMost(Duration.ofSeconds(60))
                .untilAsserted(
                        () -> assertThat(runtimeService.createIncidentQuery().list())
                                .anySatisfy(incident -> assertThat(incident.getIncidentMessage())
                                        .contains("is not a contract scan")));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM contracts", Integer.class))
                .isZero();
        assertThat(session().exists("/contracts/BAD_NAME")).isFalse();
        // the engine call succeeded, so the poller moved the file; the process instance holds it for a retry
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(names("/processed")).contains("contract-bad_name-2026.pdf"));
    }

    @Test
    void aFileThatDoesNotMatchTheFilterIsLeftAlone() {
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
