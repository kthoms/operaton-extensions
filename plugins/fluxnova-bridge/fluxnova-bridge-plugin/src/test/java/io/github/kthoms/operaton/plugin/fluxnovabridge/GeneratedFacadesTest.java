/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Exceptions;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import javax.xml.parsers.DocumentBuilderFactory;
import org.finos.fluxnova.bpm.engine.ProcessEngine;
import org.finos.fluxnova.bpm.engine.authorization.Permission;
import org.finos.fluxnova.bpm.engine.authorization.Permissions;
import org.finos.fluxnova.bpm.engine.authorization.Resource;
import org.finos.fluxnova.bpm.engine.delegate.BpmnError;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;

/**
 * The generated Fluxnova 7 API: every listed type is present, every facade method delegates or throws
 * {@code NotImplemented}, the headers name the pinned versions, and the hand-written enum and exception behave.
 */
class GeneratedFacadesTest {

    private static final Path EXTENSION = Path.of("..").toAbsolutePath().normalize();
    private static final Path GENERATED = Path.of("src", "main", "generated");
    private static final String NOT_IMPLEMENTED = "not implemented in the Fluxnova 7 bridge: ";
    private static final Set<String> OBJECT_METHODS = Set.of("equals", "hashCode", "toString", "unwrap");

    @Test
    void everyForeignPublicTypeIsPresent() throws IOException {
        List<String> types = listFile(EXTENSION.resolve("foreign-public-types.txt"));
        assertThat(types).hasSizeGreaterThan(300);
        List<String> missing = new ArrayList<>();
        for (String type : types) {
            try {
                Class<?> c = Class.forName(type, false, getClass().getClassLoader());
                if (!c.getName().equals(type)) {
                    missing.add(type + " (loaded as " + c.getName() + ")");
                }
            } catch (ClassNotFoundException | LinkageError e) {
                missing.add(type + " (" + e + ")");
            }
        }
        assertThat(missing).isEmpty();
    }

    @Test
    void everyFacadeMethodDelegatesOrThrowsNotImplemented() throws Exception {
        List<Class<?>> facades = facadeClasses();
        assertThat(facades).hasSizeGreaterThan(200);
        Map<String, String> nameMap = operatonMethodNames();
        List<String> failures = new ArrayList<>();
        int delegated = 0;
        int notImplemented = 0;
        for (Class<?> facade : facades) {
            Constructor<?> constructor = facade.getConstructors()[0];
            assertThat(constructor.getParameterCount()).as(facade.getName()).isEqualTo(1);
            Class<?> operatonType = constructor.getParameterTypes()[0];
            assertThat(operatonType.getName()).as(facade.getName()).startsWith("org.operaton.");
            for (Method method : facade.getDeclaredMethods()) {
                if (!Modifier.isPublic(method.getModifiers())
                        || method.isSynthetic()
                        || method.isBridge()
                        || Modifier.isStatic(method.getModifiers())
                        || OBJECT_METHODS.contains(method.getName())) {
                    continue;
                }
                Object delegate = mock(operatonType);
                Object instance = constructor.newInstance(delegate);
                String name =
                        facade.getSimpleName() + "#" + method.getName() + Arrays.toString(method.getParameterTypes());
                try {
                    method.invoke(instance, defaults(method.getParameterTypes()));
                    if (mockingDetails(delegate).getInvocations().isEmpty()) {
                        failures.add(name + ": returned without calling the Operaton object");
                    } else {
                        // the call reached the Operaton method the name map pairs it with (label renames included)
                        String expected = expectedOperatonName(facade, method, nameMap);
                        String called = mockingDetails(delegate)
                                .getInvocations()
                                .iterator()
                                .next()
                                .getMethod()
                                .getName();
                        if (expected == null) {
                            failures.add(name + ": no entry in bridge-name-map.txt");
                        } else if (!expected.equals(called)) {
                            failures.add(name + ": called " + called + ", the name map says " + expected);
                        } else {
                            delegated++;
                        }
                    }
                } catch (InvocationTargetException e) {
                    Throwable cause = e.getCause();
                    if (cause instanceof UnsupportedOperationException
                            && cause.getMessage() != null
                            && cause.getMessage().startsWith(NOT_IMPLEMENTED)
                            && mockingDetails(delegate).getInvocations().isEmpty()) {
                        notImplemented++;
                    } else {
                        failures.add(name + ": " + cause);
                    }
                }
            }
        }
        assertThat(failures).isEmpty();
        assertThat(delegated).isGreaterThan(2000);
        assertThat(notImplemented).isPositive();
    }

