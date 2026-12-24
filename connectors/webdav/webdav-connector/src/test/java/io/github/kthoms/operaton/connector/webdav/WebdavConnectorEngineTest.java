/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav;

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
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;

/** The connectors and delegates run from BPMN in an embedded engine against a real Apache httpd with mod_dav. */
class WebdavConnectorEngineTest {

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    @BeforeAll
    static void container() {
        WebdavContainerSupport.ensureStarted();
    }

    @BeforeEach
    void deploy() {
        var deployment = engine.getRepositoryService().createDeployment().name("webdav-test");
        for (String name : new String[] {
            "webdav-roundtrip",
            "webdav-put-string",
            "webdav-get-limited",
            "webdav-get-delete",
            "webdav-secret-per-call",
            "webdav-url-per-call",
            "webdav-unknown-server",
            "webdav-missing-path",
            "webdav-unknown-parameter",
            "webdav-delegate-secret",
            "webdav-delegate-url",
            "webdav-delegates",
            "webdav-async-failing",
            "webdav-rollback"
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
        try (WebdavServer server = new WebdavServer("arrange", WebdavContainerSupport.demo())) {
            server.open().put(path, content, true, true);
        }
    }

    @Test
    void mkcolPutListGetCopyMoveAndDeleteFromAFileVariable() throws Exception {
        String dir = dir();
        ProcessInstance instance = start(
                "webdav-roundtrip",
                Map.of("dir", dir, "name", "orders.csv", "document", csv("orders.csv", "id;qty\n1;2\n")));

        assertThat(historic(instance, "mkcolCreated")).isEqualTo(true);
        assertThat(historic(instance, "putSize")).isEqualTo(11L);
        assertThat(historic(instance, "putCreated")).isEqualTo(true);
        assertThat(historic(instance, "count")).isEqualTo(1);
        assertThat((String) historic(instance, "namesJson")).isEqualTo("[\"orders.csv\"]");
        assertThat((String) historic(instance, "entriesJson")).contains("\"type\":\"file\"", "\"size\":11");
        assertThat(historic(instance, "text")).isEqualTo("id;qty\n1;2\n");
        assertThat(historic(instance, "getSize")).isEqualTo(11L);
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
        assertThat(historic(instance, "copyCreated")).isEqualTo(true);
        assertThat(WebdavContainerSupport.read(dir + "/copy/orders.csv")).isEqualTo("id;qty\n1;2\n");
        assertThat(historic(instance, "deleted")).isEqualTo(true);
        assertThat(WebdavContainerSupport.exists(dir + "/in/orders.csv")).isFalse();
        assertThat(WebdavContainerSupport.exists(dir + "/archive/orders.csv")).isFalse();
        assertThat(WebdavContainerSupport.isDirectory(dir + "/archive")).isTrue();
    }

    @Test
    void aStringIsUploadedAsUtf8() {
        String dir = dir();
        start("webdav-put-string", Map.of("dir", dir, "text", "Grüße"));

        assertThat(WebdavContainerSupport.read(dir + "/note.txt")).isEqualTo("Grüße");
    }

    @Test
    void aDownloadAboveTheCallLimitFailsTheServiceTaskAndKeepsTheFile() {
        String path = dir() + "/big.txt";
        put(path, "0123456789".getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> start("webdav-get-limited", Map.of("path", path)))
                .hasMessageContaining("larger than the limit");
        assertThat(WebdavContainerSupport.exists(path)).isTrue();
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    void deleteAfterDownloadRemovesTheRemoteFile() {
        String path = dir() + "/once.txt";
        put(path, "abc".getBytes(StandardCharsets.UTF_8));

        ProcessInstance instance = start("webdav-get-delete", Map.of("path", path));

        assertThat(historic(instance, "text")).isEqualTo("abc");
        assertThat(historic(instance, "deleted")).isEqualTo(true);
        assertThat(WebdavContainerSupport.exists(path)).isFalse();
    }

    @Test
    void anUnknownServerAndAMissingPathAndAnUnknownParameterFailLoudly() {
        assertThatThrownBy(() -> start("webdav-unknown-server", new HashMap<>()))
                .hasMessageContaining("Unknown WebDAV server")
                .hasMessageContaining("main");
        assertThatThrownBy(() -> start("webdav-missing-path", new HashMap<>()))
                .hasMessageContaining("parameter 'path' is required");
        assertThatThrownBy(() -> start("webdav-unknown-parameter", new HashMap<>()))
                .hasMessageContaining("recursiv")
                .hasMessageContaining("unknown parameter");
    }

    @Test
    void aMissingRemoteFileMakesAnAsyncTaskFailAndOpenAnIncidentAfterTheRetries() {
        ProcessInstance instance = start("webdav-async-failing", Map.of("dir", dir()));
        Job job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        engine.getManagementService().setJobRetries(job.getId(), 1);

        assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                .hasStackTraceContaining("HTTP 404");

        assertThat(engine.getRuntimeService()
                        .createIncidentQuery()
                        .processInstanceId(instance.getId())
                        .incidentType("failedJob")
                        .count())
                .as("a failed call is an incident, never a silent success")
                .isEqualTo(1);
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isEqualTo(1);
    }

    @Test
    void theDelegatesDoTheSameAsTheConnectors() {
        String dir = dir();

        ProcessInstance instance =
                start("webdav-delegates", Map.of("dir", dir, "name", "a.csv", "document", csv("a.csv", "x;y\n")));

        assertThat(historic(instance, "mkCreated")).isEqualTo(true);
        assertThat(historic(instance, "webdavPath")).isEqualTo(dir + "/d/a.csv");
        assertThat(historic(instance, "webdavSize")).isEqualTo(4L);
        assertThat(historic(instance, "listingCount")).isEqualTo(1);
        assertThat((String) historic(instance, "listingNamesJson")).isEqualTo("[\"a.csv\"]");
        assertThat(historic(instance, "cpCreated")).isEqualTo(true);
        assertThat(historic(instance, "mvTarget")).isEqualTo(dir + "/d/moved.csv");
        assertThat(historic(instance, "delDeleted")).isEqualTo(true);
        assertThat(historic(instance, "fetched")).isNotNull();
        assertThat(WebdavContainerSupport.exists(dir + "/d/moved.csv")).isFalse();
        assertThat(WebdavContainerSupport.read(dir + "/d/copy.csv")).isEqualTo("x;y\n");
    }

    @Test
    void aResultWithoutAValueOverwritesTheVariableOfAnEarlierCall() {
        String dir = dir();

        // Apache sends no ETag for a MOVE or a COPY: the variables of an earlier call must not survive it
        ProcessInstance instance = start(
                "webdav-delegates",
                Map.of(
                        "dir", dir,
                        "name", "a.csv",
                        "document", csv("a.csv", "x;y\n"),
                        "mvEtag", "stale-etag-of-an-earlier-move",
                        "cpEtag", "stale-etag-of-an-earlier-copy"));

        for (String name : new String[] {"mvEtag", "cpEtag"}) {
            HistoricVariableInstance variable = engine.getHistoryService()
                    .createHistoricVariableInstanceQuery()
                    .processInstanceId(instance.getId())
                    .variableName(name)
                    .singleResult();
            assertThat(variable).as(name).isNotNull();
            assertThat(variable.getValue()).as(name).isNull();
        }
        assertThat(historic(instance, "webdavCreated")).isEqualTo(true);
    }

    @Test
    void aTaskThatFailsAfterAnUploadRollsTheEngineBackButNotTheServer() {
        String dir = dir();

        assertThatThrownBy(() -> start("webdav-rollback", Map.of("dir", dir)))
                .hasStackTraceContaining("variableThatDoesNotExist");

        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .as("the engine transaction was rolled back")
                .isZero();
        assertThat(WebdavContainerSupport.read(dir + "/rolled-back.txt"))
                .as("the upload is not part of that transaction and stays: the README says so")
                .isEqualTo("written");
    }
}
