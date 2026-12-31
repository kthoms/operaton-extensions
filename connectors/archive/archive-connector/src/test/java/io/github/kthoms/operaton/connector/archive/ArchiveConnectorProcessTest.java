/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive;

import static io.github.kthoms.operaton.connector.archive.Fixtures.text;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.operaton.bpm.engine.variable.value.ObjectValue;

/** The three connectors in deployed processes on an embedded engine: create, list and extract with file variables. */
class ArchiveConnectorProcessTest {

    static final ArchivePlugin PLUGIN = new ArchivePlugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    ProcessEngine processEngine;
    RuntimeService runtimeService;

    @AfterAll
    static void close() {
        PLUGIN.close();
    }

    @Test
    @Deployment(resources = "bpmn/round-trip.bpmn")
    void extractedFileVariablesOverwriteVariablesOfTheSameName() {
        String id = runtimeService
                .startProcessInstanceByKey(
                        "roundTrip",
                        Variables.createVariables()
                                .putValue("doc1", "an earlier value")
                                .putValue("doc2", 42)
                                .putValue(
                                        "invoice",
                                        Variables.fileValue("invoice-4711.pdf")
                                                .file(text("%PDF-1.7 invoice"))
                                                .create())
                                .putValue(
                                        "terms",
                                        Variables.fileValue("terms.txt")
                                                .file(text("Terms and conditions"))
                                                .create()))
                .getId();

        FileValue doc1 = runtimeService.getVariableTyped(id, "doc1");
        FileValue doc2 = runtimeService.getVariableTyped(id, "doc2");
        assertThat(doc1.getFilename()).isEqualTo("invoice-4711.pdf");
        assertThat(doc2.getFilename()).isEqualTo("terms.txt");
    }

    @Test
    @Deployment(resources = "bpmn/round-trip.bpmn")
    void filesBecomeAZipThatIsListedAndExtractedIntoFileVariables() {
        String id = runtimeService
                .startProcessInstanceByKey(
                        "roundTrip",
                        Variables.createVariables()
                                .putValue(
                                        "invoice",
                                        Variables.fileValue("invoice-4711.pdf")
                                                .file(text("%PDF-1.7 invoice"))
                                                .mimeType("application/pdf")
                                                .create())
                                .putValue(
                                        "terms",
                                        Variables.fileValue("terms.txt")
                                                .file(text("Terms and conditions"))
                                                .create()))
                .getId();

        FileValue bundle = runtimeService.getVariableTyped(id, "bundle");
        assertThat(bundle.getFilename()).isEqualTo("archive.zip");
        assertThat(bundle.getMimeType()).isEqualTo("application/zip");
        assertThat(runtimeService.getVariable(id, "createdEntries")).isEqualTo(2);
        assertThat((Long) runtimeService.getVariable(id, "createdSize")).isPositive();

        assertThat(runtimeService.getVariable(id, "listedFormat")).isEqualTo("ZIP");
        assertThat(runtimeService.getVariable(id, "listedEntries")).isEqualTo(2);
        assertThat(runtimeService.getVariable(id, "listedTotal")).isEqualTo(36L);
        ObjectValue listed = runtimeService.getVariableTyped(id, "bundleEntries");
        assertThat(listed.getSerializationDataFormat()).isEqualTo("application/json");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> entries = (List<Map<String, Object>>) listed.getValue();
        assertThat(entries).extracting(e -> e.get("name")).containsExactly("invoice-4711.pdf", "terms.txt");
        assertThat(entries).extracting(e -> e.get("directory")).containsExactly(false, false);
        assertThat(entries)
                .allSatisfy(e -> assertThat(e).containsKey("lastModified").doesNotContainKey("variable"));

        assertThat(runtimeService.getVariable(id, "extractedFiles")).isEqualTo(2);
        FileValue doc1 = runtimeService.getVariableTyped(id, "doc1");
        FileValue doc2 = runtimeService.getVariableTyped(id, "doc2");
        assertThat(doc1.getFilename()).isEqualTo("invoice-4711.pdf");
        assertThat(doc1.getMimeType()).isEqualTo("application/pdf");
        assertThat(doc1.getValue()).hasBinaryContent(text("%PDF-1.7 invoice"));
        assertThat(doc2.getFilename()).isEqualTo("terms.txt");
        assertThat(doc2.getMimeType()).isEqualTo("text/plain");
        assertThat(doc2.getValue()).hasBinaryContent(text("Terms and conditions"));
        FileValue first = runtimeService.getVariableTyped(id, "firstFile");
        assertThat(first.getFilename()).isEqualTo("invoice-4711.pdf");

        ObjectValue extracted = runtimeService.getVariableTyped(id, "extractedEntries");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> extractedEntries = (List<Map<String, Object>>) extracted.getValue();
        assertThat(extractedEntries).extracting(e -> e.get("variable")).containsExactly("doc1", "doc2");
        assertThat(extractedEntries)
                .extracting(e -> ((Number) e.get("size")).longValue())
                .containsExactly(16L, 20L);
    }

    @Test
    @Deployment(resources = "bpmn/create-tar-gz-map.bpmn")
    void aMapOfEntryPathsToFileVariablesBecomesANamedTarGz() throws Exception {
        String id = runtimeService
                .startProcessInstanceByKey(
                        "createTarGzMap",
                        Variables.createVariables()
                                .putValue(
                                        "summary",
                                        Variables.fileValue("ignored-name.txt")
                                                .file(text("Summary"))
                                                .create())
                                .putValue("data", text("a;b\n1;2\n")))
                .getId();

        FileValue report = (FileValue) processEngine
                .getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(id)
                .variableName("report")
                .singleResult()
                .getTypedValue();
        assertThat(report.getFilename()).isEqualTo("report.tar.gz");
        assertThat(report.getMimeType()).isEqualTo("application/gzip");
        var listing = PLUGIN.getService().extract(report.getValue().readAllBytes(), null, "data");
        assertThat(listing.format().name()).isEqualTo("TAR_GZ");
        // an operaton:map does not keep the order of its entries: the archive follows the map's iteration order
        Map<String, byte[]> contents = new java.util.HashMap<>();
        listing.files().forEach(f -> contents.put(f.entry().name(), f.content()));
        assertThat(contents).containsOnlyKeys("report/summary.txt", "report/data.csv");
        assertThat(contents.get("report/summary.txt")).isEqualTo(text("Summary"));
        assertThat(contents.get("report/data.csv")).isEqualTo(text("a;b\n1;2\n"));
    }
}
