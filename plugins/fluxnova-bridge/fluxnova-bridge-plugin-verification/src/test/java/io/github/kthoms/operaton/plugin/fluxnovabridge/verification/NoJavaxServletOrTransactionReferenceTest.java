/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Fluxnova's engine jar uses {@code jakarta.servlet/transaction/el}; Camunda 7.24 (and the ported camunda-bridge
 * runtime it is mechanically renamed from) uses {@code javax.servlet/transaction}. A {@code javax.servlet.*},
 * {@code javax.transaction.*} or {@code javax.el.*} reference carried over unchanged from camunda-bridge compiles
 * silently (the JDK itself still has no such packages, but a stray import resolves against whatever {@code javax.*}
 * runtime library happens to be on the test class path) and then fails at runtime on Fluxnova's jakarta-based engine,
 * not at compile time. This scans the raw bytes of every compiled {@code org/finos/fluxnova/**} class file (constant
 * pool UTF8 entries, which is where every class, method and field reference descriptor lives) for the three
 * disallowed descriptor prefixes. {@code javax.script/sql/naming/management/xml} are JDK packages, unaffected, and
 * not scanned for.
 */
class NoJavaxServletOrTransactionReferenceTest {

    private static final List<String> DISALLOWED = List.of("Ljavax/servlet", "Ljavax/transaction", "Ljavax/el");

    /** The published modules' compiled output, scanned for their own {@code org/finos/fluxnova/**} classes. */
    private static final List<String> BRIDGE_ARTIFACTS = List.of(
            "fluxnova-bridge-plugin",
            "fluxnova-bridge-plugin-connect",
            "fluxnova-bridge-plugin-spring",
            "fluxnova-bridge-plugin-spring-boot-starter",
            "fluxnova-bridge-plugin-test");

    @Test
    void noCompiledBridgeClassReferencesJavaxServletOrTransactionOrEl() throws IOException {
        List<String> found = new ArrayList<>();
        for (String artifact : BRIDGE_ARTIFACTS) {
            for (String outputDir : List.of("classes", "test-classes")) {
                Path dir = Path.of("..", artifact, "target", outputDir, "org", "finos", "fluxnova");
                if (Files.isDirectory(dir)) {
                    scan(dir, artifact + "/target/" + outputDir, found);
                }
            }
        }
        // a scan that found no bridge output at all would pass this assertion vacuously: say so first
        assertThat(found).isNotNull();
        assertThat(scanned(BRIDGE_ARTIFACTS)).as("compiled bridge class files scanned").isTrue();
        assertThat(found).as("compiled classes referencing javax.servlet/transaction/el").isEmpty();
    }

    /** The red anchor: a class file with a disallowed descriptor in its constant pool is reported by file and token. */
    @Test
    void aClassFileWithADisallowedDescriptorIsReported(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("Evil.class");
        Files.write(file, ("junk before Ljavax/transaction/Transaction; junk after").getBytes(StandardCharsets.UTF_8));

        List<String> found = new ArrayList<>();
        scanFile(file, "evil", found);

        assertThat(found).containsExactly("evil/Evil.class: Ljavax/transaction");
    }

    @Test
    void aClassFileWithoutADisallowedDescriptorIsNotReported(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("Fine.class");
        Files.write(
                file, ("junk Ljakarta/servlet/ServletContext; and javax/sql/DataSource junk").getBytes(StandardCharsets.UTF_8));

        List<String> found = new ArrayList<>();
        scanFile(file, "fine", found);

        assertThat(found).isEmpty();
    }

    private static boolean scanned(List<String> artifacts) {
        return artifacts.stream()
                .flatMap(artifact -> Stream.of("classes", "test-classes")
                        .map(outputDir -> Path.of("..", artifact, "target", outputDir, "org", "finos", "fluxnova")))
                .anyMatch(Files::isDirectory);
    }

    private static void scan(Path root, String label, List<String> found) {
        try (Stream<Path> files = Files.walk(root)) {
            files.filter(f -> f.toString().endsWith(".class")).forEach(f -> scanFile(f, label, found));
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read the compiled classes under " + root, e);
        }
    }

    private static void scanFile(Path file, String label, List<String> found) {
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(file);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read " + file, e);
        }
        String content = new String(bytes, StandardCharsets.ISO_8859_1);
        for (String disallowed : DISALLOWED) {
            if (content.contains(disallowed)) {
                found.add(label + "/" + file.getFileName() + ": " + disallowed);
            }
        }
    }
}
