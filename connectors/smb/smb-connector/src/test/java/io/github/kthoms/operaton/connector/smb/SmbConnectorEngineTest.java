/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.smb;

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

/** The connectors and delegates run from BPMN in an embedded engine against a real SMB server. */
class SmbConnectorEngineTest {

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    @BeforeAll
    static void container() {
        SmbContainerSupport.ensureStarted();
    }

    @BeforeEach
    void deploy() {
        var deployment = engine.getRepositoryService().createDeployment().name("smb-test");
        for (String name : new String[] {
            "smb-roundtrip",
            "smb-put-string",
            "smb-put-directory",
            "smb-get-limited",
            "smb-get-delete",
            "smb-secret-per-call",
            "smb-unknown-param",
            "smb-delegate-secret",
            "smb-wrong-password",
            "smb-path-escape",
            "smb-unknown-server",
            "smb-missing-path",
            "smb-delegates"
        }) {
            deployment.addClasspathResource("bpmn/" + name + ".bpmn");
        }
        engine.manageDeployment(deployment.deploy());
    }

    private static String dir() {
        return "/" + UUID.randomUUID().toString().substring(0, 8);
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
        try (SmbServer server = new SmbServer("arrange", SmbContainerSupport.demo());
                SmbSession session = server.open()) {
            session.put(path, content, true, true, true);
        }
    }

    private static boolean exists(String path) {
        try (SmbServer server = new SmbServer("assert", SmbContainerSupport.demo());
                SmbSession session = server.open()) {
            return session.exists(path);
        }
    }

    @Test
    void mkdirPutListGetMoveAndDeleteFromAFileVariable() throws Exception {
        String dir = dir();
        ProcessInstance instance = start(
                "smb-roundtrip",
                Map.of("dir", dir, "name", "orders.csv", "document", csv("orders.csv", "id;qty\n1;2\n")));

        assertThat(historic(instance, "mkdirCreated")).isEqualTo(true);
        assertThat(historic(instance, "putSize")).isEqualTo(11L);
        assertThat(historic(instance, "putAtomic")).isEqualTo(true);
        assertThat(historic(instance, "count")).isEqualTo(1);
        assertThat((String) historic(instance, "namesJson")).isEqualTo("[\"orders.csv\"]");
        assertThat((String) historic(instance, "entriesJson")).contains("\"attributes\":", "\"type\":\"file\"");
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
        start("smb-put-string", Map.of("dir", dir, "text", "Grüße"));
        try (SmbServer server = new SmbServer("assert", SmbContainerSupport.demo());
                SmbSession session = server.open()) {
            assertThat(new String(session.get(dir + "/note.txt", 100, false).content(), StandardCharsets.UTF_8))
                    .isEqualTo("Grüße");
        }
    }

    @Test
    void aDelegatePathEndingInASeparatorTakesTheFileNameOfTheFileVariable() {
        String dir = dir();
        for (String separator : new String[] {"/", "\\"}) {
            String name = "f" + (separator.equals("/") ? "1" : "2") + ".csv";
            ProcessInstance instance = start(
                    "smb-put-directory", Map.of("target", dir + "/in" + separator, "document", csv(name, "a;b\n")));
            assertThat(historic(instance, "smbPath")).isEqualTo(dir.substring(1) + "/in/" + name);
            assertThat(exists(dir + "/in/" + name)).isTrue();
        }
        assertThatThrownBy(() -> start("smb-put-directory", Map.of("target", dir + "/in/", "document", "plain text")))
                .hasMessageContaining("ends with '/' but the content has no file name");
    }

