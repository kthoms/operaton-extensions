/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.camundabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * Fixtures for {@link ApiComparison}: a member the bridge adds is reported whatever types its signature names unless
 * it follows an infrastructure convention or is pinned, and a member both sides have is reported when its access,
 * {@code abstract}, {@code final} or declared exceptions differ.
 */
class ApiComparisonTest {

    /** A type foreign-references.txt names, so the comparison requires its members (as the closure rule does). */
    private static final String REFERENCED = "org/camunda/bpm/engine/impl/cfg/ProcessEngineConfigurationImpl";

    private static final String DISPLAY = REFERENCED.replace('/', '.');

    private static ApiComparison api;

    @BeforeAll
    static void load() throws IOException {
        api = new ApiComparison();
    }

    @AfterAll
    static void close() throws IOException {
        api.close();
    }

    @Test
    void aStrayMemberNamingAnOperatonTypeIsReported() {
        ClassNode bridge = type();
        bridge.methods.add(method(Opcodes.ACC_PUBLIC, "stray", "(Lorg/operaton/bpm/engine/ProcessEngine;)V"));
        Set<String> admitted = new TreeSet<>();

        assertThat(api.extraInBridge(type(), bridge, Set.of(), admitted))
                .containsExactly(DISPLAY + "#stray(org.operaton.bpm.engine.ProcessEngine)");
        assertThat(admitted).isEmpty();
    }

    @Test
    void aStrayFieldAndMethodNamingABridgeTypeAreReported() {
        ClassNode bridge = type();
        bridge.fields.add(new FieldNode(
                Opcodes.ACC_PROTECTED,
                "strayField",
                "Lio/github/kthoms/operaton/plugin/camundabridge/core/Bridge;",
                null,
                null));
        bridge.methods.add(method(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                "strayMethod",
                "()Lio/github/kthoms/operaton/plugin/camundabridge/core/Bridge;"));

        assertThat(api.extraInBridge(type(), bridge, Set.of(), new TreeSet<>()))
                .containsExactlyInAnyOrder(DISPLAY + "#strayField", DISPLAY + "#strayMethod() [static]");
    }

    @Test
    void aPinnedMemberAndTheTwoConventionsAreAdmitted() {
        ClassNode bridge = type();
        bridge.methods.add(method(
                Opcodes.ACC_PUBLIC, "unwrap", "()Lorg/operaton/bpm/engine/impl/cfg/ProcessEngineConfigurationImpl;"));
        bridge.methods.add(method(
                Opcodes.ACC_PROTECTED,
                "<init>",
                "(Lio/github/kthoms/operaton/plugin/camundabridge/core/FacadeConstruction;)V"));
        bridge.methods.add(method(Opcodes.ACC_PROTECTED, "bridgeHelper", "()V"));
        Set<String> admitted = new TreeSet<>();

        assertThat(api.extraInBridge(type(), bridge, Set.of(DISPLAY + "#unwrap()"), admitted))
                .isEmpty();
        assertThat(admitted).containsExactly(DISPLAY + "#unwrap()");
    }

    @Test
    void aConstructorNamingAnOperatonTypeWithoutTheFacadeMarkerIsReported() {
        ClassNode bridge = type();
        bridge.methods.add(method(
                Opcodes.ACC_PUBLIC, "<init>", "(Lorg/operaton/bpm/engine/impl/cfg/ProcessEngineConfigurationImpl;)V"));

        assertThat(api.extraInBridge(type(), bridge, Set.of(), new TreeSet<>()))
                .containsExactly(DISPLAY + "#<init>(org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl)");
    }

    @Test
    void narrowedAccessFinalAbstractAndDroppedThrowsAreReported() {
        ClassNode foreign = type();
        MethodNode open = method(Opcodes.ACC_PUBLIC, "fixtureOpen", "()V");
        open.exceptions.add("java/io/IOException");
        foreign.methods.add(open);
        foreign.methods.add(method(Opcodes.ACC_PROTECTED, "fixtureHook", "()V"));
        foreign.methods.add(method(Opcodes.ACC_PUBLIC, "fixtureSame", "()V"));
        foreign.fields.add(new FieldNode(Opcodes.ACC_PROTECTED, "fixtureField", "I", null, null));
        ClassNode bridge = type();
        bridge.methods.add(method(Opcodes.ACC_PROTECTED | Opcodes.ACC_FINAL, "fixtureOpen", "()V"));
        bridge.methods.add(method(Opcodes.ACC_PROTECTED | Opcodes.ACC_ABSTRACT, "fixtureHook", "()V"));
        bridge.methods.add(method(Opcodes.ACC_PUBLIC, "fixtureSame", "()V"));
        bridge.fields.add(new FieldNode(Opcodes.ACC_PROTECTED | Opcodes.ACC_FINAL, "fixtureField", "I", null, null));

        assertThat(api.modifierMismatches(foreign, bridge))
                .containsExactlyInAnyOrder(
                        DISPLAY
                                + "#fixtureOpen(): Camunda [public throws java/io/IOException], bridge [protected"
                                + " final]",
                        DISPLAY + "#fixtureHook(): Camunda [protected], bridge [protected abstract]",
                        DISPLAY + "#fixtureField: Camunda [protected], bridge [protected final]");
    }

    @Test
    void aTypeOfAnotherKindAbstractnessFinalityOrVisibilityIsReported() {
        ClassNode foreign = type();
        assertThat(ApiComparison.typeMismatches(foreign, type())).isEmpty();

        ClassNode interfaceType = type();
        interfaceType.access = Opcodes.ACC_PUBLIC | Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT;
        ClassNode finalType = type();
        finalType.access = Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL;
        ClassNode abstractType = type();
        abstractType.access = Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT;
        ClassNode enumType = type();
        enumType.access = Opcodes.ACC_PUBLIC | Opcodes.ACC_ENUM | Opcodes.ACC_FINAL;
        ClassNode packageType = type();
        packageType.access = 0;
        ClassNode protectedNested = type();
        protectedNested.innerClasses.add(new org.objectweb.asm.tree.InnerClassNode(
                REFERENCED, "java/lang/Object", "Nested", Opcodes.ACC_PROTECTED | Opcodes.ACC_STATIC));

        assertThat(ApiComparison.typeMismatches(foreign, interfaceType))
                .containsExactly(DISPLAY + ": Camunda [public class], bridge [public interface]");
        assertThat(ApiComparison.typeMismatches(foreign, finalType))
                .containsExactly(DISPLAY + ": Camunda [public class], bridge [public class final]");
        assertThat(ApiComparison.typeMismatches(foreign, abstractType))
                .containsExactly(DISPLAY + ": Camunda [public class], bridge [public class abstract]");
        assertThat(ApiComparison.typeMismatches(foreign, enumType))
                .containsExactly(DISPLAY + ": Camunda [public class], bridge [public enum final]");
        assertThat(ApiComparison.typeMismatches(foreign, packageType))
                .containsExactly(DISPLAY + ": Camunda [public class], bridge [package class]");
        assertThat(ApiComparison.typeMismatches(foreign, protectedNested))
                .containsExactly(DISPLAY + ": Camunda [public class], bridge [protected class]");
    }

    private static ClassNode type() {
        ClassNode node = new ClassNode();
        node.version = Opcodes.V17;
        node.access = Opcodes.ACC_PUBLIC;
        node.name = REFERENCED;
        node.superName = "java/lang/Object";
        return node;
    }

    private static MethodNode method(int access, String name, String desc) {
        return new MethodNode(access, name, desc, null, null);
    }
}
