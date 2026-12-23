/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.verification;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

/**
 * The compatibility claim is exactly what is verified: the README's list, {@code verified-extensions.txt}, the
 * CIB seven Community Hub artifacts and versions the verification modules depend on (through the version properties of
 * the aggregator POM) and the existing {@code *VerificationTest} classes agree, line by line; an {@code except} line
 * is in the README with its reason, and "Not supported: none" is there only when there is none.
 */
class ReadmeClaimMatchesVerificationTest {

    private static final Path EXTENSION = Path.of("..").toAbsolutePath().normalize();

    private static final String CLAIM = "Compatible with all Java extensions of the CIB seven Community Hub";

    private static final Pattern LIST_LINE =
            Pattern.compile("^(?<gav>[^:\\s]+:[^:\\s]+:[^:\\s]+) (?<test>\\w+VerificationTest)$");

    private static final Pattern EXCEPT_LINE = Pattern.compile("^except (?<ga>[^:\\s]+:[^:\\s]+) (?<reason>\\S.*)$");

    private static final Pattern README_ITEM =
            Pattern.compile("^- `(?<gav>[^`]+)` \\(`(?<test>\\w+VerificationTest)`\\)$");

    private static final Pattern CHECK_DATE =
            Pattern.compile("checked on (\\d{4}-\\d{2}-\\d{2}) on Operaton 2\\.0, 2\\.1 and\\s+2\\.2");

    /** The groupId prefix of the Hub's released extensions. */
    private static final String HUB_GROUP = "org.cibseven.community";

    @Test
    void readmeListEqualsVerifiedExtensionsFile() throws IOException {
        Map<String, String> fromFile = verifiedLines().listed();
        Map<String, String> fromReadme = readmeList();

        assertThat(fromFile).isNotEmpty();
        assertThat(fromReadme).isEqualTo(fromFile);
    }

    @Test
    void listedVersionsAreTheVersionsTheVerificationModulesUse()
            throws IOException, ParserConfigurationException, SAXException {
        assertThat(new TreeSet<>(verifiedLines().listed().keySet())).isEqualTo(hubDependenciesOfVerificationModules());
    }

    @Test
    void everyListedVerificationTestClassExistsAndEveryOneIsListed() throws IOException {
        TreeSet<String> existing = new TreeSet<>();
        try (Stream<Path> modules = Files.list(EXTENSION)) {
            for (Path module : modules.filter(
                            p -> p.getFileName().toString().startsWith("cibseven-bridge-plugin-verification-"))
                    .toList()) {
                Path tests = module.resolve("src/test/java");
                if (!Files.isDirectory(tests)) {
                    continue;
                }
                try (Stream<Path> files = Files.walk(tests)) {
                    files.map(p -> p.getFileName().toString())
                            .filter(n -> n.endsWith("VerificationTest.java"))
                            .forEach(n -> existing.add(n.substring(0, n.length() - ".java".length())));
                }
            }
        }
        TreeSet<String> listed = new TreeSet<>(verifiedLines().listed().values());

        assertThat(existing).isNotEmpty();
        assertThat(listed).isEqualTo(existing);
    }

    @Test
    void readmeStatesTheClaimTheCheckDateAndTheExceptions() throws IOException {
        String readme = compatibilitySection();
        VerifiedFile verified = verifiedLines();

        assertThat(readme).contains(CLAIM);
        Matcher date = CHECK_DATE.matcher(readme);
        assertThat(date.find())
                .as("'checked on <yyyy-MM-dd> on Operaton 2.0, 2.1 and 2.2' in the README")
                .isTrue();
        for (Map.Entry<String, String> except : verified.excepts().entrySet()) {
            assertThat(readme).contains("except " + except.getKey() + ": " + except.getValue());
        }
        if (verified.excepts().isEmpty()) {
            assertThat(readme).contains("Not supported: none.");
            assertThat(readme).doesNotContainPattern("\\n- except ");
        } else {
            assertThat(readme).doesNotContain("Not supported: none");
        }
        String shortDescription = Files.readString(EXTENSION.resolve("extension.yml"), StandardCharsets.UTF_8);
        assertThat(shortDescription).contains("shortDescription: \"" + CLAIM);
        for (Map.Entry<String, String> except : verified.excepts().entrySet()) {
            assertThat(shortDescription).contains("except " + except.getKey() + ": " + except.getValue());
        }
    }

    @Test
    void theCheckRejectsADriftedListLine() {
        Map<String, String> file = Map.of("g:a:1.0.0", "AVerificationTest");
        Map<String, String> drifted = Map.of("g:a:1.0.1", "AVerificationTest");

        assertThat(drifted).isNotEqualTo(file);
        assertThat(LIST_LINE.matcher("g:a:1.0.0 AVerificationTest").matches()).isTrue();
        assertThat(LIST_LINE.matcher("g:a AVerificationTest").matches()).isFalse();
        assertThat(EXCEPT_LINE.matcher("except g:a").matches()).isFalse();
        assertThat(EXCEPT_LINE.matcher("except g:a it fails on 2.0").matches()).isTrue();
    }