    @Test
    void aMemberReachingAnUnmappedHandWrittenTypeThrowsNotImplemented() {
        org.operaton.bpm.engine.ProcessEngine engine = TestEngines.inMemory("not-yet-mapped");
        try {
            org.finos.fluxnova.bpm.engine.ProcessEngine foreign = TestEngines.facade(engine);
            org.assertj.core.api.Assertions.assertThatThrownBy(
                            () -> foreign.getManagementService().getTableMetaData("ACT_RE_PROCDEF"))
                    .isInstanceOf(UnsupportedOperationException.class)
                    .hasMessageStartingWith(NOT_IMPLEMENTED + "TableMetaData#<conversion from ");
        } finally {
            engine.close();
        }
    }

    /** {@code <foreign type>#<method>(<parameter types>)} → the Operaton method name, from bridge-name-map.txt. */
    private static Map<String, String> operatonMethodNames() throws IOException {
        Map<String, String> out = new HashMap<>();
        for (String line : listFile(EXTENSION.resolve("bridge-name-map.txt"))) {
            int arrow = line.indexOf(" -> ");
            if (arrow < 0 || !line.substring(0, arrow).contains("(")) {
                continue;
            }
            String target = line.substring(arrow + 4);
            int hash = target.indexOf('#');
            int paren = target.indexOf('(');
            if (target.startsWith("org.operaton.") && hash > 0 && paren > hash) {
                out.put(line.substring(0, arrow), target.substring(hash + 1, paren));
            }
        }
        return out;
    }

    /** The facade's method narrows the erased method: each parameter type is assignable to the erased one. */
    private static boolean parametersAssignable(Method erased, Method specialised) {
        Class<?>[] wide = erased.getParameterTypes();
        Class<?>[] narrow = specialised.getParameterTypes();
        for (int i = 0; i < wide.length; i++) {
            if (!wide[i].isAssignableFrom(narrow[i])) {
                return false;
            }
        }
        return true;
    }

    /** The name map's Operaton method for a facade method, looked up on the foreign interface and its supertypes. */
    private static String expectedOperatonName(Class<?> facade, Method method, Map<String, String> nameMap) {
        String signature = method.getName() + "("
                + Arrays.stream(method.getParameterTypes())
                        .map(Class::getTypeName)
                        .collect(java.util.stream.Collectors.joining(","))
                + ")";
        java.util.Deque<Class<?>> todo = new java.util.ArrayDeque<>(List.of(facade.getInterfaces()));
        Set<Class<?>> seen = new java.util.HashSet<>();
        while (!todo.isEmpty()) {
            Class<?> type = todo.pop();
            if (!seen.add(type)) {
                continue;
            }
            String found = nameMap.get(type.getName() + "#" + signature);
            if (found != null) {
                return found;
            }
            // a method the facade specialises (a generic parameter fixed by the interface, as BatchJobHandler fixes
            // JobHandler's) is keyed in the map by its erased declaration: the facade's bridge method carries it
            for (Method candidate : facade.getDeclaredMethods()) {
                if (candidate.isBridge()
                        && candidate.getName().equals(method.getName())
                        && candidate.getParameterCount() == method.getParameterCount()
                        && parametersAssignable(candidate, method)) {
                    String erased = candidate.getName() + "("
                            + Arrays.stream(candidate.getParameterTypes())
                                    .map(Class::getTypeName)
                                    .collect(java.util.stream.Collectors.joining(","))
                            + ")";
                    found = nameMap.get(type.getName() + "#" + erased);
                    if (found != null) {
                        return found;
                    }
                }
            }
            todo.addAll(List.of(type.getInterfaces()));
        }
        return null;
    }

