/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.camundabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.camunda.community.bpmndt.Generator;
import org.camunda.community.bpmndt.GeneratorContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The generator the Maven plugin runs ({@code bpmn-driven-testing-maven-plugin:1.6.0}, goal {@code generator}; the
 * plugin
 * has no {@code failOnError} parameter) fails loudly on a BPMN file it cannot read: a build with a malformed
 * {@code broken.bpmn} next to {@code order.bpmn} stops at the generator. Run here through the {@link Generator} class
 * the plugin calls, on a copy of each fixture, so the module's own build stays green. The mojo ({@code GeneratorMojo}
 * of 1.6.0, bytecode: {@code execute()} wraps a {@code RuntimeException} of {@code Generator#generate} in
 * {@code MojoFailureException("Unexpected error occurred", e)}) turns that exception into the failed build observed
 * with a {@code broken.bpmn} in {@code src/main/resources}: "Failed to execute goal
 * org.camunda.community:bpmn-driven-testing-maven-plugin:1.6.0:generator ... Unexpected error occurred: BPMN model
 * could not be parsed: SAXException ...".
 */
class GeneratorFailsLoudlyTest {

    private static final String BROKEN = "<?xml version=\"1.0\"?>\n"
            + "<bpmn:definitions xmlns:bpmn=\"http://www.omg.org/spec/BPMN/20100524/MODEL\">"
            + "<bpmn:process id=\"broken\"><bpmn:startEvent id=\"s\"></bpmn:definitions>\n";

    @Test
    void aMalformedBpmnFileFailsTheGenerator(@TempDir Path dir) throws IOException {
        Path resources = Files.createDirectories(dir.resolve("src/main/resources"));
        Files.writeString(resources.resolve("broken.bpmn"), BROKEN);

        assertThatThrownBy(() -> generate(dir, resources))
                .isExactlyInstanceOf(RuntimeException.class)
                .hasMessage("BPMN model could not be parsed")
                .hasCauseExactlyInstanceOf(org.camunda.bpm.model.xml.ModelParseException.class)
                .cause()
                .hasMessage("SAXException while parsing input stream");
        try (Stream<Path> generated = Files.walk(dir.resolve("target"))) {
            assertThat(generated.filter(Files::isRegularFile))
                    .as("no test case is written")
                    .isEmpty();
        }
    }

    @Test
    void theFixtureOfTheBuildGeneratesItsTwoTestCases(@TempDir Path dir) throws IOException {
        Path resources = Files.createDirectories(dir.resolve("src/main/resources"));
        Files.copy(Path.of("src", "main", "resources", "order.bpmn"), resources.resolve("order.bpmn"));

        generate(dir, resources);

        try (Stream<Path> generated = Files.walk(dir.resolve("target"))) {
            assertThat(generated.map(path -> path.getFileName().toString()))
                    .contains("TC_shipped.java", "TC_failed.java");
        }
    }

    private static void generate(Path dir, Path resources) throws IOException {
        Path testSources = Files.createDirectories(dir.resolve("target").resolve("bpmndt"));
        GeneratorContext context = new GeneratorContext();
        context.setBasePath(dir);
        context.setMainResourcePath(resources);
        context.setTestSourcePath(testSources);
        context.setPackageName("fixture");
        context.setProcessEnginePluginNames(List.of());
        context.setSpringEnabled(false);
        context.setExternalTaskClientUsed(false);
        new Generator().generate(context);
    }
}