    private record VerifiedFile(Map<String, String> listed, Map<String, String> excepts) {}

    private static VerifiedFile verifiedLines() throws IOException {
        Map<String, String> listed = new TreeMap<>();
        Map<String, String> excepts = new TreeMap<>();
        for (String raw : Files.readAllLines(EXTENSION.resolve("verified-extensions.txt"), StandardCharsets.UTF_8)) {
            String line = raw.strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            Matcher entry = LIST_LINE.matcher(line);
            Matcher except = EXCEPT_LINE.matcher(line);
            if (entry.matches()) {
                assertThat(listed.put(entry.group("gav"), entry.group("test")))
                        .as("duplicate line for %s", entry.group("gav"))
                        .isNull();
            } else if (except.matches()) {
                assertThat(excepts.put(except.group("ga"), except.group("reason")))
                        .as("duplicate except line for %s", except.group("ga"))
                        .isNull();
            } else {
                throw new AssertionError("verified-extensions.txt: not 'groupId:artifactId:version <Test>' and not"
                        + " 'except <groupId:artifactId> <reason>': " + line);
            }
        }
        return new VerifiedFile(listed, excepts);
    }

    private static String compatibilitySection() throws IOException {
        String readme = Files.readString(EXTENSION.resolve("README.md"), StandardCharsets.UTF_8);
        int start = readme.indexOf("\n## Compatibility\n");
        assertThat(start).as("'## Compatibility' in the README").isNotNegative();
        int end = readme.indexOf("\n## ", start + 1);
        assertThat(end).as("a section after '## Compatibility'").isGreaterThan(start);
        return readme.substring(start, end);
    }

    private static Map<String, String> readmeList() throws IOException {
        String section = compatibilitySection();
        int begin = section.indexOf("<!-- verified-extensions:begin");
        int end = section.indexOf("<!-- verified-extensions:end -->");
        assertThat(begin).as("the list's begin marker").isNotNegative();
        assertThat(end).as("the list's end marker").isGreaterThan(begin);
        Map<String, String> list = new TreeMap<>();
        List<String> lines = new ArrayList<>(
                section.substring(section.indexOf('\n', begin) + 1, end).lines().toList());
        for (String line : lines) {
            if (line.isBlank()) {
                continue;
            }
            Matcher item = README_ITEM.matcher(line.strip());
            assertThat(item.matches()).as("README list line: %s", line).isTrue();
            assertThat(list.put(item.group("gav"), item.group("test")))
                    .as("duplicate README line for %s", item.group("gav"))
                    .isNull();
        }
        return list;
    }

    /** Every Hub artifact (groupId org.cibseven.community*) the verification modules depend on, as groupId:artifactId:version. */
    private static TreeSet<String> hubDependenciesOfVerificationModules()
            throws IOException, ParserConfigurationException, SAXException {
        Map<String, String> properties = properties(parse(EXTENSION.resolve("pom.xml")));
        TreeSet<String> found = new TreeSet<>();
        try (Stream<Path> modules = Files.list(EXTENSION)) {
            for (Path module : modules.filter(
                            p -> p.getFileName().toString().startsWith("cibseven-bridge-plugin-verification-"))
                    .sorted()
                    .toList()) {
                Document pom = parse(module.resolve("pom.xml"));
                NodeList dependencies = pom.getElementsByTagName("dependency");
                for (int i = 0; i < dependencies.getLength(); i++) {
                    Element dependency = (Element) dependencies.item(i);
                    String group = child(dependency, "groupId");
                    if (group == null || !(group.equals(HUB_GROUP) || group.startsWith(HUB_GROUP + "."))) {
                        continue;
                    }
                    String version = child(dependency, "version");
                    assertThat(version)
                            .as("version of %s in %s", child(dependency, "artifactId"), module)
                            .isNotNull();
                    Matcher property = Pattern.compile("^\\$\\{(.+)}$").matcher(version);
                    if (property.matches()) {
                        String resolved = properties.get(property.group(1));
                        assertThat(resolved)
                                .as("property %s of the aggregator POM", property.group(1))
                                .isNotNull();
                        version = resolved;
                    }
                    found.add(group + ":" + child(dependency, "artifactId") + ":" + version);
                }
            }
        }
        return found;
    }

    private static Document parse(Path pom) throws IOException, ParserConfigurationException, SAXException {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        return factory.newDocumentBuilder().parse(pom.toFile());
    }

    private static Map<String, String> properties(Document pom) {
        Map<String, String> properties = new TreeMap<>();
        NodeList blocks = pom.getDocumentElement().getElementsByTagName("properties");
        Element block = (Element) blocks.item(0);
        NodeList entries = block.getChildNodes();
        for (int i = 0; i < entries.getLength(); i++) {
            if (entries.item(i) instanceof Element entry) {
                properties.put(entry.getTagName(), entry.getTextContent().strip());
            }
        }
        return properties;
    }

    private static String child(Element parent, String name) {
        NodeList children = parent.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            if (children.item(i) instanceof Element element
                    && element.getTagName().equals(name)) {
                return element.getTextContent().strip();
            }
        }
        return null;
    }
}
