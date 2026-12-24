/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.slf4j.LoggerFactory;

/** The connectors and delegates run from BPMN in an embedded engine against a real FTP server. */
class FtpConnectorEngineTest {

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    @BeforeAll
    static void container() {
        FtpTestSupport.ensureStarted();
    }

    @BeforeEach
    void deploy() {
        var deployment = engine.getRepositoryService().createDeployment().name("ftp-test");
        for (String name : new String[] {
            "ftp-roundtrip",
            "ftp-put-string",
            "ftp-get-limited",
            "ftp-get-delete",
            "ftp-secret-per-call",
            "ftp-untrusted-certificate",
            "ftp-unknown-server",
            "ftp-missing-path",
            "ftp-delegates"
        }) {
            deployment.addClasspathResource("bpmn/" + name + ".bpmn");
        }
        engine.manageDeployment(deployment.deploy());
    }

    private static String dir() {
        return "/data/" + UUID.randomUUID().toString().substring(0, 8);
    }

    private static ProcessInstance start(String key, Map<String, Object> variables) {
        return engine.getRuntimeService().startProcessInstanceByKey(key, variables);
    }

    private static Object historic(ProcessInstance instance, String name) {
        HistoricVariableInstance value = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(name)
                .singleResult();
        return value == null ? null : value.getValue();
    }

    private static FileValue csv(String name, String text) {
        return Variables.fileValue(name)
                .file(text.getBytes(StandardCharsets.UTF_8))
                .mimeType("text/csv")
                .create();
    }

    private static void put(String path, byte[] content) {
        try (FtpServer server = new FtpServer("arrange", FtpTestSupport.demo());
                FtpSession session = server.open()) {
            session.put(path, content, true, true, true);
        }
    }

    private static boolean exists(String path) {
        try (FtpServer server = new FtpServer("assert", FtpTestSupport.demo());
                FtpSession session = server.open()) {
            return session.exists(path);
        }
    }

    @Test
    void mkdirPutListGetMoveAndDeleteFromAFileVariable() throws Exception {
        String dir = dir();
        ProcessInstance instance = start(
                "ftp-roundtrip",
                Map.of("dir", dir, "name", "orders.csv", "document", csv("orders.csv", "id;qty\n1;2\n")));

        assertThat(historic(instance, "mkdirCreated")).isEqualTo(true);
        assertThat(historic(instance, "putSize")).isEqualTo(11L);
        assertThat(historic(instance, "putAtomic")).isEqualTo(true);
        assertThat(historic(instance, "count")).isEqualTo(1);
        assertThat((String) historic(instance, "namesJson")).isEqualTo("[\"orders.csv\"]");
        assertThat((String) historic(instance, "entriesJson")).contains("\"type\":\"file\"", "\"size\":11");
        assertThat(historic(instance, "text")).isEqualTo("id;qty\n1;2\n");
        assertThat(historic(instance, "contentType")).isEqualTo("text/csv");
        FileValue downloaded = (FileValue) engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName("downloaded")
                .singleResult()
                .getTypedValue();
        assertThat(downloaded.getFilename()).isEqualTo("orders.csv");
        try (InputStream in = downloaded.getValue()) {
            assertThat(new String(in.readAllBytes(), StandardCharsets.UTF_8)).isEqualTo("id;qty\n1;2\n");
        }
        assertThat(historic(instance, "deleted")).isEqualTo(true);
        assertThat(exists(dir + "/in/orders.csv")).isFalse();
        assertThat(exists(dir + "/archive/orders.csv")).isFalse();
        assertThat(exists(dir + "/archive")).isTrue();
    }

    @Test
    void aStringIsUploadedAsUtf8() {
        String dir = dir();
        start("ftp-put-string", Map.of("dir", dir, "text", "Grüße"));
        try (FtpServer server = new FtpServer("assert", FtpTestSupport.demo());
                FtpSession session = server.open()) {
            assertThat(new String(session.get(dir + "/note.txt", 100, false).content(), StandardCharsets.UTF_8))
                    .isEqualTo("Grüße");
        }
    }

