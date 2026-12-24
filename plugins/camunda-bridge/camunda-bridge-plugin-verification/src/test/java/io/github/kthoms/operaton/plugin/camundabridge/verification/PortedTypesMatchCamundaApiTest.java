/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.camundabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.tree.ClassNode;

/**
 * The hand-written Camunda types of {@code camunda-bridge-plugin} (the lines of {@code bridge-handwritten.txt} and the
 * {@code org.camunda.bpm.engine.test} types of its own source tree) against the same types of the Camunda 7.24 jars,
 * in both directions: what Camunda declares and the bridge lacks is a {@code NoSuchMethodError} in a running engine;
 * what the bridge declares and Camunda lacks is a member that Camunda 7.24 code never had (for example one that
 * survived the port from CIB seven).
 */
class PortedTypesMatchCamundaApiTest {

    private static ApiComparison api;
    private static List<String> types;

    @BeforeAll
    static void load() throws IOException {
        api = new ApiComparison();
        TreeSet<String> all = new TreeSet<>(ApiComparison.handwrittenTypes());
        all.addAll(ApiComparison.sourceTypes(
                Path.of("..", "camunda-bridge-plugin", "src", "main", "java"), "org.camunda.bpm.engine.test"));
        types = List.copyOf(all);
    }

    @AfterAll
    static void close() throws IOException {
        api.close();
    }

    @Test
    void everyCamundaMemberExists() throws IOException {
        List<String> problems = new ArrayList<>();
        for (String type : types) {
            ClassNode foreign = foreign(type, problems);
            ClassNode bridge = bridge(type, problems);
            if (foreign != null && bridge != null) {
                for (String member : api.missingInBridge(foreign, bridge)) {
                    problems.add("Camunda member missing in the bridge: " + member);
                }
            }
        }
        assertThat(problems)
                .as("%d hand-written types compared with the Camunda 7.24 jars", types.size())
                .isEmpty();
    }

    @Test
    void noMemberCamundaLacks() throws IOException {
        List<String> problems = new ArrayList<>();
        for (String type : types) {
            ClassNode foreign = foreign(type, problems);
            ClassNode bridge = bridge(type, problems);
            if (foreign != null && bridge != null) {
                for (String member : api.extraInBridge(foreign, bridge)) {
                    problems.add("bridge member that Camunda 7.24 lacks: " + member);
                }
            }
        }
        assertThat(problems)
                .as("%d hand-written types compared with the Camunda 7.24 jars", types.size())
                .isEmpty();
    }

    @Test
    void everyCamundaSupertypeInTheBridgeIsKept() throws IOException {
        List<String> problems = new ArrayList<>();
        for (String type : types) {
            ClassNode foreign = foreign(type, problems);
            ClassNode bridge = bridge(type, problems);
            if (foreign != null && bridge != null) {
                for (String lost : api.supertypesLost(foreign, bridge)) {
                    problems.add(type + " does not extend or implement " + lost);
                }
            }
        }
        assertThat(problems).isEmpty();
    }

    private static ClassNode foreign(String type, List<String> problems) throws IOException {
        ClassNode node = api.foreign(type);
        if (node == null && !problems.contains("not in the Camunda jars: " + type)) {
            problems.add("not in the Camunda jars: " + type);
        }
        return node;
    }

    private static ClassNode bridge(String type, List<String> problems) throws IOException {
        ClassNode node = api.bridge(type);
        if (node == null && !problems.contains("not in the bridge: " + type)) {
            problems.add("not in the bridge: " + type);
        }
        return node;
    }
}