    @Test
    void generatedHeaderNamesPinnedVersions() throws Exception {
        List<String> header = listFileRaw(EXTENSION.resolve("bridge-header.txt"));
        assertThat(header).hasSize(3);
        assertThat(header.get(0)).contains("tag v3.1.1");
        assertThat(header.get(2))
                .isEqualTo("// GENERATED by tools/bridge-generator from fluxnova-engine 3.1.1 against"
                        + " operaton-engine 2.0.0 — do not edit.");
        assertThat(pomProperty(EXTENSION.resolve("pom.xml"), "fluxnova.version"))
                .isEqualTo("3.1.1");
        assertThat(pomProperty(
                        EXTENSION.resolve("fluxnova-bridge-plugin-verification/pom.xml"),
                        "bridge.generation.operaton.version"))
                .isEqualTo("2.0.0");

        List<String> wrongHeader = new ArrayList<>();
        int generated = 0;
        try (Stream<Path> files = Files.walk(GENERATED)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                generated++;
                List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
                if (lines.size() < 3 || !lines.subList(0, 3).equals(header)) {
                    wrongHeader.add(file.toString());
                }
            }
        }
        assertThat(generated).isGreaterThan(500);
        assertThat(wrongHeader).isEmpty();

        // the hand-written files in the foreign packages carry the attribution too (no GENERATED line): the Fluxnova
        // header; a two-hop file carried over from camunda-bridge, the Fluxnova line, the Camunda "Ported from" line
        // and the copyright line; or, for a file whose method bodies were carried over from CIB seven's source (via
        // camunda-bridge), a three-hop header: the Fluxnova line, the Camunda line, the CIB seven line and a
        // copyright line naming both Camunda Services GmbH and CIB seven's contributors. Every three-hop file is
        // covered by the NOTICE's "Provenance of the hand-written runtime" section (a blanket statement, not a
        // per-file list: the hand-written runtime is ported wholesale from plugins/camunda-bridge).
        String camundaLine =
                "// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API"
                        + " signatures only.";
        String cibSevenLine =
                "// Ported from https://github.com/cibseven/cibseven (Apache-2.0), tag v2.2.0 (method bodies).";
        String threeHopCopyright = "// Copyright FINOS and Fluxnova contributors, derived from Camunda Services GmbH"
                + " and CIB seven contributors; modifications for Operaton by the operaton-extensions authors.";
        String notice = Files.readString(EXTENSION.resolve("NOTICE"), StandardCharsets.UTF_8);
        // the NOTICE's per-file list of three-hop (Fluxnova -> Camunda -> CIB seven) files, filtered to the ones
        // this module's own tree holds (the NOTICE also lists files of other fluxnova-bridge-plugin-* modules)
        String modulePrefix = "fluxnova-bridge-plugin/src/main/java/org/finos/fluxnova/";
        List<String> noticeThreeHopFiles = notice.lines()
                .map(String::strip)
                .filter(l -> l.startsWith(modulePrefix))
                .map(l -> l.substring("fluxnova-bridge-plugin/".length()))
                .sorted()
                .toList();