    /**
     * ERR-9: the upload is confirmed by the server, then the server drops the connection instead of answering QUIT.
     * Nothing after the confirmed change may fail the task: the process goes on, the file is there, a WARN says the
     * session was not closed cleanly.
     */
    @Test
    void aServerThatDropsTheConnectionAfterAConfirmedUploadDoesNotFailTheTask() {
        String dir = dir();
        Logger logger = (Logger) LoggerFactory.getLogger(FtpSession.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        FtpTestSupport.server().dropOnQuit(true);
        try {
            ProcessInstance instance = start("ftp-put-string", Map.of("dir", dir, "text", "confirmed"));
            assertThat(instance.isEnded()).isTrue();
        } finally {
            FtpTestSupport.server().dropOnQuit(false);
            logger.detachAppender(appender);
        }
        try (FtpServer server = new FtpServer("assert", FtpTestSupport.demo());
                FtpSession session = server.open()) {
            assertThat(new String(session.get(dir + "/note.txt", 100, false).content(), StandardCharsets.UTF_8))
                    .isEqualTo("confirmed");
        }
        assertThat(appender.list)
                .filteredOn(e -> e.getLevel() == Level.WARN)
                .extracting(ILoggingEvent::getFormattedMessage)
                .anySatisfy(message -> assertThat(message)
                        .contains("did not acknowledge the end of the session")
                        .contains("the operation itself completed"));
    }

    @Test
    void aDownloadAboveTheLimitFailsTheServiceTask() {
        String path = dir() + "/big.txt";
        put(path, "0123456789".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> start("ftp-get-limited", Map.of("path", path)))
                .hasMessageContaining("download limit of 5");
        assertThat(exists(path)).isTrue();
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    void deleteAfterDownloadRemovesTheRemoteFile() {
        String path = dir() + "/once.txt";
        put(path, "abc".getBytes(StandardCharsets.UTF_8));
        ProcessInstance instance = start("ftp-get-delete", Map.of("path", path));
        assertThat(historic(instance, "text")).isEqualTo("abc");
        assertThat(historic(instance, "deleted")).isEqualTo(true);
        assertThat(exists(path)).isFalse();
    }

    @Test
    void aConnectionSettingOnTheCallIsRefused() {
        assertThatThrownBy(() -> start("ftp-secret-per-call", new HashMap<>()))
                .hasMessageContaining("parameter 'password' is not accepted on a call");
    }

    @Test
    void anUntrustedServerCertificateFailsTheServiceTask() {
        assertThatThrownBy(() -> start("ftp-untrusted-certificate", new HashMap<>()))
                .isInstanceOf(FtpTlsException.class)
                .hasMessageContaining("TLS handshake")
                .hasMessageContaining("before the user name was sent");
        assertThat(exists("/data/x.txt")).isFalse();
    }

    @Test
    void anUnknownServerAndAMissingPathFailLoudly() {
        assertThatThrownBy(() -> start("ftp-unknown-server", new HashMap<>()))
                .hasMessageContaining("Unknown FTP server 'nope'")
                .hasMessageContaining("main");
        assertThatThrownBy(() -> start("ftp-missing-path", new HashMap<>()))
                .hasMessageContaining("parameter 'path' is required");
    }

    @Test
    void theDelegatesDoTheSameAsTheConnectors() {
        String dir = dir();
        ProcessInstance instance =
                start("ftp-delegates", Map.of("dir", dir, "name", "a.csv", "document", csv("a.csv", "x;y\n")));
        assertThat(historic(instance, "ftpPath")).isEqualTo(dir + "/d/a.csv");
        assertThat(historic(instance, "ftpSize")).isEqualTo(4L);
        assertThat(historic(instance, "listingCount")).isEqualTo(1);
        assertThat((String) historic(instance, "listingNamesJson")).isEqualTo("[\"a.csv\"]");
        assertThat(historic(instance, "mvTarget")).isEqualTo(dir + "/d/moved.csv");
        assertThat(historic(instance, "delDeleted")).isEqualTo(true);
        assertThat(historic(instance, "fetched")).isNotNull();
        assertThat(exists(dir + "/d/moved.csv")).isFalse();
    }
}
