/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.verification;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;

/**
 * The README's Internal API list is exactly the Operaton {@code impl} types the published bridge modules use: every
 * type their compiled classes refer to (constant pool, descriptors and signatures, so a type reached only through a
 * member chain such as {@code a.getB().getC()} counts), plus every type their sources name (a compile-time constant
 * is inlined and leaves no reference in the class file).
 */
class ReadmeInternalApiTest {

    private static final Path EXTENSION = Path.of("..").toAbsolutePath().normalize();

    /** One class per published module, located on the test class path: its root is that module's compiled classes. */
    private static final Map<String, String> MODULE_ANCHORS = Map.of(
            "cibseven-bridge-plugin", "io/github/kthoms/operaton/plugin/cibsevenbridge/CibsevenBridgePlugin.class",
            "cibseven-bridge-plugin-connect",
                    "io/github/kthoms/operaton/plugin/cibsevenbridge/connect/ForeignConnectors.class",
            "cibseven-bridge-plugin-spring",
                    "io/github/kthoms/operaton/plugin/cibsevenbridge/spring/SpringRegistrations.class",
            "cibseven-bridge-plugin-spring-boot-starter",
                    "org/cibseven/bpm/spring/boot/starter/util/SpringBootProcessEnginePlugin.class",
            "cibseven-bridge-plugin-test", "org/cibseven/bpm/engine/test/mock/Mocks.class");

    private static final Pattern IMPL_TYPE =
            Pattern.compile("org\\.operaton\\.[a-z0-9_.]*\\.impl(\\.[a-z0-9_]+)*\\.[A-Z][A-Za-z0-9_]*");

    /** The constant pool tag of a UTF-8 entry (JVMS 4.4). */
    private static final int CONSTANT_UTF8 = 1;

    /** An Operaton impl type's internal name, its nested part (after {@code $}) left out. */
    private static final Pattern IMPL_INTERNAL_NAME =
            Pattern.compile("org/operaton/[a-z0-9_/]*/impl(/[a-z0-9_]+)*/[A-Z][A-Za-z0-9_]*");

    @Test
    void readmeListsEveryOperatonImplTypeInUse() throws IOException, URISyntaxException {
        TreeSet<String> used = new TreeSet<>();
        for (Map.Entry<String, String> module : MODULE_ANCHORS.entrySet()) {
            int classes = typesInBytecode(module.getValue(), used);
            assertThat(classes).as("class files scanned in %s", module.getKey()).isPositive();
            used.addAll(typesInSources(EXTENSION.resolve(module.getKey())));
        }

        assertThat(listedInReadme()).isEqualTo(used);
    }

    @Test
    void theBytecodeScanFindsATypeReachedOnlyThroughAMemberChain() throws IOException, URISyntaxException {
        // Fixture's source names no Operaton impl type; its bytecode does (operatonOf's return type, the call's owner)
        TreeSet<String> found = new TreeSet<>();
        try (InputStream in = ReadmeInternalApiTest.class
                .getClassLoader()
                .getResourceAsStream(Fixture.class.getName().replace('.', '/') + ".class")) {
            assertThat(in).isNotNull();
            collect(in.readAllBytes(), found);
        }

        assertThat(found).containsExactly("org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl");
    }

    /** Refers to an Operaton impl type only through a member chain: a call's return type, never by its name. */
    static final class Fixture {
        static String chain(org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl configuration) {
            return org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl.operatonOf(configuration)
                    .getProcessEngineName();
        }
    }

    /** Adds the impl types of the classes beside {@code anchor} to {@code found}; returns the class files read. */
    private static int typesInBytecode(String anchor, TreeSet<String> found) throws IOException, URISyntaxException {
        URL url = ReadmeInternalApiTest.class.getClassLoader().getResource(anchor);
        if (url == null) {
            throw new IllegalStateException(anchor + " is not on the test class path: a bridge module dependency of "
                    + "this module is missing");
        }
        String location = url.toString();
        if (location.startsWith("jar:")) {
            URI jar = URI.create(location.substring(0, location.indexOf("!/")));
            try (FileSystem zip = FileSystems.newFileSystem(jar, Map.of())) {
                return scan(zip.getPath("/"), found);
            }
        } else {
            Path anchorFile = Path.of(url.toURI());
            Path root = anchorFile;
            for (int i = 0; i < anchor.split("/").length; i++) {
                root = root.getParent();
            }
            return scan(root, found);
        }
    }

    private static int scan(Path root, TreeSet<String> found) throws IOException {
        try (Stream<Path> files = Files.walk(root)) {
            List<Path> classFiles =
                    files.filter(f -> f.toString().endsWith(".class")).toList();
            for (Path file : classFiles) {
                collect(Files.readAllBytes(file), found);
            }
            return classFiles.size();
        }
    }

    /**
     * Every Operaton impl type in the class file's constant pool: its UTF-8 entries hold every class reference, field
     * and method descriptor and generic signature, so a type that only appears as a call's owner or return type is
     * found too. A nested type counts as its outer type, as the README lists them.
     */
    private static void collect(byte[] classFile, TreeSet<String> found) {
        ClassReader reader = new ClassReader(classFile);
        for (int item = 1; item < reader.getItemCount(); item++) {
            int offset = reader.getItem(item);
            if (offset == 0 || classFile[offset - 1] != CONSTANT_UTF8) {
                continue; // the unusable slot after a long or double, or a constant that is not text
            }
            int length = reader.readUnsignedShort(offset);
            Matcher m = IMPL_INTERNAL_NAME.matcher(new String(classFile, offset + 2, length, StandardCharsets.UTF_8));
            while (m.find()) {
                found.add(m.group().replace('/', '.'));
            }
        }
    }

    private static TreeSet<String> typesInSources(Path module) throws IOException {
        TreeSet<String> found = new TreeSet<>();
        for (Path root : List.of(module.resolve("src/main/java"), module.resolve("src/main/generated"))) {
            if (!Files.isDirectory(root)) {
                continue; // a module without generated sources
            }
            try (Stream<Path> files = Files.walk(root)) {
                for (Path file :
                        files.filter(f -> f.toString().endsWith(".java")).toList()) {
                    Matcher m = IMPL_TYPE.matcher(Files.readString(file, StandardCharsets.UTF_8));
                    while (m.find()) {
                        found.add(m.group());
                    }
                }
            }
        }
        return found;
    }

    private static TreeSet<String> listedInReadme() throws IOException {
        TreeSet<String> listed = new TreeSet<>();
        String readme = Files.readString(EXTENSION.resolve("README.md"), StandardCharsets.UTF_8);
        int start = readme.indexOf("## Internal API");
        if (start < 0) {
            throw new IllegalStateException("README.md has no '## Internal API' section");
        }
        Matcher line = Pattern.compile("(?m)^- `([a-z0-9_.]+)`: (.+)$").matcher(readme.substring(start));
        while (line.find()) {
            Matcher type = Pattern.compile("`([A-Za-z0-9_]+)`").matcher(line.group(2));
            while (type.find()) {
                listed.add(line.group(1) + "." + type.group(1));
            }
        }
        return listed;
    }
}
