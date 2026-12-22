/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.client.javarest;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** The constants cannot drift from what the build pins and what the manifest declares (CLI-10). */
class CompatibilityConstantsTest {

    private static final Path MODULE = Path.of("").toAbsolutePath();
    private static final Path EXTENSION_YML = MODULE.resolveSibling("extension.yml");

    @Test
    void restApiVersionIsThePinOfThePom() throws IOException {
        Properties pins = new Properties();
        try (InputStream in = getClass().getResourceAsStream("/pins.properties")) {
            assertThat(in).as("pins.properties, filtered by Maven").isNotNull();
            pins.load(in);
        }
        assertThat(pins.getProperty("operaton-rest-api.version"))
                .as("operaton-rest-api.version of pom.xml")
                .matches("\\d+\\.\\d+\\.\\d+")
                .isEqualTo(OperatonRestApi.REST_API_VERSION);
    }

    @Test
    void restApiVersionIsTheVersionOfTheDocumentTheClientIsGeneratedFrom() throws IOException {
        Path document = MODULE.resolve("target/openapi/openapi.json");
        assertThat(document).as("the unpacked OpenAPI document").exists();
        String version = new ObjectMapper()
                .readTree(document.toFile())
                .path("info")
                .path("version")
                .asText();
        assertThat(version).isEqualTo(OperatonRestApi.REST_API_VERSION);
    }

    @Test
    void compatibleMinorsAreTheCompatibilityOfExtensionYml() throws IOException {
        String manifest = Files.readString(EXTENSION_YML);
        Matcher matcher =
                Pattern.compile("(?m)^compatibility:\\s*\\[([^\\]]*)\\]\\s*$").matcher(manifest);
        assertThat(matcher.find()).as("compatibility in " + EXTENSION_YML).isTrue();
        List<String> declared =
                Arrays.stream(matcher.group(1).split(",")).map(String::trim).toList();
        assertThat(OperatonRestApi.COMPATIBLE_OPERATON_MINORS).containsExactlyElementsOf(declared);
    }

    @Test
    void everyCompatibleMinorHasAnEntryOfTheCompatibilityMatrix() {
        Path compatibility = MODULE.getParent().getParent().getParent().resolve("compatibility");
        for (String minor : OperatonRestApi.COMPATIBLE_OPERATON_MINORS) {
            assertThat(compatibility.resolve("operaton-" + minor + "/pom.xml"))
                    .as("compatibility/operaton-" + minor)
                    .exists();
        }
    }
}
