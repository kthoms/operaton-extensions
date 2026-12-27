/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.tree.ClassNode;

/**
 * The hand-written Fluxnova types of {@code fluxnova-bridge-plugin} (the lines of {@code bridge-handwritten.txt} and the
 * {@code org.finos.fluxnova.bpm.engine.test} types of its own source tree) against the same types of the Fluxnova 3.1.1 jars,
 * in both directions: what Fluxnova declares and the bridge lacks is a {@code NoSuchMethodError} in a running engine;
 * what the bridge declares and Fluxnova lacks is a member that Fluxnova 3.1.1 code never had (for example one that
 * survived the port from CIB seven).
 *
 * <p>{@code everyFluxnovaMemberExists} checks the members the generator's closure rule requires, not every Fluxnova
 * member: the members {@code foreign-references.txt} names, and, for a type named there, the members whose signature
 * uses only types the bridge declares (see {@code ApiComparison#required}). A member nobody references and whose type
 * the bridge does not declare is not part of the claim. The pinned counts below fail the test when the compared set
 * shrinks (a type or reference silently dropped) as well as when it grows without the pin being updated.
 */
class PortedTypesMatchFluxnovaApiTest {

    /** Pinned: the types and members {@code everyFluxnovaMemberExists} compares (a fresh count after each change). */
    private static final int TYPES_COMPARED = 134;

    private static final int REQUIRED_MEMBERS_CHECKED = 3225;

    /**
     * Pinned: the bridge infrastructure members of these foreign types that {@code noMemberFluxnovaLacks} admits although
     * Fluxnova lacks them and they follow neither the {@code bridge*} naming nor the facade-marker constructor convention.
     * An entry no type uses any more fails the test too.
     */
    private static final Set<String> INFRASTRUCTURE = Set.of(
            // the Operaton object behind an object an extension creates (Adapter#unwrap)
            "org.finos.fluxnova.bpm.engine.impl.batch.BatchEntity#unwrap()",
            "org.finos.fluxnova.bpm.engine.impl.batch.BatchJobDeclaration#unwrap()",
            "org.finos.fluxnova.bpm.engine.impl.persistence.entity.AuthorizationEntity#unwrap()",
            "org.finos.fluxnova.bpm.engine.impl.persistence.entity.ByteArrayEntity#unwrap()",
            "org.finos.fluxnova.bpm.engine.impl.persistence.entity.GroupEntity#unwrap()",
            "org.finos.fluxnova.bpm.engine.impl.persistence.entity.JobDefinitionEntity#unwrap()",
            "org.finos.fluxnova.bpm.engine.impl.persistence.entity.UserEntity#unwrap()",
            // the Fluxnova 7 view of an Operaton configuration, and the Operaton configuration behind a Fluxnova 7 one
            "org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl#of("
                    + "org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl)",
            "org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl#operatonOf("
                    + "org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl)",
            // JUnit's TestWatcher, which ProcessEngineRule extends to keep Camunda 7.24's own class shape; the
            // members' signatures name JUnit types, not known to the comparison, so they are never "required" either
            "org.finos.fluxnova.bpm.engine.test.ProcessEngineRule#apply("
                    + "org.junit.runners.model.Statement,org.junit.runner.Description)",
            "org.finos.fluxnova.bpm.engine.test.ProcessEngineRule#starting(org.junit.runner.Description)",
            "org.finos.fluxnova.bpm.engine.test.ProcessEngineRule#finished(org.junit.runner.Description)");

    private static ApiComparison api;
    private static List<String> types;

    @BeforeAll
    static void load() throws IOException {
        api = new ApiComparison();
        TreeSet<String> all = new TreeSet<>(ApiComparison.handwrittenTypes());
        all.addAll(ApiComparison.sourceTypes(
                Path.of("..", "fluxnova-bridge-plugin", "src", "main", "java"), "org.finos.fluxnova.bpm.engine.test"));
        types = List.copyOf(all);
        assertThat(types).as("the hand-written types of the comparison").isNotEmpty();
    }

    @AfterAll
    static void close() throws IOException {
        api.close();
    }

    @Test
    void everyFluxnovaMemberExists() throws IOException {
        List<String> problems = new ArrayList<>();
        for (String type : types) {
            ClassNode foreign = foreign(type, problems);
            ClassNode bridge = bridge(type, problems);
            if (foreign != null && bridge != null) {
                for (String member : api.missingInBridge(foreign, bridge)) {
                    problems.add("Fluxnova member missing in the bridge: " + member);
                }
            }
        }
        assertThat(problems)
                .as("%d hand-written types compared with the Fluxnova 3.1.1 jars", types.size())
                .isEmpty();
        assertThat(api.typesCompared()).as("types fully compared").isEqualTo(TYPES_COMPARED);
        assertThat(api.requiredMembersChecked())
                .as("referenced or closure-required members checked")
                .isEqualTo(REQUIRED_MEMBERS_CHECKED);
    }

    @Test
    void noMemberFluxnovaLacks() throws IOException {
        List<String> problems = new ArrayList<>();
        Set<String> admitted = new TreeSet<>();
        for (String type : types) {
            ClassNode foreign = foreign(type, problems);
            ClassNode bridge = bridge(type, problems);
            if (foreign != null && bridge != null) {
                for (String member : api.extraInBridge(foreign, bridge, INFRASTRUCTURE, admitted)) {
                    problems.add("bridge member that Fluxnova 3.1.1 lacks: " + member);
                }
            }
        }
        assertThat(problems)
                .as("%d hand-written types compared with the Fluxnova 3.1.1 jars", types.size())
                .isEmpty();
        assertThat(admitted)
                .as("the pinned infrastructure members, each still in use")
                .isEqualTo(INFRASTRUCTURE);
    }

    @Test
    void everyComparedMemberHasTheModifiersAndExceptionsOfFluxnova() throws IOException {
        List<String> problems = new ArrayList<>();
        for (String type : types) {
            ClassNode foreign = foreign(type, problems);
            ClassNode bridge = bridge(type, problems);
            if (foreign != null && bridge != null) {
                for (String mismatch : ApiComparison.typeMismatches(foreign, bridge)) {
                    problems.add("type kind, abstract, final or visibility differ from Fluxnova 3.1.1: " + mismatch);
                }
                for (String member : api.modifierMismatches(foreign, bridge)) {
                    problems.add("access, abstract, final or throws differ from Fluxnova 3.1.1: " + member);
                }
            }
        }
        assertThat(problems)
                .as("%d hand-written types compared with the Fluxnova 3.1.1 jars", types.size())
                .isEmpty();
    }

    @Test
    void everyFluxnovaSupertypeInTheBridgeIsKept() throws IOException {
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
        assertThat(problems)
                .as("Fluxnova supertypes the bridge types lack, over %d types", types.size())
                .isEmpty();
    }

    private static ClassNode foreign(String type, List<String> problems) throws IOException {
        ClassNode node = api.foreign(type);
        if (node == null && !problems.contains("not in the Fluxnova jars: " + type)) {
            problems.add("not in the Fluxnova jars: " + type);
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