        List<String> unattributed = new ArrayList<>();
        List<String> threeHopFiles = new ArrayList<>();
        try (Stream<Path> files = Files.walk(Path.of("src", "main", "java", "org", "finos", "fluxnova"))) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                // the two/three-hop header is longer than palantir-java-format's 120-column limit, so the file is
                // fenced with spotless:off/spotless:on markers (plugins/fluxnova-bridge/pom.xml) to keep this exact
                // text unwrapped; strip those marker lines before the positional header comparison below.
                List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8).stream()
                        .filter(l -> !l.equals("// spotless:off") && !l.equals("// spotless:on"))
                        .toList();
                boolean fluxnova = lines.size() >= 2
                        && lines.get(0).equals(header.get(0))
                        && lines.get(1).equals(header.get(1));
                boolean twoHop = lines.size() >= 3
                        && lines.get(0).equals(header.get(0))
                        && lines.get(1).equals(camundaLine)
                        && lines.get(2).equals(header.get(1));
                boolean threeHop = lines.size() >= 4
                        && lines.get(0).equals(header.get(0))
                        && lines.get(1).equals(camundaLine)
                        && lines.get(2).equals(cibSevenLine)
                        && lines.get(3).equals(threeHopCopyright);
                if (!(fluxnova || twoHop || threeHop) || lines.stream().anyMatch(l -> l.startsWith("// GENERATED"))) {
                    unattributed.add(file.toString());
                }
                if (threeHop) {
                    threeHopFiles.add(file.toString().replace(java.io.File.separatorChar, '/'));
                }
            }
        }
        assertThat(unattributed).isEmpty();
        assertThat(threeHopFiles).as("the three-hop files this module holds").isNotEmpty();
        assertThat(notice).contains("Provenance of the hand-written runtime");
        assertThat(threeHopFiles.stream().sorted().toList())
                .as("every three-hop file of this module is named in the NOTICE's per-file list, and vice versa")
                .isEqualTo(noticeThreeHopFiles);
    }

    @Test
    void bpmnErrorCodeAccessor() {
        IllegalStateException cause = new IllegalStateException("root");
        BpmnError foreign = new BpmnError("E1", "payment failed", cause);
        assertThat(foreign.getErrorCode()).isEqualTo("E1");
        assertThat(foreign.getMessage()).isEqualTo("payment failed");
        assertThat(foreign.getCause()).isSameAs(cause);
        assertThat(new BpmnError("E0").getErrorCode()).isEqualTo("E0");

        Exception toOperaton = Exceptions.toOperaton(foreign);
        assertThat(toOperaton).isExactlyInstanceOf(org.operaton.bpm.engine.delegate.BpmnError.class);
        assertThat(((org.operaton.bpm.engine.delegate.BpmnError) toOperaton).getErrorCode())
                .isEqualTo("E1");
        assertThat(toOperaton.getMessage()).isEqualTo("payment failed");
        assertThat(toOperaton.getCause()).isSameAs(foreign);

        RuntimeException toForeign =
                Exceptions.toForeign(new org.operaton.bpm.engine.delegate.BpmnError("E2", "no stock"));
        assertThat(toForeign).isExactlyInstanceOf(BpmnError.class);
        assertThat(((BpmnError) toForeign).getErrorCode()).isEqualTo("E2");
        assertThat(toForeign.getMessage()).isEqualTo("no stock");

        // the base exception keeps its code
        org.operaton.bpm.engine.ProcessEngineException coded =
                new org.operaton.bpm.engine.ProcessEngineException("coded", 42);
        RuntimeException codedForeign = Exceptions.toForeign(coded);
        assertThat(codedForeign).isExactlyInstanceOf(org.finos.fluxnova.bpm.engine.ProcessEngineException.class);
        assertThat(((org.finos.fluxnova.bpm.engine.ProcessEngineException) codedForeign).getCode())
                .isEqualTo(42);
        // ... and so does every generated pair, both ways
        org.operaton.bpm.engine.OptimisticLockingException locking =
                new org.operaton.bpm.engine.OptimisticLockingException("locked");
        locking.setCode(1);
        RuntimeException lockingForeign = Exceptions.toForeign(locking);
        assertThat(lockingForeign).isExactlyInstanceOf(org.finos.fluxnova.bpm.engine.OptimisticLockingException.class);
        assertThat(((org.finos.fluxnova.bpm.engine.ProcessEngineException) lockingForeign).getCode())
                .isEqualTo(1);
        org.finos.fluxnova.bpm.engine.OptimisticLockingException foreignLocking =
                new org.finos.fluxnova.bpm.engine.OptimisticLockingException("locked");
        foreignLocking.setCode(7);
        assertThat(((org.operaton.bpm.engine.ProcessEngineException) Exceptions.toOperaton(foreignLocking)).getCode())
                .isEqualTo(7);
    }

    @Test
    void permissionsValues() {
        org.operaton.bpm.engine.authorization.Permissions[] operaton =
                org.operaton.bpm.engine.authorization.Permissions.values();
        assertThat(Permissions.values())
                .extracting(Enum::name)
                .containsExactly(Arrays.stream(operaton).map(Enum::name).toArray(String[]::new));
        for (Permissions p : Permissions.values()) {
            org.operaton.bpm.engine.authorization.Permissions o =
                    org.operaton.bpm.engine.authorization.Permissions.valueOf(p.name());
            assertThat(p.getName()).as(p.name()).isEqualTo(o.getName());
            assertThat(p.getValue()).as(p.name()).isEqualTo(o.getValue());
            assertThat(p.getTypes())
                    .as(p.name())
                    .extracting(Resource::resourceName)
                    .containsExactly(Arrays.stream(o.getTypes())
                            .map(org.operaton.bpm.engine.authorization.Resource::resourceName)
                            .toArray(String[]::new));
            // an interface-typed slot converts by the enum constant
            assertThat(Bridge.toOperaton(p, org.operaton.bpm.engine.authorization.Permission.class))
                    .isSameAs(o);
            assertThat(Bridge.toForeign(o, Permission.class)).isSameAs(p);
        }
        assertThat(Permissions.forName("READ")).isSameAs(Permissions.READ);
    }

    /** Every generated facade class, found in the compiled output of the main source roots. */
    private static List<Class<?>> facadeClasses() throws Exception {
        Path classes = Path.of(ProcessEngine.class
                .getProtectionDomain()
                .getCodeSource()
                .getLocation()
                .toURI());
        List<Class<?>> out = new ArrayList<>();
        try (Stream<Path> files = Files.walk(classes.resolve("org/finos/fluxnova"))) {
            for (Path file : files.filter(
                            f -> f.getParent().getFileName().toString().equals("bridge")
                                    && f.getFileName().toString().endsWith("Facade.class")
                                    // generated facades only: the hand-written ones (engine configuration and
                                    // engine, abstract foreign classes) are covered by EngineFacadesTest
                                    && Files.exists(GENERATED.resolve(
                                            classes.relativize(f).toString().replace(".class", ".java"))))
                    .sorted()
                    .toList()) {
                String name =
                        classes.relativize(file).toString().replace('/', '.').replace(".class", "");
                out.add(Class.forName(name));
            }
        }
        return out;
    }

    private static Object[] defaults(Class<?>[] types) {
        Object[] args = new Object[types.length];
        for (int i = 0; i < types.length; i++) {
            Class<?> t = types[i];
            if (t == boolean.class) {
                args[i] = false;
            } else if (t == char.class) {
                args[i] = 'x';
            } else if (t == byte.class) {
                args[i] = (byte) 0;
            } else if (t == short.class) {
                args[i] = (short) 0;
            } else if (t == int.class) {
                args[i] = 0;
            } else if (t == long.class) {
                args[i] = 0L;
            } else if (t == float.class) {
                args[i] = 0f;
            } else if (t == double.class) {
                args[i] = 0d;
            }
        }
        return args;
    }

    private static List<String> listFile(Path file) throws IOException {
        return Files.readAllLines(file, StandardCharsets.UTF_8).stream()
                .map(String::strip)
                .filter(l -> !l.isEmpty() && !l.startsWith("#"))
                .toList();
    }

    private static List<String> listFileRaw(Path file) {
        try {
            return Files.readAllLines(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String pomProperty(Path pom, String property) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        Document document = factory.newDocumentBuilder().parse(pom.toFile());
        var nodes = document.getElementsByTagName(property);
        assertThat(nodes.getLength()).as(property + " in " + pom).isEqualTo(1);
        return nodes.item(0).getTextContent().strip();
    }
}
