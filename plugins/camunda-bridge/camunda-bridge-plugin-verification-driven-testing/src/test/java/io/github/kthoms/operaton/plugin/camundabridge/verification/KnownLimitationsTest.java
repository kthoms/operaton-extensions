/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.camundabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import org.camunda.community.bpmndt.Generator;
import org.camunda.community.bpmndt.GeneratorContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * What bpmn-driven-testing 1.6.0 needs that the bridge does not provide, pinned as an expected failure (never a
 * disabled test): when it starts to work this test fails and the {@code except} line of the verified-extensions list
 * goes with it.
 */
class KnownLimitationsTest {

    /**
     * {@code ExternalTaskClientHandler}, which the generator writes when {@code camunda-external-task-client} is on the
     * project's class path, imports {@code org.camunda.spin.plugin.variable.SpinValues} and {@code JsonValue}. The
     * bridge ships no Spin plugin types (converting Camunda 7 Spin values to Operaton's would be a mapping of its own),
     * and this module has no foreign engine, so the generated handler does not compile: the compiler reports the
     * Spin imports and nothing else.
     */
    @Test
    void theGeneratedExternalTaskClientHandlerDoesNotCompileWithoutSpinPluginTypes(@TempDir Path dir)
            throws IOException {
        Path sources = Files.createDirectories(dir.resolve("sources"));
        Files.createDirectories(dir.resolve("resources"));
        Files.copy(
                Path.of("src", "main", "resources", "order.bpmn"),
                dir.resolve("resources").resolve("order.bpmn"));
        GeneratorContext context = new GeneratorContext();
        context.setBasePath(dir);
        context.setMainResourcePath(dir.resolve("resources"));
        context.setTestSourcePath(sources);
        context.setPackageName("fixture");
        context.setProcessEnginePluginNames(List.of());
        context.setSpringEnabled(false);
        context.setExternalTaskClientUsed(true);
        new Generator().generate(context);
        Path handler = sources.resolve("org/camunda/community/bpmndt/api/ExternalTaskClientHandler.java");
        assertThat(handler).as("written because the client is used").exists();

        Path clientJar = Path.of("target", "external-task-client", "camunda-external-task-client-7.24.0.jar");
        assertThat(clientJar).as("copied by the build").exists();
        List<String> errors = compile(handler, dir.resolve("classes"), clientJar);

        assertThat(errors)
                .as("the only compile errors are the missing Spin types")
                .containsExactlyInAnyOrder(
                        "package org.camunda.spin.impl.json.jackson does not exist",
                        "package org.camunda.spin.plugin.variable does not exist",
                        "package org.camunda.spin.plugin.variable.value does not exist",
                        "cannot find symbol\n  symbol:   class JacksonJsonNode\n  location: class"
                                + " org.camunda.community.bpmndt.api.ExternalTaskClientHandler.TaskAdapter",
                        "cannot find symbol\n  symbol:   class JacksonJsonNode\n  location: class"
                                + " org.camunda.community.bpmndt.api.ExternalTaskClientHandler.TaskAdapter",
                        "cannot find symbol\n  symbol:   variable SpinValues\n  location: class"
                                + " org.camunda.community.bpmndt.api.ExternalTaskClientHandler.TaskServiceAdapter");
    }

    /** The module's own build generates no handler: no client in its dependencies. */
    @Test
    void theModulesOwnGeneratedSourcesHoldNoExternalTaskClientHandler() throws IOException {
        try (Stream<Path> generated = Files.walk(Path.of("target", "bpmndt"))) {
            assertThat(generated.map(path -> path.getFileName().toString()))
                    .contains("TC_shipped.java", "TC_failed.java")
                    .doesNotContain("ExternalTaskClientHandler.java");
        }
    }

    private static List<String> compile(Path source, Path out, Path clientJar) throws IOException {
        Files.createDirectories(out);
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        // javac's messages follow the JVM's default locale
        Locale previous = Locale.getDefault();
        Locale.setDefault(Locale.ENGLISH);
        try (StandardJavaFileManager files = compiler.getStandardFileManager(diagnostics, Locale.ENGLISH, null)) {
            String classpath = System.getProperty("java.class.path") + File.pathSeparator + clientJar.toAbsolutePath();
            Boolean ok = compiler.getTask(
                            null,
                            files,
                            diagnostics,
                            List.of("-proc:none", "-classpath", classpath, "-d", out.toString()),
                            null,
                            files.getJavaFileObjects(source))
                    .call();
            assertThat(ok).as("compilation succeeded").isFalse();
        } finally {
            Locale.setDefault(previous);
        }
        return diagnostics.getDiagnostics().stream()
                .filter(diagnostic -> diagnostic.getKind() == Diagnostic.Kind.ERROR)
                .map(diagnostic -> diagnostic.getMessage(Locale.ENGLISH))
                .toList();
    }
}
