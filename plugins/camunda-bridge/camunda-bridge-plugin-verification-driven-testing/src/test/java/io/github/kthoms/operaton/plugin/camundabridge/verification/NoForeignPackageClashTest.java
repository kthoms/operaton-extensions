/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.camundabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Split packages: the bridge jars declare the Camunda engine, Spring Boot starter and JUnit 5 packages. No other jar
 * on the class path may hold a class under them, or two jars would share a package and the first one on the class
 * path would win silently. The foreign standalone libraries own {@code org/camunda/bpm/model/},
 * {@code org/camunda/connect/}, {@code org/camunda/spin/} and {@code org/camunda/commons/}, and {@code
 * org.camunda.feel}
 * comes from the Operaton engine: all legal, and not listed here. Two released libraries legally hold a package under a
 * mirrored one, listed in {@link #OWNERS}.
 *
 * <p>Copied into every verification module, because only there are the extension jars on the class path.
 */
class NoForeignPackageClashTest {

    /** The packages the bridge declares. */
    private static final List<String> MIRRORED =
            List.of("org/camunda/bpm/engine/", "org/camunda/bpm/spring/boot/", "org/camunda/bpm/engine/test/junit5/");

    /** The published modules of the bridge: the only jars and reactor class folders that may hold mirrored packages. */
    private static final List<String> BRIDGE_ARTIFACTS = List.of(
            "camunda-bridge-plugin",
            "camunda-bridge-plugin-connect",
            "camunda-bridge-plugin-spring",
            "camunda-bridge-plugin-spring-boot-starter",
            "camunda-bridge-plugin-test");

    /**
     * The released libraries that legally own a package below a mirrored one, as {jar file name prefix, entry prefix}:
     * camunda-commons-typed-values is the standalone typed-values library and holds
     * {@code org/camunda/bpm/engine/variable/} (the bridge converts at that boundary and declares no class there);
     * camunda-bpm-assert holds {@code org/camunda/bpm/engine/test/assertions/} and is the test library under test in
     * the verification modules. Each entry covers its package only, never the jar as a whole.
     *
     * <p>Only in this module: bpmn-driven-testing declares one class in the engine's package,
     * {@code org.camunda.bpm.engine.impl.bpmn.behavior.CallActivityTestBehavior} (its own call activity test behavior,
     * a subclass of the engine's call activity behavior): in {@code bpmn-driven-testing-impl} (class and source) and,
     * because the Maven plugin copies the API sources into the test sources, in this module's own {@code test-classes}.
     * The bridge declares no class of that name; the entries cover that one class only.
     */
    private static final List<String[]> OWNERS = List.of(
            new String[] {"camunda-commons-typed-values-", "org/camunda/bpm/engine/variable/"},
            new String[] {"camunda-bpm-assert-", "org/camunda/bpm/engine/test/assertions/"},
            new String[] {
                "bpmn-driven-testing-impl-", "org/camunda/bpm/engine/impl/bpmn/behavior/CallActivityTestBehavior."
            },
            new String[] {"test-classes", "org/camunda/bpm/engine/impl/bpmn/behavior/CallActivityTestBehavior."});

    @Test
    void noJarButTheBridgeAndTheStandaloneLibrariesOwnMirroredPackages() {
        List<Path> classpath = Stream.of(System.getProperty("java.class.path").split(File.pathSeparator))
                .map(Path::of)
                .toList();
        // the property must really list the test classpath, or the assertion below proves nothing
        assertThat(classpath.stream().map(entry -> fileName(entry)))
                .anyMatch(name -> name.startsWith("junit-jupiter-api"));

        assertThat(clashes(classpath))
                .as("jars with a class in a package the bridge declares")
                .isEmpty();
    }

    /**
     * The red anchor: a jar that is not the bridge's, with an entry in a mirrored package, is reported by jar and
     * entry.
     */
    @Test
    void aForeignJarWithAMirroredEntryIsReported(@TempDir Path dir) throws IOException {
        Path engine = jar(dir, "camunda-engine-7.24.0.jar", "org/camunda/bpm/engine/impl/ProcessEngineImpl.class");
        Path starter = jar(dir, "camunda-bpm-spring-boot-starter-7.24.0.jar", "org/camunda/bpm/spring/boot/Foo.class");
        Path junit5 = jar(dir, "camunda-bpm-junit5-7.24.0.jar", "org/camunda/bpm/engine/test/junit5/Bar.class");

        assertThat(clashes(List.of(engine, starter, junit5)))
                .containsExactly(
                        "camunda-engine-7.24.0.jar: org/camunda/bpm/engine/impl/ProcessEngineImpl.class",
                        "camunda-bpm-spring-boot-starter-7.24.0.jar: org/camunda/bpm/spring/boot/Foo.class",
                        "camunda-bpm-junit5-7.24.0.jar: org/camunda/bpm/engine/test/junit5/Bar.class");
    }

    @Test
    void aJarThatOnlyLooksLikeABridgeJarIsReported(@TempDir Path dir) throws IOException {
        Path evil = jar(dir, "camunda-bridge-plugin-evil-1.0.jar", "org/camunda/bpm/engine/X.class");

        assertThat(clashes(List.of(evil)))
                .containsExactly("camunda-bridge-plugin-evil-1.0.jar: org/camunda/bpm/engine/X.class");
    }

    @Test
    void aBridgeNameWithoutAMavenVersionIsReported(@TempDir Path dir) throws IOException {
        Path evil = jar(dir, "camunda-bridge-plugin-1-evil.jar", "org/camunda/bpm/engine/X.class");

        assertThat(clashes(List.of(evil)))
                .containsExactly("camunda-bridge-plugin-1-evil.jar: org/camunda/bpm/engine/X.class");
    }

    @Test
    void theBridgeJarsAndTheStandaloneLibrariesAreLegal(@TempDir Path dir) throws IOException {
        Path bridge = jar(
                dir, "camunda-bridge-plugin-0.1.0-SNAPSHOT.jar", "org/camunda/bpm/engine/impl/ProcessEngineImpl.class");
        Path model = jar(dir, "camunda-bpmn-model-7.24.0.jar", "org/camunda/bpm/model/bpmn/Bpmn.class");
        Path spin = jar(dir, "camunda-spin-core-7.24.0.jar", "org/camunda/spin/Spin.class");
        Path assertions = jar(
                dir,
                "camunda-bpm-assert-7.24.0.jar",
                "org/camunda/bpm/engine/test/assertions/ProcessEngineTests.class");

        assertThat(clashes(List.of(bridge, model, spin, assertions))).isEmpty();
    }

    @Test
    void theTypedValuesLibraryOwnsTheVariablePackage(@TempDir Path dir) throws IOException {
        Path typedValues =
                jar(dir, "camunda-commons-typed-values-7.24.0.jar", "org/camunda/bpm/engine/variable/Variables.class");

        assertThat(clashes(List.of(typedValues))).isEmpty();
    }

    /** An owner's exception is its package only, not the jar as a whole. */
    @Test
    void anOwnerMayNotCarryOtherMirroredPackages(@TempDir Path dir) throws IOException {
        Path assertions = jar(dir, "camunda-bpm-assert-7.24.0.jar", "org/camunda/bpm/engine/impl/Sneaky.class");
        Path typedValues =
                jar(dir, "camunda-commons-typed-values-7.24.0.jar", "org/camunda/bpm/engine/impl/Other.class");

        assertThat(clashes(List.of(assertions, typedValues)))
                .containsExactly(
                        "camunda-bpm-assert-7.24.0.jar: org/camunda/bpm/engine/impl/Sneaky.class",
                        "camunda-commons-typed-values-7.24.0.jar: org/camunda/bpm/engine/impl/Other.class");
    }

    /**
     * The extension's own class is legal in its jar and in the generated test sources, and no other class beside it.
     */
    @Test
    void bpmnDrivenTestingOwnsItsCallActivityTestBehaviorOnly(@TempDir Path dir) throws IOException {
        Path legal = jar(
                dir,
                "bpmn-driven-testing-impl-1.6.0.jar",
                "org/camunda/bpm/engine/impl/bpmn/behavior/CallActivityTestBehavior.class",
                "org/camunda/bpm/engine/impl/bpmn/behavior/CallActivityTestBehavior.java");
        assertThat(clashes(List.of(legal))).isEmpty();

        Path sneaky = jar(
                dir.resolve("other"),
                "bpmn-driven-testing-impl-1.6.0.jar",
                "org/camunda/bpm/engine/impl/bpmn/behavior/CallActivityBehavior.class",
                "org/camunda/bpm/engine/impl/bpmn/behavior/CallActivityTestBehaviorSneaky.class",
                "org/camunda/bpm/engine/impl/ProcessEngineImpl.class");
        assertThat(clashes(List.of(sneaky)))
                .containsExactly(
                        "bpmn-driven-testing-impl-1.6.0.jar: "
                                + "org/camunda/bpm/engine/impl/bpmn/behavior/CallActivityBehavior.class",
                        "bpmn-driven-testing-impl-1.6.0.jar: "
                                + "org/camunda/bpm/engine/impl/bpmn/behavior/CallActivityTestBehaviorSneaky.class",
                        "bpmn-driven-testing-impl-1.6.0.jar: org/camunda/bpm/engine/impl/ProcessEngineImpl.class");
    }

    @Test
    void aClassDirectoryOfAnotherModuleIsScannedToo(@TempDir Path dir) throws IOException {
        Path classes = dir.resolve("some-extension").resolve("target").resolve("classes");
        Path file = classes.resolve("org/camunda/bpm/engine/impl/Other.class");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "x");

        assertThat(clashes(List.of(classes))).containsExactly("classes: org/camunda/bpm/engine/impl/Other.class");
    }

    /** The last name element of a class path entry; a root-only path has none, which is a broken class path. */
    private static String fileName(Path entry) {
        Path name = entry.getFileName();
        if (name == null) {
            throw new IllegalStateException("class path entry without a file name (a root path?): " + entry);
        }
        return name.toString();
    }

    private static List<String> clashes(List<Path> classpath) {
        List<String> found = new ArrayList<>();
        for (Path entry : classpath) {
            if (isBridge(entry)) {
                continue;
            }
            String name = fileName(entry);
            if (Files.isDirectory(entry)) {
                scanDirectory(entry, name, found);
            } else if (Files.isRegularFile(entry)) {
                scanJar(entry, name, found);
            }
        }
        return found;
    }

    /**
     * A bridge entry is a jar {@code <artifactId>-<version>.jar} of a published bridge module, or in a reactor build
     * the
     * {@code target/classes} or {@code target/test-classes} folder of one.
     */
    private static boolean isBridge(Path entry) {
        String name = fileName(entry);
        if (Files.isDirectory(entry)) {
            Path target = entry.getParent();
            Path module = target == null ? null : target.getParent();
            return (name.equals("classes") || name.equals("test-classes"))
                    && target != null
                    && target.getFileName() != null
                    && target.getFileName().toString().equals("target")
                    && module != null
                    && module.getFileName() != null
                    && BRIDGE_ARTIFACTS.contains(module.getFileName().toString());
        }
        return BRIDGE_ARTIFACTS.stream()
                .anyMatch(artifact -> name.matches(Pattern.quote(artifact) + "-\\d+(\\.\\d+)*(-SNAPSHOT)?\\.jar"));
    }

    private static void scanJar(Path jar, String name, List<String> found) {
        try (JarFile file = new JarFile(jar.toFile())) {
            Enumeration<JarEntry> entries = file.entries();
            while (entries.hasMoreElements()) {
                String entry = entries.nextElement().getName();
                if (!entry.endsWith("/") && clashes(name, entry)) {
                    found.add(name + ": " + entry);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read the class path entry " + jar, e);
        }
    }

    private static void scanDirectory(Path root, String name, List<String> found) {
        try (Stream<Path> files = Files.walk(root)) {
            files.filter(Files::isRegularFile).forEach(file -> {
                String entry = root.relativize(file).toString().replace(File.separatorChar, '/');
                if (clashes(name, entry)) {
                    found.add(name + ": " + entry);
                }
            });
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read the class path entry " + root, e);
        }
    }

    private static boolean clashes(String jarName, String entry) {
        if (MIRRORED.stream().noneMatch(entry::startsWith)) {
            return false;
        }
        return OWNERS.stream().noneMatch(owner -> jarName.startsWith(owner[0]) && entry.startsWith(owner[1]));
    }

    private static Path jar(Path dir, String name, String... entries) throws IOException {
        Files.createDirectories(dir);
        Path jar = dir.resolve(name);
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            for (String entry : entries) {
                out.putNextEntry(new JarEntry(entry));
                out.write(new byte[] {1});
                out.closeEntry();
            }
        }
        return jar;
    }
}
