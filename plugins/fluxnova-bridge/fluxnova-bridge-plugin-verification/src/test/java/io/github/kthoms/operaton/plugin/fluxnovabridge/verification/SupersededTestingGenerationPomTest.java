/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.xpath.XPath;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathExpressionException;
import javax.xml.xpath.XPathFactory;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Node;
import org.xml.sax.SAXException;

/**
 * The except line for {@code org.finos.fluxnova.bpm.test:fluxnova-bpm-testing:1.0.1} ({@code verified-extensions.txt})
 * claims it "targets fluxnova-engine 2.0.1 ... confirmed from the released POM's parent
 * fluxnova-bpm-testing-parent:1.0.1 -> fluxnova-parent:2.0.1 ... a different platform generation than the 3.1.1 this
 * bridge mirrors". This resolves the two real, released POMs (copied by this module's {@code
 * generator-input}-sibling execution {@code superseded-testing-pom}, from Maven Central through the build's own
 * repositories, never hand-copied) and asserts the parent chain the except line names, instead of trusting the
 * research report's prose alone.
 */
class SupersededTestingGenerationPomTest {

    private static final Path POMS = Path.of("target", "superseded-testing-pom");

    @Test
    void fluxnovaBpmTesting101sParentIsFluxnovaBpmTestingParent101() throws Exception {
        Document pom = parse(POMS.resolve("fluxnova-bpm-testing-1.0.1.pom"));

        assertThat(childText(pom, "/project/parent/groupId")).isEqualTo("org.finos.fluxnova.bpm.test");
        assertThat(childText(pom, "/project/parent/artifactId")).isEqualTo("fluxnova-bpm-testing-parent");
        assertThat(childText(pom, "/project/parent/version")).isEqualTo("1.0.1");
        assertThat(childText(pom, "/project/artifactId")).isEqualTo("fluxnova-bpm-testing");
    }

    @Test
    void fluxnovaBpmTestingParent101sParentIsFluxnovaParent201() throws Exception {
        Document pom = parse(POMS.resolve("fluxnova-bpm-testing-parent-1.0.1.pom"));

        assertThat(childText(pom, "/project/parent/groupId")).isEqualTo("org.finos.fluxnova.bpm");
        assertThat(childText(pom, "/project/parent/artifactId")).isEqualTo("fluxnova-parent");
        assertThat(childText(pom, "/project/parent/version"))
                .as("a different platform generation than the 3.1.1 this bridge mirrors")
                .isEqualTo("2.0.1");
        assertThat(childText(pom, "/project/artifactId")).isEqualTo("fluxnova-bpm-testing-parent");
        assertThat(childText(pom, "/project/version")).isEqualTo("1.0.1");
    }

    private static String childText(Document pom, String xpathExpression) throws XPathExpressionException {
        XPath xpath = XPathFactory.newInstance().newXPath();
        Node node = (Node) xpath.evaluate(xpathExpression, pom, XPathConstants.NODE);
        assertThat(node).as("%s in %s", xpathExpression, pom.getDocumentURI()).isNotNull();
        return node.getTextContent().strip();
    }

    private static Document parse(Path pomFile) throws IOException, ParserConfigurationException, SAXException {
        assertThat(Files.isRegularFile(pomFile))
                .as(
                        "%s (copied by the superseded-testing-pom execution of the maven-dependency-plugin from Maven"
                                + " Central; run 'mvn generate-test-resources' first if missing)",
                        pomFile)
                .isTrue();
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        try (InputStream in = Files.newInputStream(pomFile)) {
            return factory.newDocumentBuilder().parse(in);
        }
    }
}
