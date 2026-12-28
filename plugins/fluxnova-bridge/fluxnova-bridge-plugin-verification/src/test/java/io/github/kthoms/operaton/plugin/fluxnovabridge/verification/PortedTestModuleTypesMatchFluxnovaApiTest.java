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
 * The {@code org.finos.fluxnova.bpm.engine.test.**} types that {@code fluxnova-bridge-plugin-test} ships
 * ({@code junit5.ProcessEngineExtension} of {@code fluxnova-bpm-junit5}, {@code mock.Mocks} of
 * {@code fluxnova-engine}) against the same types of the Fluxnova 3.1.1 jars, in both directions. Code that uses
 * these members calls them directly, so one the bridge lacks is a {@code NoSuchMethodError} there.
 *
 * <p>As in {@code PortedTypesMatchFluxnovaApiTest}, {@code everyFluxnovaMemberExists} checks the members the
 * generator's closure rule requires (those {@code foreign-references.txt} names, and for a type named there the
 * members whose signature uses only declared types); the pinned counts fail when that set shrinks or grows.
 */
class PortedTestModuleTypesMatchFluxnovaApiTest {

    private static final int TYPES_COMPARED = 2;

    private static final int REQUIRED_MEMBERS_CHECKED = 73;

    /**
     * Pinned: the bridge infrastructure members of these foreign types that {@code noMemberFluxnovaLacks} admits
     * although Fluxnova lacks them and they follow neither the {@code bridge*} naming nor the facade-marker
     * constructor convention. An entry no type uses any more fails the test too.
     */
    private static final Set<String> INFRASTRUCTURE = Set.of();

    private static ApiComparison api;
    private static List<String> types;

    @BeforeAll
    static void load() throws IOException {
        api = new ApiComparison();
        types = ApiComparison.sourceTypes(
                Path.of("..", "fluxnova-bridge-plugin-test", "src", "main", "java"),
                "org.finos.fluxnova.bpm.engine.test");
        assertThat(types).as("types of fluxnova-bridge-plugin-test").isNotEmpty();
    }

    @AfterAll
    static void close() throws IOException {
        api.close();
    }

    @Test
    void everyFluxnovaMemberExists() throws IOException {
        List<String> problems = new ArrayList<>();
        for (String type : types) {
            ClassNode foreign = api.foreign(type);
            ClassNode bridge = api.bridge(type);
            if (foreign == null || bridge == null) {
                problems.add("missing: " + type + " (Fluxnova jars: " + (foreign != null) + ", bridge: "
                        + (bridge != null) + ")");
                continue;
            }
            for (String member : api.missingInBridge(foreign, bridge)) {
                problems.add("Fluxnova member missing in the bridge: " + member);
            }
        }
        assertThat(problems).as("test module types %s", types).isEmpty();
        assertThat(api.typesCompared()).as("types fully compared").isEqualTo(TYPES_COMPARED);
        assertThat(api.requiredMembersChecked()).as("required members checked").isEqualTo(REQUIRED_MEMBERS_CHECKED);
    }

    @Test
    void noMemberFluxnovaLacks() throws IOException {
        List<String> problems = new ArrayList<>();
        Set<String> admitted = new TreeSet<>();
        for (String type : types) {
            ClassNode foreign = api.foreign(type);
            ClassNode bridge = api.bridge(type);
            if (foreign == null || bridge == null) {
                problems.add("missing: " + type);
                continue;
            }
            for (String member : api.extraInBridge(foreign, bridge, INFRASTRUCTURE, admitted)) {
                problems.add("bridge member that Fluxnova 3.1.1 lacks: " + member);
            }
        }
        assertThat(problems).as("test module types %s", types).isEmpty();
        assertThat(admitted)
                .as("the pinned infrastructure members, each still in use")
                .isEqualTo(INFRASTRUCTURE);
    }

    @Test
    void everyComparedMemberHasTheModifiersAndExceptionsOfFluxnova() throws IOException {
        List<String> problems = new ArrayList<>();
        for (String type : types) {
            ClassNode foreign = api.foreign(type);
            ClassNode bridge = api.bridge(type);
            if (foreign == null || bridge == null) {
                problems.add("missing: " + type);
                continue;
            }
            for (String mismatch : ApiComparison.typeMismatches(foreign, bridge)) {
                problems.add("type kind, abstract, final or visibility differ from Fluxnova 3.1.1: " + mismatch);
            }
            for (String member : api.modifierMismatches(foreign, bridge)) {
                problems.add("access, abstract, final or throws differ from Fluxnova 3.1.1: " + member);
            }
        }
        assertThat(problems).as("test module types %s", types).isEmpty();
    }
}
