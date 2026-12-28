/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * This module carries released Fluxnova artifacts at test scope (fluxnova-dmn-junit5, fluxnova-engine-plugin-connect,
 * fluxnova-engine-plugin-spin) with the Enforcer's ban-foreign-engine rule skipped (fluxnova.ban.skip=true) so those
 * named exceptions can be present. This is the fallback guard that rule normally provides: the engine classes this
 * module runs are still the bridge's, and the real engine jars are not pulled in alongside the named exceptions.
 */
class ForeignEngineAbsentTest {

    private static final Pattern BRIDGE_JAR = Pattern.compile("fluxnova-bridge-plugin-\\d.*\\.jar");

    @Test
    void foreignEngineClassesComeFromTheBridge() throws ClassNotFoundException, URISyntaxException {
        Class<?> engineClass = Class.forName("org.finos.fluxnova.bpm.engine.impl.ProcessEngineImpl");
        Path source = Path.of(
                engineClass.getProtectionDomain().getCodeSource().getLocation().toURI());

        // the bridge jar (installed) or the bridge module's classes (reactor build)
        boolean fromBridge = BRIDGE_JAR.matcher(source.getFileName().toString()).matches()
                || source.endsWith(Path.of("fluxnova-bridge-plugin", "target", "classes"));
        assertThat(fromBridge).as("ProcessEngineImpl comes from %s", source).isTrue();

        List<String> jars = Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
                .map(entry -> new File(entry).getName())
                .toList();
        // the property must really list the test classpath, or the assertion below proves nothing
        assertThat(jars).anyMatch(jar -> jar.startsWith("junit-jupiter-api"));
        // this module's own named exceptions (fluxnova-dmn-junit5, fluxnova-engine-plugin-connect/-spin) are
        // expected and excluded from this check; "fluxnova-engine-" alone would also match them
        assertThat(jars)
                .noneMatch(jar -> jar.matches("fluxnova-engine-\\d.*\\.jar")
                        || jar.matches("fluxnova-engine-dmn-\\d.*\\.jar")
                        || jar.matches("fluxnova-engine-spring-\\d.*\\.jar")
                        || jar.matches("fluxnova-engine-feel-.*\\.jar")
                        || jar.startsWith("fluxnova-bpm-junit5")
                        || jar.startsWith("fluxnova-bpm-spring-boot-starter"));
    }
}
