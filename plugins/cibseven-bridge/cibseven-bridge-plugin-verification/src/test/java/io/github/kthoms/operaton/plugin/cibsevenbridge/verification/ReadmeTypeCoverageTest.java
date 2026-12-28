/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.verification;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/**
 * The type coverage table of the README is derived from {@code bridge-name-map.txt} (the generated types and the
 * members the generator maps, or marks {@code NOT-IMPLEMENTED}) and {@code bridge-handwritten.txt} (the hand-written
 * types), not written by hand: the README block between the {@code type-coverage} markers equals the derived table.
 */
class ReadmeTypeCoverageTest {

    private static final Path EXTENSION = Path.of("..").toAbsolutePath().normalize();

    private static final String PREFIX = "org.cibseven.bpm.";

    private static final String BEGIN =
            "<!-- type-coverage:begin (derived from bridge-name-map.txt and bridge-handwritten.txt"
                    + " by ReadmeTypeCoverageTest) -->";

    private static final String END = "<!-- type-coverage:end -->";

    /** Counts of one package group. */
    private static final class Counts {
        int generated;
        int handWritten;
        int notBackedTypes;
        int membersMapped;
        int membersNotImplemented;
    }

    @Test
    void readmeTableEqualsTheTableDerivedFromTheTypeFiles() throws IOException {
        String expected = table(
                Files.readAllLines(EXTENSION.resolve("bridge-name-map.txt")),
                Files.readAllLines(EXTENSION.resolve("bridge-handwritten.txt")));

        String readme = Files.readString(EXTENSION.resolve("README.md"));
        int begin = readme.indexOf(BEGIN);
        int end = readme.indexOf(END);
        assertThat(begin).as("the README has the type-coverage begin marker").isGreaterThanOrEqualTo(0);
        assertThat(end).as("the README has the type-coverage end marker").isGreaterThan(begin);
        String actual = readme.substring(begin + BEGIN.length(), end).strip();

        assertThat(actual)
                .as("README type coverage table; the derived table is:%n%s", expected)
                .isEqualTo(expected);
    }

    @Test
    void tableCountsAFixture() {
        String table = table(
                List.of(
                        "# comment",
                        "org.cibseven.bpm.engine.RuntimeService -> org.operaton.bpm.engine.RuntimeService",
                        "org.cibseven.bpm.engine.RuntimeService#a() -> org.operaton.bpm.engine.RuntimeService#a()",
                        "org.cibseven.bpm.engine.RuntimeService#b() -> NOT-IMPLEMENTED (why)",
                        "org.cibseven.bpm.engine.authorization.Groups -> NOT-IMPLEMENTED",
                        "reverse org.operaton.bpm.engine.delegate.X#n() -> org.cibseven.bpm.engine.delegate.X#n()",
                        "org.cibseven.bpm.engine.impl.cfg.Foo -> org.operaton.bpm.engine.impl.cfg.Foo"),
                List.of(
                        "# header",
                        "",
                        "org.cibseven.bpm.engine.impl.cfg.Bar",
                        "org.cibseven.bpm.engine.impl.cfg.Baz"));

        assertThat(table)
                .isEqualTo(String.join(
                        "\n",
                        "| Package (below `org.cibseven.bpm`) | Generated types | Hand-written types | Not backed types"
                                + " | Members mapped | Members marked not implemented |",
                        "|---|---:|---:|---:|---:|---:|",
                        "| `engine` | 1 | 0 | 0 | 1 | 1 |",
                        "| `engine.authorization` | 0 | 0 | 1 | 0 | 0 |",
                        "| `engine.impl.cfg` | 1 | 2 | 0 | 0 | 0 |",
                        "| **Total** | 2 | 2 | 1 | 1 | 1 |"));
    }

    @Test
    void aTypeOutsideTheForeignRootFailsLoudly() {
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> table(List.of("org.other.Type -> org.operaton.Type"), List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("org.other.Type");
    }

    static String table(List<String> nameMap, List<String> handWritten) {
        Map<String, Counts> groups = new TreeMap<>();
        for (String raw : nameMap) {
            String line = raw.strip();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("reverse ") || !line.contains("->")) {
                continue;
            }
            int arrow = line.indexOf("->");
            String foreign = line.substring(0, arrow).strip();
            String target = line.substring(arrow + 2).strip();
            boolean notImplemented = target.startsWith("NOT-IMPLEMENTED");
            int hash = foreign.indexOf('#');
            if (hash >= 0) {
                Counts counts = groups.computeIfAbsent(group(foreign.substring(0, hash)), k -> new Counts());
                if (notImplemented) {
                    counts.membersNotImplemented++;
                } else {
                    counts.membersMapped++;
                }
            } else {
                Counts counts = groups.computeIfAbsent(group(foreign), k -> new Counts());
                if (notImplemented) {
                    counts.notBackedTypes++;
                } else {
                    counts.generated++;
                }
            }
        }
        for (String raw : handWritten) {
            String line = raw.strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            groups.computeIfAbsent(group(line), k -> new Counts()).handWritten++;
        }

        StringBuilder out = new StringBuilder();
        out.append("| Package (below `org.cibseven.bpm`) | Generated types | Hand-written types | Not backed types"
                + " | Members mapped | Members marked not implemented |\n");
        out.append("|---|---:|---:|---:|---:|---:|\n");
        Counts total = new Counts();
        for (Map.Entry<String, Counts> group : groups.entrySet()) {
            Counts c = group.getValue();
            out.append("| `%s` | %d | %d | %d | %d | %d |\n"
                    .formatted(
                            group.getKey(),
                            c.generated,
                            c.handWritten,
                            c.notBackedTypes,
                            c.membersMapped,
                            c.membersNotImplemented));
            total.generated += c.generated;
            total.handWritten += c.handWritten;
            total.notBackedTypes += c.notBackedTypes;
            total.membersMapped += c.membersMapped;
            total.membersNotImplemented += c.membersNotImplemented;
        }
        out.append("| **Total** | %d | %d | %d | %d | %d |"
                .formatted(
                        total.generated,
                        total.handWritten,
                        total.notBackedTypes,
                        total.membersMapped,
                        total.membersNotImplemented));
        return out.toString();
    }

    /** The package group of a type: two segments below {@code org.cibseven.bpm}, three below {@code engine.impl}. */
    static String group(String type) {
        if (!type.startsWith(PREFIX) || type.lastIndexOf('.') < PREFIX.length()) {
            throw new IllegalArgumentException("not a type below " + PREFIX + ": " + type);
        }
        String pkg = type.substring(PREFIX.length(), type.lastIndexOf('.'));
        String[] segments = pkg.split("\\.");
        int keep = segments.length >= 2 && segments[0].equals("engine") && segments[1].equals("impl") ? 3 : 2;
        return String.join(".", java.util.Arrays.copyOf(segments, Math.min(keep, segments.length)));
    }
}
