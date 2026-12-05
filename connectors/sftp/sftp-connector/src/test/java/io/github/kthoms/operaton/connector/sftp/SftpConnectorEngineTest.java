/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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

/** The connectors and delegates run from BPMN in an embedded engine against a real SFTP server. */
class SftpConnectorEngineTest {

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    @BeforeAll
    static void container() {
        SftpContainerSupport.ensureStarted();
    }

    @BeforeEach
    void deploy() {
        var deployment = engine.getRepositoryService().createDeployment().name("sftp-test");
        for (String name : new String[] {
            "sftp-roundtrip",
            "sftp-put-string",
            "sftp-get-limited",
            "sftp-get-delete",
            "sftp-secret-per-call",
            "sftp-wrong-host-key",
            "sftp-unknown-server",
            "sftp-missing-path",
            "sftp-delegates"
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
        try (SftpServer server = new SftpServer("arrange", SftpContainerSupport.demo());
                SftpSession session = server.open()) {
            session.put(path, content, true, true, true, null);
        }
    }

    private static boolean exists(String path) {
        try (SftpServer server = new SftpServer("assert", SftpContainerSupport.demo());
                SftpSession session = server.open()) {
            return session.exists(path);
        }
    }

    @Test
    void mkdirPutListGetMoveAndDeleteFromAFileVariable() throws Exception {
        String dir = dir();
        ProcessInstance instance = start(
                "sftp-roundtrip",
                Map.of("dir", dir, "name", "orders.csv", "document", csv("orders.csv", "id;qty\n1;2\n")));

        assertThat(historic(instance, "mkdirCreated")).isEqualTo(true);
        assertThat(historic(instance, "putSize")).isEqualTo(11L);
        assertThat(historic(instance, "putAtomic")).isEqualTo(true);
        assertThat(historic(instance, "count")).isEqualTo(1);
        assertThat((String) historic(instance, "namesJson")).isEqualTo("[\"orders.csv\"]");
        assertThat((String) historic(instance, "entriesJson")).contains("\"permissions\":\"640\"", "\"type\":\"file\"");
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
        start("sftp-put-string", Map.of("dir", dir, "text", "Grüße"));
        try (SftpServer server = new SftpServer("assert", SftpContainerSupport.demo());
                SftpSession session = server.open()) {
            assertThat(new String(session.get(dir + "/note.txt", 100, false).content(), StandardCharsets.UTF_8))
                    .isEqualTo("Grüße");
        }
    }

    @Test
    void aDownloadAboveTheLimitFailsTheServiceTask() {
        String path = dir() + "/big.txt";
        put(path, "0123456789".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> start("sftp-get-limited", Map.of("path", path)))
                .hasMessageContaining("download limit of 5");
        assertThat(exists(path)).isTrue();
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    void deleteAfterDownloadRemovesTheRemoteFile() {
        String path = dir() + "/once.txt";
        put(path, "abc".getBytes(StandardCharsets.UTF_8));
        ProcessInstance instance = start("sftp-get-delete", Map.of("path", path));
        assertThat(historic(instance, "text")).isEqualTo("abc");
        assertThat(historic(instance, "deleted")).isEqualTo(true);
        assertThat(exists(path)).isFalse();
    }

    @Test
    void aConnectionSettingOnTheCallIsRefused() {
        assertThatThrownBy(() -> start("sftp-secret-per-call", new HashMap<>()))
                .hasMessageContaining("parameter 'password' is not accepted on a call");
    }

    @Test
    void aHostKeyMismatchFailsTheServiceTask() {
        assertThatThrownBy(() -> start("sftp-wrong-host-key", new HashMap<>()))
                .hasMessageContaining("does not match host-key-fingerprint");
        assertThat(exists("/data/x.txt")).isFalse();
    }

    @Test
    void anUnknownServerAndAMissingPathFailLoudly() {
        assertThatThrownBy(() -> start("sftp-unknown-server", new HashMap<>()))
                .hasMessageContaining("Unknown SFTP server 'nope'")
                .hasMessageContaining("main");
        assertThatThrownBy(() -> start("sftp-missing-path", new HashMap<>()))
                .hasMessageContaining("parameter 'path' is required");
    }

    @Test
    void theDelegatesDoTheSameAsTheConnectors() {
        String dir = dir();
        ProcessInstance instance =
                start("sftp-delegates", Map.of("dir", dir, "name", "a.csv", "document", csv("a.csv", "x;y\n")));
        assertThat(historic(instance, "sftpPath")).isEqualTo(dir + "/d/a.csv");
        assertThat(historic(instance, "sftpSize")).isEqualTo(4L);
        assertThat(historic(instance, "listingCount")).isEqualTo(1);
        assertThat((String) historic(instance, "listingNamesJson")).isEqualTo("[\"a.csv\"]");
        assertThat(historic(instance, "mvTarget")).isEqualTo(dir + "/d/moved.csv");
        assertThat(historic(instance, "delDeleted")).isEqualTo(true);
        assertThat(historic(instance, "fetched")).isNotNull();
        assertThat(exists(dir + "/d/moved.csv")).isFalse();
    }
}
