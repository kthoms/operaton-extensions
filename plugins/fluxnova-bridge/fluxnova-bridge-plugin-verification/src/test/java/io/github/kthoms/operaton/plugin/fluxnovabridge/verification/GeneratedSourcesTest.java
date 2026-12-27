/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Drift check: regenerating the Fluxnova 7 engine API with {@code generate.sh} (the generator of this build, the pinned
 * inputs fluxnova-engine 3.1.1 and operaton-engine 2.0.0 copied by the {@code generator-input} execution, whatever
 * {@code operaton.version} the build runs with) gives exactly the committed generated tree and reports.
 */
class GeneratedSourcesTest {

    private static final Path EXTENSION = Path.of("..").toAbsolutePath().normalize();
    private static final Path CORE = EXTENSION.resolve("fluxnova-bridge-plugin");
    private static final Path REGEN = Path.of("target", "regen").toAbsolutePath();
    private static final List<String> REPORTS = List.of(
            "bridge-name-map.txt",
            "foreign-public-types.txt",
            "bridge-skeleton-closure.txt",
            "bridge-ignored-references.txt");

    @Test
    void generatedSourcesAreUpToDate() throws IOException, InterruptedException {
        deleteRecursively(REGEN);
        Path out = REGEN.resolve("gen").resolve("generated");
        Path skeletons = REGEN.resolve("skeletons");
        Path meta = REGEN.resolve("meta");
        String classPath = System.getProperty("surefire.test.class.path");
        assertThat(classPath).as("surefire.test.class.path").isNotBlank();

        ProcessBuilder builder = new ProcessBuilder(
                        "bash", EXTENSION.resolve("generate.sh").toString())
                .redirectErrorStream(true)
                .redirectOutput(REGEN.resolveSibling("regen.log").toFile());
        Files.createDirectories(REGEN);
        Map<String, String> env = builder.environment();
        env.put("GEN_CLASSPATH", classPath);
        env.put(
                "GEN_JAVA",
                Path.of(System.getProperty("java.home"), "bin", "java").toString());
        env.put(
                "GEN_INPUT",
                Path.of("target", "generator-input").toAbsolutePath().toString());
        env.put("GEN_OUT", out.toString());
        env.put("GEN_SKELETON_OUT", skeletons.toString());
        env.put("GEN_META_OUT", meta.toString());
        Process process = builder.start();
        assertThat(process.waitFor(10, TimeUnit.MINUTES))
                .as("generate.sh finished")
                .isTrue();
        String log = Files.readString(REGEN.resolveSibling("regen.log"), StandardCharsets.UTF_8);
        assertThat(process.exitValue())
                .as("generate.sh exit code, output:%n%s", log)
                .isZero();
        // a generator that wrote nothing would pass the comparison only against an emptied committed tree: say so first
        assertThat(relativeFiles(out)).as("files generate.sh wrote to %s", out).isNotEmpty();
        for (String report : REPORTS) {
            assertThat(meta.resolve(report)).as("report %s", report).isNotEmptyFile();
        }

        List<String> drift = new ArrayList<>();
        compareTrees(out, CORE.resolve("src/main/generated"), drift);
        for (String report : REPORTS) {
            compareFile(meta.resolve(report), EXTENSION.resolve(report), report, drift);
        }
        // skeletons are written once and then edited: each one must exist, its content is the developer's
        for (String skeleton : relativeFiles(skeletons)) {
            if (!Files.exists(CORE.resolve("src/main/java").resolve(skeleton))) {
                drift.add("missing skeleton src/main/java/" + skeleton);
            }
        }
        assertThat(drift)
                .as("run plugins/fluxnova-bridge/generate.sh and commit the result")
                .isEmpty();
    }

    private static void compareTrees(Path regenerated, Path committed, List<String> drift) throws IOException {
        TreeSet<String> all = new TreeSet<>(relativeFiles(regenerated));
        all.addAll(relativeFiles(committed));
        for (String file : all) {
            compareFile(regenerated.resolve(file), committed.resolve(file), "src/main/generated/" + file, drift);
        }
    }

    private static void compareFile(Path regenerated, Path committed, String name, List<String> drift)
            throws IOException {
        if (!Files.exists(regenerated)) {
            drift.add("not generated any more: " + name);
        } else if (!Files.exists(committed)) {
            drift.add("generated but not committed: " + name);
        } else if (Files.mismatch(regenerated, committed) != -1) {
            drift.add("differs: " + name);
        }
    }

    private static List<String> relativeFiles(Path root) throws IOException {
        if (!Files.isDirectory(root)) {
            throw new IllegalStateException("not a directory: " + root);
        }
        try (Stream<Path> files = Files.walk(root)) {
            return files.filter(Files::isRegularFile)
                    .map(f -> root.relativize(f).toString().replace('\\', '/'))
                    .sorted()
                    .toList();
        }
    }

    private static void deleteRecursively(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> files = Files.walk(root)) {
            for (Path f : files.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(f);
            }
        }
    }
}
