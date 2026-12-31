/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive;

import static io.github.kthoms.operaton.connector.archive.Fixtures.text;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.operaton.bpm.engine.variable.value.ObjectValue;

/** The delegates {@code archiveCreate}, {@code archiveList} and {@code archiveExtract} in a deployed process. */
class ArchiveDelegateProcessTest {

    static final ArchivePlugin PLUGIN = new ArchivePlugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    RuntimeService runtimeService;

    @AfterAll
    static void close() {
        PLUGIN.close();
    }

    private static Map<String, Object> documents() {
        return Variables.createVariables()
                .putValue(
                        "invoice",
                        Variables.fileValue("invoice.pdf")
                                .file(text("%PDF invoice"))
                                .create())
                .putValue(
                        "terms",
                        Variables.fileValue("terms.txt").file(text("Terms")).create());
    }

    @Test
    @Deployment(resources = "bpmn/delegates.bpmn")
    void theDelegatesCreateListAndExtractATar() {
        String id = runtimeService
                .startProcessInstanceByKey("delegates", documents())
                .getId();

        FileValue bundle = runtimeService.getVariableTyped(id, "bundle");
        assertThat(bundle.getFilename()).isEqualTo("archive.tar");
        assertThat(bundle.getMimeType()).isEqualTo("application/x-tar");
        assertThat(runtimeService.getVariable(id, "createdEntries")).isEqualTo(2);

        ObjectValue listing = runtimeService.getVariableTyped(id, "listing");
        assertThat(listing.getSerializationDataFormat()).isEqualTo("application/json");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> entries = (List<Map<String, Object>>) listing.getValue();
        assertThat(entries).extracting(e -> e.get("name")).containsExactly("invoice.pdf", "terms.txt");
        assertThat(runtimeService.getVariable(id, "listedFiles")).isEqualTo(2);

        ObjectValue partNames = runtimeService.getVariableTyped(id, "partNames");
        assertThat(partNames.getSerializationDataFormat()).isEqualTo("application/json");
        assertThat(List.copyOf((List<?>) partNames.getValue()))
                .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.list(Object.class))
                .containsExactly("part1", "part2");
        assertThat(runtimeService.getVariable(id, "extractedTotal")).isEqualTo(17L);
        FileValue part1 = runtimeService.getVariableTyped(id, "part1");
        assertThat(part1.getFilename()).isEqualTo("invoice.pdf");
        assertThat(part1.getValue()).hasBinaryContent(text("%PDF invoice"));
        FileValue part2 = runtimeService.getVariableTyped(id, "part2");
        assertThat(part2.getValue()).hasBinaryContent(text("Terms"));
    }

    @Test
    @Deployment(resources = "bpmn/delegate-extract-no-prefix.bpmn")
    void theExtractDelegateNeedsAVariablePrefix() {
        Map<String, Object> variables = Variables.createVariables()
                .putValue(
                        "upload",
                        Variables.fileValue("a.zip")
                                .file(Fixtures.zip("a.txt", text("a")))
                                .create());

        assertThatThrownBy(() -> runtimeService.startProcessInstanceByKey("delegateExtractNoPrefix", variables))
                .hasMessageContaining("The archiveExtract delegate needs the input parameter 'variablePrefix'");
        assertThat(runtimeService.createProcessInstanceQuery().count()).isZero();
    }

    @Test
    @Deployment(resources = "bpmn/delegate-extract-plain.bpmn")
    void aLocalVariableNamedLikeACredentialIsRefusedWithoutItsValue() {
        Map<String, Object> variables = Variables.createVariables()
                .putValue(
                        "upload",
                        Variables.fileValue("a.zip")
                                .file(Fixtures.zip("a.txt", text("a")))
                                .create());

        assertThatThrownBy(() -> runtimeService.startProcessInstanceByKey("delegateExtractPlain", variables))
                .hasMessageContaining(
                        "The archive-extract delegate refuses the local variable 'token': credentials and endpoints are"
                                + " configuration");
    }
}
