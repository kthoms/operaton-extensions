/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Class guard for "no hard dependency on Micrometer": no class of the plugin outside the {@code metrics} package
 * refers to a Micrometer type, so the plugin loads and runs on an engine without Micrometer on the classpath.
 */
class NoMicrometerOutsideTheMetricsPackageTest {

    @Test
    void onlyTheMetricsPackageReferencesMicrometer() throws IOException {
        Path classes = Paths.get(SlaDeadlinesPlugin.class
                .getProtectionDomain()
                .getCodeSource()
                .getLocation()
                .getPath());
        Path root = classes.resolve("io/github/kthoms/operaton/plugin/sladeadlines");
        List<Path> files;
        try (Stream<Path> walk = Files.walk(root)) {
            files = walk.filter(p -> p.toString().endsWith(".class")).toList();
        }

        assertThat(files).as("the plugin's classes").hasSizeGreaterThan(10);
        for (Path file : files) {
            String content = new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1);
            boolean inMetrics = root.relativize(file).startsWith("metrics");
            assertThat(content.contains("io/micrometer"))
                    .as("%s refers to Micrometer", root.relativize(file))
                    .isEqualTo(inMetrics && file.getFileName().toString().equals("MicrometerSlaBreachListener.class"));
        }
    }
}
