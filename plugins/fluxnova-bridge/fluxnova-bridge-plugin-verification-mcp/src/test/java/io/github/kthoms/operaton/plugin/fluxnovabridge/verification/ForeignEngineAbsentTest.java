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
 * The verification modules carry the released Fluxnova extensions with the foreign engine excluded: the engine
 * classes they load are the bridge's.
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
        // "fluxnova-engine-" alone would also match this family's own released plugin jars
        // (fluxnova-engine-plugins-ai-mcp-server/-start-event): only the real engine artifact starts with a version
        assertThat(jars)
                .noneMatch(jar -> jar.matches("fluxnova-engine-\\d.*\\.jar")
                        || jar.matches("fluxnova-engine-dmn-\\d.*\\.jar")
                        || jar.matches("fluxnova-engine-spring-\\d.*\\.jar")
                        || jar.matches("fluxnova-engine-feel-.*\\.jar")
                        || jar.startsWith("fluxnova-bpm-junit5")
                        || jar.startsWith("fluxnova-bpm-spring-boot-starter"));
    }
}
