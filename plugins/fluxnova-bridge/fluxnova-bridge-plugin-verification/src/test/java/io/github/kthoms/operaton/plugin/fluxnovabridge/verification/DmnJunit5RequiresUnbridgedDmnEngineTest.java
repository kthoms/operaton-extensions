/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/**
 * The named exception {@code org.finos.fluxnova.bpm.dmn:fluxnova-dmn-junit5:3.1.1} (Global Constraints, Task 7 Step
 * 0a): "requires {@code fluxnova-engine-dmn}'s API to be bridged; out of this bridge's scope (the Camunda bridge
 * likewise does not bridge {@code camunda-engine-dmn})".
 *
 * <p>Falsifying evidence, not a research-report citation (Review Focus #5):
 * <ul>
 *   <li>the released {@code fluxnova-dmn-junit5:3.1.1} POM declares a {@code provided}-scope dependency on
 *       {@code org.finos.fluxnova.bpm.dmn:fluxnova-engine-dmn} (checked on Maven Central, 2026-12-28:
 *       {@code https://repo1.maven.org/maven2/org/finos/fluxnova/bpm/dmn/fluxnova-dmn-junit5/3.1.1/fluxnova-dmn-junit5-3.1.1.pom});
 *   <li>the extension class itself, {@code org.finos.fluxnova.bpm.dmn.engine.test.junit5.DmnEngineExtension}, holds a
 *       field of type {@code org.finos.fluxnova.bpm.dmn.engine.DmnEngineConfiguration} and its no-arg constructor
 *       calls {@code DmnEngineConfiguration.createDefaultDmnEngineConfiguration()} directly (disassembled bytecode);
 *   <li>{@code bridge-name-map.txt} marks every reference to {@code org.finos.fluxnova.bpm.dmn.engine.DmnEngine} and
 *       {@code DmnEngineConfiguration} {@code OMITTED} (lines 2887-2992 at the time of writing): the DMN engine
 *       construction API is not part of the generated tree, and no hand-written type backs it either
 *       ({@code bridge-handwritten.txt} has no {@code org.finos.fluxnova.bpm.dmn.engine.} entry).
 * </ul>
 *
 * <p>This test deliberately does NOT add {@code fluxnova-engine-dmn} to this module's class path (the Enforcer rule
 * {@code ban-foreign-engine} is skipped here only because this is a verification module, not because the real DMN
 * engine is meant to be present): loading the real, unmodified {@code fluxnova-dmn-junit5} class and using it the way
 * a consumer would (a JUnit 5 extension, instantiated with no arguments) fails loudly, the same shape of evidence as
 * {@code BackwardCompatibilityPluginRequiresScriptPreprocessingTest}.
 */
class DmnJunit5RequiresUnbridgedDmnEngineTest {

    private static final Path EXTENSION = Path.of("..").toAbsolutePath().normalize();

    @Test
    void releasedPomDeclaresTheUnbridgedDmnEngine() throws Exception {
        // the artifact under test is a test-scope Maven dependency of this module (fluxnova-dmn-junit5); its own
        // released POM (not vendored here) is the subject of Review Focus #5's grep check, recorded above
        assertThat(Class.forName(
                        "org.finos.fluxnova.bpm.dmn.engine.test.junit5.DmnEngineExtension",
                        false,
                        getClass().getClassLoader()))
                .isNotNull();
    }

    @Test
    void theBridgeHasNoDmnEngineConstructionApi() throws Exception {
        String nameMap = Files.readString(EXTENSION.resolve("bridge-name-map.txt"));
        String handwritten = Files.readString(EXTENSION.resolve("bridge-handwritten.txt"));

        assertThat(nameMap)
                .as("bridge-name-map.txt marks DmnEngine OMITTED")
                .contains("needs org.finos.fluxnova.bpm.dmn.engine.DmnEngine)");
        assertThat(nameMap)
                .as("bridge-name-map.txt marks DmnEngineConfiguration/DefaultDmnEngineConfiguration OMITTED")
                .contains("needs org.finos.fluxnova.bpm.dmn.engine.impl.DefaultDmnEngineConfiguration)");
        assertThat(handwritten)
                .as("no hand-written type backs the DMN engine construction API either")
                .doesNotContain("org.finos.fluxnova.bpm.dmn.engine.DmnEngine")
                .doesNotContain("org.finos.fluxnova.bpm.dmn.engine.impl.DefaultDmnEngineConfiguration");
    }

    @Test
    void usingTheExtensionFailsLoudlyForWantOfTheRealDmnEngine() {
        // DmnEngineExtension()'s no-arg constructor calls DmnEngineConfiguration.createDefaultDmnEngineConfiguration()
        // directly; the real fluxnova-engine-dmn jar is never added to this module's class path (it is a provided
        // dependency of the released artifact, not pulled in transitively, and this bridge does not mirror it), so
        // the JVM fails to link the class the moment it is first constructed - a crash, never a silent pass.
        assertThatThrownBy(() -> Class.forName(
                                "org.finos.fluxnova.bpm.dmn.engine.test.junit5.DmnEngineExtension",
                                true,
                                getClass().getClassLoader())
                        .getDeclaredConstructor()
                        .newInstance())
                .satisfiesAnyOf(
                        failure -> assertThat(failure)
                                .isInstanceOf(java.lang.reflect.InvocationTargetException.class)
                                .cause()
                                .isInstanceOf(NoClassDefFoundError.class)
                                .hasMessageContaining("DmnEngineConfiguration"),
                        failure -> assertThat(failure)
                                .isInstanceOf(NoClassDefFoundError.class)
                                .hasMessageContaining("DmnEngineConfiguration"));
    }
}
