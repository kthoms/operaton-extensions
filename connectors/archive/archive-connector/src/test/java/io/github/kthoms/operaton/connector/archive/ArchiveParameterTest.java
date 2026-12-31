/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive;

import static io.github.kthoms.operaton.connector.archive.Fixtures.text;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.archive.operation.ArchiveAction;
import io.github.kthoms.operaton.connector.archive.operation.ArchiveOperation;
import io.github.kthoms.operaton.connector.archive.service.ArchiveConnectorException;
import io.github.kthoms.operaton.connector.archive.service.ArchiveService;
import io.github.kthoms.operaton.connector.archive.service.ArchiveSettings;
import java.io.ByteArrayInputStream;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;

/** Parameter handling of the operations, called as the connectors call it, without a process activity. */
class ArchiveParameterTest {

    private final ArchiveService service = new ArchiveService(ArchiveSettings.defaults());

    @AfterEach
    void close() {
        service.close();
    }

    private Map<String, Object> run(ArchiveOperation operation, Object... keyValues) {
        Map<String, Object> parameters = new HashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            parameters.put((String) keyValues[i], keyValues[i + 1]);
        }
        return ArchiveAction.execute(service, operation, parameters, null);
    }

    private static List<Object> names(Object entries) {
        return ((List<?>) entries)
                .stream()
                        .map(e -> ((Map<?, ?>) e).get("name"))
                        .map(Object.class::cast)
                        .toList();
    }

    @Test
    void createTakesAMapOfPathsToBytesStreamsAndFileValues() {
        Map<String, Object> files = new LinkedHashMap<>();
        files.put("a.txt", text("bytes"));
        files.put("dir/b.txt", new ByteArrayInputStream(text("stream")));
        files.put("c.txt", Variables.fileValue("ignored").file(text("file")).create());

        Map<String, Object> outputs =
                run(ArchiveOperation.CREATE, "format", "zip", "files", files, "fileName", "out.zip");

        FileValue archive = (FileValue) outputs.get("archive");
        assertThat(archive.getFilename()).isEqualTo("out.zip");
        assertThat(outputs).containsEntry("entryCount", 3).containsKey("size");
        Map<String, Object> listed = run(ArchiveOperation.LIST, "archive", archive);
        assertThat(names(listed.get("entries"))).containsExactly("a.txt", "dir/b.txt", "c.txt");
        assertThat(listed)
                .containsEntry("format", "ZIP")
                .containsEntry("totalSize", 15L)
                .doesNotContainKey("files");
    }

    @Test
    void createTakesAListOfFileValuesNamedByTheirFileName() {
        List<FileValue> files = List.of(
                Variables.fileValue("one.txt").file(text("1")).create(),
                Variables.fileValue("two.txt").file(text("2")).create());

        Map<String, Object> outputs = run(ArchiveOperation.CREATE, "format", "TGZ", "files", files);

        FileValue archive = (FileValue) outputs.get("archive");
        assertThat(archive.getFilename()).isEqualTo("archive.tar.gz");
        Map<String, Object> extracted = run(ArchiveOperation.EXTRACT, "archive", archive);
        assertThat(((List<?>) extracted.get("files"))
                        .stream().map(f -> ((FileValue) f).getFilename()).toList())
                .containsExactly("one.txt", "two.txt");
        assertThat(extracted).doesNotContainKey("fileVariables");
    }

    @Test
    void gzipNamesTheArchiveAfterTheFileAndExtractingAStreamWithoutNameFallsBackToData() {
        Map<String, Object> outputs =
                run(ArchiveOperation.CREATE, "format", "gzip", "files", Map.of("logs/app.log", text("log")));
        FileValue gz = (FileValue) outputs.get("archive");
        assertThat(gz.getFilename()).isEqualTo("app.log.gz");
        assertThat(gz.getMimeType()).isEqualTo("application/gzip");

        byte[] unnamed = Fixtures.gzip(null, text("x"));
        assertThat(names(run(ArchiveOperation.LIST, "archive", new ByteArrayInputStream(unnamed))
                        .get("entries")))
                .containsExactly("data");
        FileValue named = Variables.fileValue("export.csv.gz").file(unnamed).create();
        assertThat(names(run(ArchiveOperation.LIST, "archive", named).get("entries")))
                .containsExactly("export.csv");
    }

    @Test
    void invalidParametersFailNamingTheParameter() {
        byte[] zip = Fixtures.zip("a.txt", text("a"));
        assertThatThrownBy(() -> run(ArchiveOperation.LIST, "archive", zip, "password", "secret-value"))
                .isInstanceOf(ArchiveConnectorException.class)
                .hasMessage("Unknown parameter 'password' for the archive-list connector; known: [archive,"
                        + " archiveVariable, format, entriesVariable]")
                .hasMessageNotContaining("secret-value");
        assertThatThrownBy(() -> run(ArchiveOperation.CREATE, "files", Map.of("a", text("a"))))
                .hasMessage("Parameter 'format' is required");
        assertThatThrownBy(() -> run(ArchiveOperation.CREATE, "format", "rar", "files", Map.of("a", text("a"))))
                .hasMessage("Unknown archive format; known: [ZIP, TAR, TAR_GZ, GZIP]");
        assertThatThrownBy(() -> run(ArchiveOperation.CREATE, "format", "zip"))
                .hasMessage("Exactly one of 'files' and 'fileVariables' is required");
        assertThatThrownBy(() -> run(
                        ArchiveOperation.CREATE,
                        "format",
                        "zip",
                        "files",
                        Map.of("a", text("a")),
                        "fileVariables",
                        "x"))
                .hasMessage("Exactly one of 'files' and 'fileVariables' is required");
        assertThatThrownBy(() -> run(
                        ArchiveOperation.CREATE,
                        "format",
                        "zip",
                        "files",
                        Map.of("a", text("a")),
                        "fileName",
                        "../x.zip"))
                .hasMessage("Parameter 'fileName' must be a file name without a path");
        assertThatThrownBy(() -> run(ArchiveOperation.CREATE, "format", "zip", "files", List.of(text("no name"))))
                .hasMessageStartingWith("Parameter 'files' as a list must hold file values");
        assertThatThrownBy(() -> run(ArchiveOperation.CREATE, "format", "zip", "files", "a.txt"))
                .hasMessage("Parameter 'files' must be a map of entry path to content or a list of file values, got"
                        + " java.lang.String");
        assertThatThrownBy(() -> run(ArchiveOperation.CREATE, "format", "zip", "files", Map.of("a", 42)))
                .hasMessage("File 1 has the unsupported type java.lang.Integer: pass a file variable or a byte array");
        assertThatThrownBy(() -> run(ArchiveOperation.CREATE, "format", "zip", "fileVariables", "a, b"))
                .hasMessage("Parameter 'fileVariables' needs a process activity to read or store variables");
        assertThatThrownBy(() -> run(ArchiveOperation.EXTRACT, "archive", zip, "variablePrefix", "1bad"))
                .hasMessage("Parameter 'variablePrefix' must be a variable name ([A-Za-z_][A-Za-z0-9_]*, at most 200"
                        + " characters)");
        assertThatThrownBy(() -> run(ArchiveOperation.EXTRACT, "archive", zip, "variablePrefix", "doc"))
                .hasMessage("Parameter 'variablePrefix' needs a process activity to read or store variables");
        assertThatThrownBy(() -> run(ArchiveOperation.EXTRACT))
                .hasMessage("Exactly one of 'archive' and 'archiveVariable' is required");
        assertThatThrownBy(() -> run(ArchiveOperation.EXTRACT, "archive", 17))
                .hasMessage("Parameter 'archive' has the unsupported type java.lang.Integer: pass a file variable or a"
                        + " byte array");
        assertThatThrownBy(() -> run(ArchiveOperation.LIST, "archive", zip, "format", " "))
                .hasMessage("Parameter 'format' must not be blank");
    }

    @Test
    void inputsOverTheLimitsAreNotReadFurther() {
        try (ArchiveService small = new ArchiveService(new ArchiveSettings(100, 2, 10, 15, 100, 30_000, 4))) {
            assertThatThrownBy(() -> ArchiveAction.execute(
                            small,
                            ArchiveOperation.LIST,
                            Map.of("archive", new ByteArrayInputStream(new byte[101])),
                            null))
                    .hasMessage("Parameter 'archive' is larger than the limit of 100 bytes (max-archive-size)");
            assertThatThrownBy(() -> ArchiveAction.execute(
                            small,
                            ArchiveOperation.CREATE,
                            Map.of("format", "zip", "files", Map.of("a", new byte[11])),
                            null))
                    .hasMessage("File 1 is larger than the limit of 10 bytes (max-entry-size)");
            Map<String, Object> three = new LinkedHashMap<>();
            three.put("a", new byte[1]);
            three.put("b", new byte[1]);
            three.put("c", new byte[1]);
            assertThatThrownBy(() -> ArchiveAction.execute(
                            small, ArchiveOperation.CREATE, Map.of("format", "zip", "files", three), null))
                    .hasMessage("Creating an archive of 3 files is more than the limit of 2 (max-entries)");
            Map<String, Object> sixteen = new LinkedHashMap<>();
            sixteen.put("a", new byte[8]);
            sixteen.put("b", new byte[8]);
            assertThatThrownBy(() -> ArchiveAction.execute(
                            small, ArchiveOperation.CREATE, Map.of("format", "zip", "files", sixteen), null))
                    .hasMessage("The files total more than 15 bytes (max-total-size)");
        }
    }
}
