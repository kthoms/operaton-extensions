/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive;

import static io.github.kthoms.operaton.connector.archive.Fixtures.text;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Stream;
import org.apache.commons.compress.archivers.tar.TarConstants;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.operaton.bpm.engine.ManagementService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/**
 * Crafted archives uploaded to a process: the extraction job fails, and once its retries are used up the incident
 * names the refused entry by position and the limit by its property, never an entry name or content. No file variable
 * is created.
 */
class ArchiveIncidentTest {

    static final ArchivePlugin PLUGIN = new ArchivePlugin();

    static {
        PLUGIN.setMaxEntries(20);
        PLUGIN.setMaxTotalBytes(5_000_000);
    }

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    RuntimeService runtimeService;
    ManagementService managementService;

    @AfterAll
    static void close() {
        PLUGIN.close();
    }

    static Stream<Arguments> hostileArchives() {
        Map<String, byte[]> slipAfterGoodEntry = new LinkedHashMap<>();
        slipAfterGoodEntry.put("ok.txt", text("fine"));
        slipAfterGoodEntry.put("../../../../tmp/evil-payload.sh", text("rm -rf"));
        return Stream.of(
                Arguments.of(
                        "zip slip (..)",
                        Fixtures.zip(slipAfterGoodEntry),
                        "Entry 2 (central directory) has a path with a '..' segment: parent-directory segments are refused (zip slip)"),
                Arguments.of(
                        "zip slip (absolute)",
                        Fixtures.tar(Map.of("/etc/evil-payload", text("x"))),
                        "Entry 1 has an absolute path: absolute paths are refused (zip slip)"),
                Arguments.of(
                        "PAX header bomb (tar.gz)",
                        Fixtures.tarGzWithPaxHeader(4 * 1024 * 1024),
                        "Entry 1 has more than 1048576 bytes of tar header records (PAX or GNU long name): refused as"
                                + " a possible decompression bomb"),
                Arguments.of(
                        "central directory name differs from the local header (zip)",
                        Fixtures.zipWithPatchedCentralDirectory("evil-payload", "../x-payload", null, null),
                        "Entry 1 (central directory) has a path with a '..' segment: parent-directory segments are"
                                + " refused (zip slip)"),
                Arguments.of(
                        "symbolic link (zip)",
                        Fixtures.zipWithSymlink("evil-payload", "/etc/passwd"),
                        "Entry 1 is a symbolic link: links are refused"),
                Arguments.of(
                        "symbolic link (tar)",
                        Fixtures.tarWithSpecialEntry("evil-payload", TarConstants.LF_SYMLINK),
                        "Entry 1 is a symbolic link: links are refused"),
                Arguments.of(
                        "encrypted zip",
                        Fixtures.zipWithEncryptionFlag(),
                        "Entry 1 is encrypted: encrypted archives are refused"),
                Arguments.of(
                        "decompression bomb (ratio)",
                        Fixtures.zip("evil-payload.bin", Fixtures.zeros(4_000_000)),
                        "The archive expands to more than 100 times its compressed size (max-compression-ratio): a"
                                + " possible decompression bomb"),
                Arguments.of(
                        "decompression bomb (total size)",
                        Fixtures.tarGz(Map.of(
                                "a-evil-payload.bin", Fixtures.random(3_000_000, 1),
                                "b-evil-payload.bin", Fixtures.random(3_000_000, 2))),
                        "The archive expands to more than 5000000 bytes (max-total-size)"),
                Arguments.of(
                        "too many entries",
                        Fixtures.zip(Fixtures.manyFiles(21)),
                        "The archive has more than 20 entries (max-entries)"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("hostileArchives")
    @Deployment(resources = "bpmn/extract-async.bpmn")
    void aHostileArchiveEndsInAnIncidentNamingTheRuleNotTheContent(String kind, byte[] archive, String message) {
        String id = runtimeService
                .startProcessInstanceByKey(
                        "extractAsync",
                        Variables.createVariables()
                                .putValue(
                                        "upload",
                                        Variables.fileValue("upload.bin")
                                                .file(archive)
                                                .create()))
                .getId();
        Job job = managementService.createJobQuery().processInstanceId(id).singleResult();
        managementService.setJobRetries(job.getId(), 1);

        assertThatThrownBy(() -> managementService.executeJob(job.getId())).hasMessageContaining(message);

        Incident incident =
                runtimeService.createIncidentQuery().processInstanceId(id).singleResult();
        assertThat(incident).isNotNull();
        assertThat(incident.getActivityId()).isEqualTo("extractUpload");
        assertThat(incident.getIncidentMessage()).isEqualTo(message);
        String stackTrace = managementService.getJobExceptionStacktrace(job.getId());
        assertThat(stackTrace)
                .doesNotContain("evil-payload")
                .doesNotContain("passwd")
                .doesNotContain("rm -rf");
        assertThat(runtimeService.getVariables(id)).containsOnlyKeys("upload");
    }

    @Test
    @Deployment(resources = "bpmn/extract-async.bpmn")
    void aCleanArchiveRunsTheJobToTheUserTask() {
        String id = runtimeService
                .startProcessInstanceByKey(
                        "extractAsync",
                        Variables.createVariables()
                                .putValue(
                                        "upload",
                                        Variables.fileValue("upload.zip")
                                                .file(Fixtures.zip(Fixtures.manyFiles(20)))
                                                .create()))
                .getId();
        Job job = managementService.createJobQuery().processInstanceId(id).singleResult();

        managementService.executeJob(job.getId());

        assertThat(runtimeService.getVariable(id, "fileCount")).isEqualTo(20);
        assertThat(runtimeService.getVariable(id, "file20")).isNotNull();
        assertThat(runtimeService.createIncidentQuery().processInstanceId(id).count())
                .isZero();
    }
}
