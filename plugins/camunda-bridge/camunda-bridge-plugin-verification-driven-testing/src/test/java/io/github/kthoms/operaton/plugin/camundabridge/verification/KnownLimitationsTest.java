/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.camundabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * What bpmn-driven-testing 1.6.0 needs that the bridge does not provide, pinned as expected failures (never a disabled
 * test): when one of them starts to work the test fails and the {@code except} line of the verified-extensions list
 * goes with it.
 */
class KnownLimitationsTest {

    /**
     * {@code ExternalTaskClientHandler} (generated only when {@code camunda-external-task-client} is on the project
     * classpath) imports {@code org.camunda.spin.plugin.variable.SpinValues} and {@code JsonValue}. The bridge ships no
     * Spin plugin types (converting Camunda 7 Spin values to Operaton's would be a mapping of its own), and the module
     * excludes the client, so the handler is not generated and the generated sources hold no reference to Spin.
     */
    @Test
    void theExternalTaskClientHandlerIsNotSupportedBecauseSpinPluginTypesAreNotBridged() throws Exception {
        assertThatThrownBy(() -> Class.forName("org.camunda.spin.plugin.variable.SpinValues"))
                .isExactlyInstanceOf(ClassNotFoundException.class)
                .hasMessage("org.camunda.spin.plugin.variable.SpinValues");

        try (Stream<Path> generated = Files.walk(Path.of("target", "bpmndt"))) {
            assertThat(generated.map(path -> path.getFileName().toString()))
                    .contains("TC_shipped.java", "TC_failed.java")
                    .doesNotContain("ExternalTaskClientHandler.java");
        }
    }
}