    @Test
    void aDownloadAboveTheLimitFailsTheServiceTask() {
        String path = dir() + "/big.txt";
        put(path, "0123456789".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> start("smb-get-limited", Map.of("path", path)))
                .hasMessageContaining("download limit of 5");
        assertThat(exists(path)).isTrue();
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    void deleteAfterDownloadRemovesTheRemoteFile() {
        String path = dir() + "/once.txt";
        put(path, "abc".getBytes(StandardCharsets.UTF_8));
        ProcessInstance instance = start("smb-get-delete", Map.of("path", path));
        assertThat(historic(instance, "text")).isEqualTo("abc");
        assertThat(historic(instance, "deleted")).isEqualTo(true);
        assertThat(exists(path)).isFalse();
    }

    @Test
    void aConnectionSettingOnTheCallIsRefused() {
        assertThatThrownBy(() -> start("smb-secret-per-call", new HashMap<>()))
                .hasMessageContaining("parameter 'password' is not accepted on a call");
    }

    @Test
    void anUnknownInputParameterOfAConnectorFailsTheCallInsteadOfKeepingADefault() {
        String path = "/unknown-param.txt";
        assertThatThrownBy(() -> start("smb-unknown-param", new HashMap<>()))
                .hasMessageContaining("smb-put: unknown parameter 'overwite'")
                .hasMessageContaining("createParents, overwrite, path");
        assertThat(exists(path)).as("nothing was uploaded").isFalse();
    }

    @Test
    void credentialAndEndpointNamesAreRefusedWhateverTheirCase() throws Exception {
        String template;
        try (InputStream in = getClass().getResourceAsStream("/bpmn/smb-delegate-secret.bpmn")) {
            template = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        int n = 0;
        for (String name : new String[] {"Password", "TOKEN", "Secret", "uRl", "Host", "MinDialect", "USER"}) {
            String key = "smb-delegate-secret-" + n++;
            String xml = template.replace("smb-delegate-secret", key).replace("${name}", name);
            engine.manageDeployment(engine.getRepositoryService()
                    .createDeployment()
                    .addString(key + ".bpmn", xml)
                    .deploy());
            assertThatThrownBy(() -> start(key, new HashMap<>()))
                    .as(name)
                    .hasMessageContaining("parameter '" + name + "' is not accepted on a call");
        }
    }

    @Test
    void aWrongPasswordFailsTheServiceTask() {
        assertThatThrownBy(() -> start("smb-wrong-password", new HashMap<>()))
                .hasMessageContaining("Authentication to SMB server 'wrong-password'")
                .hasMessageContaining("rejected the configured credentials");
        assertThat(exists("/x.txt")).isFalse();
    }

    @Test
    void aPathThatLeavesTheShareFailsTheServiceTask() {
        for (String escape : new String[] {"/../outside.txt", "a/../../outside.txt", "\\\\server\\share\\x"}) {
            assertThatThrownBy(() -> start("smb-path-escape", Map.of("escape", escape)))
                    .hasMessageContaining("is refused")
                    .hasMessageContaining("cannot leave it");
        }
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    void anUnknownServerAndAMissingPathFailLoudly() {
        assertThatThrownBy(() -> start("smb-unknown-server", new HashMap<>()))
                .hasMessageContaining("Unknown SMB server 'nope'")
                .hasMessageContaining("main");
        assertThatThrownBy(() -> start("smb-missing-path", new HashMap<>()))
                .hasMessageContaining("parameter 'path' is required");
    }

    @Test
    void theDelegatesDoTheSameAsTheConnectors() {
        String dir = dir();
        ProcessInstance instance =
                start("smb-delegates", Map.of("dir", dir, "name", "a.csv", "document", csv("a.csv", "x;y\n")));
        assertThat(historic(instance, "smbPath")).isEqualTo(dir.substring(1) + "/d/a.csv");
        assertThat(historic(instance, "smbSize")).isEqualTo(4L);
        assertThat(historic(instance, "listingCount")).isEqualTo(1);
        assertThat((String) historic(instance, "listingNamesJson")).isEqualTo("[\"a.csv\"]");
        assertThat(historic(instance, "mvTarget")).isEqualTo(dir.substring(1) + "/d/moved.csv");
        assertThat(historic(instance, "delDeleted")).isEqualTo(true);
        assertThat(historic(instance, "fetched")).isNotNull();
        assertThat(exists(dir + "/d/moved.csv")).isFalse();
    }
}
