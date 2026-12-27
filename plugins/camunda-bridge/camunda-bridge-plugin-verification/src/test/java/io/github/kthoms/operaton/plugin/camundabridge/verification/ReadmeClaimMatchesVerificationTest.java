/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.camundabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.xpath.XPath;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathExpressionException;
import javax.xml.xpath.XPathFactory;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

/**
 * The compatibility claim is exactly what is verified: the README's list, {@code verified-extensions.txt}, the
 * Camunda 7 Community Hub artifacts and versions the verification modules declare as dependencies or build plugins
 * (through the version properties of the aggregator POM) and the existing {@code *VerificationTest} classes agree,
 * entry by entry, and each
 * test class lives in a module that declares the artifact it is listed for. An {@code except} line is in the README
 * with its reason, "Not supported: none" is there only when there is none, and every Hub coordinate the README names
 * is verified, excepted or outside the claim. The comparisons are plain functions, each driven by a fixture too.
 */
class ReadmeClaimMatchesVerificationTest {

    private static final Path EXTENSION = Path.of("..").toAbsolutePath().normalize();

    private static final String CLAIM = "Verified with the listed Camunda 7 Community Hub extensions";

    private static final Pattern LIST_LINE =
            Pattern.compile("^(?<gav>[^:\\s]+:[^:\\s]+:[^:\\s]+) (?<test>\\w+VerificationTest)$");

    private static final Pattern EXCEPT_LINE = Pattern.compile("^except (?<ga>[^:\\s]+:[^:\\s]+) (?<reason>\\S.*)$");

    /** An artifact whose README item points at the limits section carries this suffix (the test class is the same). */
    private static final String LIMITS_SUFFIX = " (limits: see Limits of verified extensions)";

    private static final Pattern README_ITEM =
            Pattern.compile("^- `(?<gav>[^`]+)` \\(`(?<test>\\w+VerificationTest)`\\)(?<limits>"
                    + Pattern.quote(LIMITS_SUFFIX) + ")?$");

    private static final Pattern CHECK_DATE =
            Pattern.compile("checked on (\\d{4}-\\d{2}-\\d{2}) on Operaton 2\\.0, 2\\.1 and\\s+2\\.2");

    /**
     * The groupId prefixes of the Hub's released extensions (the groups the scout-extensions step names): each group
     * itself and every group below it, so a sub-group such as {@code io.holunda.c7} is forced into the list too.
     */
    private static final List<String> HUB_PREFIXES =
            List.of("org.camunda.bpm.extension", "io.holunda", "org.camunda.community");

    /** The one artifact of {@code org.camunda.bpm} that is a Hub extension (the released Camunda test library). */
    private static final String ASSERT_GROUP = "org.camunda.bpm";

    private static final String ASSERT_ARTIFACT = "camunda-bpm-assert";

    private static final String MODULE_PREFIX = "camunda-bridge-plugin-verification-";

    private static final List<String> OUTSIDE_BLOCKS = List.of("camunda-8", "no-engine-tooling", "pom-only");

    private static final Pattern HUB_COORDINATE = Pattern.compile(
            "((?:org\\.camunda\\.bpm\\.extension|io\\.holunda|org\\.camunda\\.community)(?:\\.[A-Za-z0-9_.-]*)?"
                    + "|org\\.camunda\\.bpm(?=:camunda-bpm-assert)):([A-Za-z0-9_.-]+)");

    /** One verified artifact and the test class that exercises it. */
    record Entry(String gav, String test) implements Comparable<Entry> {
        @Override
        public int compareTo(Entry other) {
            int byGav = gav.compareTo(other.gav);
            return byGav != 0 ? byGav : test.compareTo(other.test);
        }

        String ga() {
            return gav.substring(0, gav.lastIndexOf(':'));
        }
    }

    record VerifiedFile(Set<Entry> listed, Map<String, String> excepts) {}

    // The tests on the repository ///////////////////////////////////////////

    @Test
    void readmeListEqualsVerifiedExtensionsFile() throws IOException {
        Set<Entry> fromFile = verifiedLines().listed();

        assertThat(fromFile).isNotEmpty();
        assertThat(differences("verified-extensions.txt", fromFile, "README", readmeList()))
                .isEmpty();
    }

    @Test
    void listedVersionsAreTheVersionsTheVerificationModulesDeclare() throws Exception {
        Set<String> declared = new TreeSet<>();
        Map<String, String> properties = rootProperties();
        Set<String> excepted = verifiedLines().excepts().keySet();
        for (Document pom : modulePoms().values()) {
            // a module that holds an excepted artifact carries its expected-failure test; the artifact is not claimed
            hubDependencies(pom, properties).stream()
                    .filter(gav -> !excepted.contains(gav.substring(0, gav.lastIndexOf(':'))))
                    .forEach(declared::add);
        }
        Set<Entry> listed = new TreeSet<>();
        verifiedLines().listed().forEach(entry -> listed.add(new Entry(entry.gav(), "")));
        Set<Entry> declaredEntries = new TreeSet<>();
        declared.forEach(gav -> declaredEntries.add(new Entry(gav, "")));

        assertThat(differences("verified-extensions.txt", listed, "the verification module POMs", declaredEntries))
                .isEmpty();
    }

    @Test
    void everyListedTestClassExistsInAModuleThatDeclaresItsArtifactAndEveryClassIsListed() throws Exception {
        Map<String, Set<String>> declaredByModule = new TreeMap<>();
        for (Map.Entry<String, Document> module : modulePoms().entrySet()) {
            declaredByModule.put(module.getKey(), hubDependencies(module.getValue(), rootProperties()));
        }
        Map<String, Set<String>> modulesOfTest = testClassesByModule();
        Set<Entry> listed = verifiedLines().listed();

        assertThat(modulesOfTest).isNotEmpty();
        assertThat(placementProblems(listed, declaredByModule, modulesOfTest)).isEmpty();
        Set<String> listedClasses = new TreeSet<>();
        listed.forEach(entry -> listedClasses.add(entry.test()));
        assertThat(listedClasses).isEqualTo(modulesOfTest.keySet());
    }

    @Test
    void readmeStatesTheClaimTheCheckDateAndTheExceptions() throws IOException {
        String section = compatibilitySection();
        VerifiedFile verified = verifiedLines();

        assertThat(section).contains(CLAIM);
        assertThat(CHECK_DATE.matcher(section).find())
                .as("'checked on <yyyy-MM-dd> on Operaton 2.0, 2.1 and 2.2' in the README")
                .isTrue();
        String claimParagraph = section.substring(0, section.indexOf("<!-- verified-extensions:begin"));
        String yaml = Files.readString(EXTENSION.resolve("extension.yml"), StandardCharsets.UTF_8);
        assertThat(yaml).contains("shortDescription: \"" + CLAIM);
        for (Map.Entry<String, String> except : verified.excepts().entrySet()) {
            String artifact = except.getKey().substring(except.getKey().indexOf(':') + 1);
            assertThat(section).contains("except " + except.getKey() + ": " + except.getValue());
            assertThat(claimParagraph)
                    .as("the claim paragraph names %s", artifact)
                    .contains(artifact);
            assertThat(yaml).as("extension.yml names %s", artifact).contains(artifact);
        }
        if (verified.excepts().isEmpty()) {
            assertThat(section).contains("Not supported: none.");
        } else {
            assertThat(section).doesNotContain("Not supported: none");
        }
    }

    @Test
    void everyHubArtifactNamedInTheReadmeIsVerifiedExceptedOrOutsideTheClaim() throws IOException {
        VerifiedFile verified = verifiedLines();
        Set<String> verifiedGa = new TreeSet<>();
        verified.listed().forEach(entry -> verifiedGa.add(entry.ga()));
        Set<String> excepted = verified.excepts().keySet();
        Set<String> outside = new TreeSet<>();
        for (String block : OUTSIDE_BLOCKS) {
            Set<String> entries = readmeBlock(compatibilitySection(), block);
            assertThat(entries).as("README block %s", block).isNotEmpty();
            assertThat(outside)
                    .as("a coordinate listed in two outside blocks (%s)", block)
                    .doesNotContainAnyElementsOf(entries);
            outside.addAll(entries);
        }

        assertThat(outside).as("outside the claim and verified").doesNotContainAnyElementsOf(verifiedGa);
        assertThat(outside).as("outside the claim and excepted").doesNotContainAnyElementsOf(excepted);
        assertThat(verifiedGa).as("verified and excepted").doesNotContainAnyElementsOf(excepted);

        Set<String> known = new TreeSet<>(verifiedGa);
        known.addAll(excepted);
        known.addAll(outside);
        assertThat(unlistedHubCoordinates(compatibilitySection(), known)).isEmpty();
    }

    // Fixtures of the comparisons ///////////////////////////////////////////

    @Test
    void aDriftedListLineIsReported() {
        Set<Entry> file =
                Set.of(new Entry("g:a:1.0.0", "AVerificationTest"), new Entry("g:b:1.0.0", "BVerificationTest"));
        Set<Entry> readme =
                Set.of(new Entry("g:a:1.0.1", "AVerificationTest"), new Entry("g:b:1.0.0", "BVerificationTest"));

        assertThat(differences("file", file, "README", readme))
                .containsExactly(
                        "in file, not in README: g:a:1.0.0 AVerificationTest",
                        "in README, not in file: g:a:1.0.1 AVerificationTest");
        assertThat(differences("file", file, "README", file)).isEmpty();
    }

    @Test
    void theFileAndReadmeLinesAreParsedStrictly() {
        VerifiedFile parsed = parseVerified(List.of(
                "# comment",
                "",
                "g:a:1.0.0 AVerificationTest",
                "g:a:1.0.0 BVerificationTest",
                "except g:x it fails on 2.0"));

        assertThat(parsed.listed())
                .containsExactly(
                        new Entry("g:a:1.0.0", "AVerificationTest"), new Entry("g:a:1.0.0", "BVerificationTest"));
        assertThat(parsed.excepts()).containsExactly(Map.entry("g:x", "it fails on 2.0"));
        assertThat(README_ITEM.matcher("- `g:a:1.0.0` (`AVerificationTest`)").matches())
                .isTrue();
        assertThat(LIST_LINE.matcher("g:a AVerificationTest").matches()).isFalse();
        assertThat(EXCEPT_LINE.matcher("except g:a").matches()).isFalse();
    }

    @Test
    void aTestClassInAModuleThatDoesNotDeclareTheArtifactIsReported() {
        Map<String, Set<String>> declared = Map.of(
                "a", Set.of("g:a:1.0.0"),
                "b", Set.of("g:b:1.0.0"));
        Map<String, Set<String>> modulesOfTest =
                Map.of("AVerificationTest", Set.of("a"), "BVerificationTest", Set.of("a"));
        Set<Entry> listed = new TreeSet<>(
                Set.of(new Entry("g:a:1.0.0", "AVerificationTest"), new Entry("g:b:1.0.0", "BVerificationTest")));

        assertThat(placementProblems(listed, declared, modulesOfTest))
                .containsExactly(
                        "BVerificationTest is listed for g:b:1.0.0 but its modules [a] do not declare that artifact");
        assertThat(placementProblems(
                        Set.of(new Entry("g:a:1.0.0", "MissingVerificationTest")), declared, modulesOfTest))
                .containsExactly("MissingVerificationTest is listed for g:a:1.0.0 but no module has that test class");
    }

    @Test
    void onlyTheProjectDependenciesOfAPomCount() throws Exception {
        Document pom = parse(new ByteArrayInputStream(("""
                <project>
                  <dependencyManagement><dependencies><dependency>
                    <groupId>org.camunda.community.x</groupId><artifactId>managed</artifactId><version>9</version>
                  </dependency></dependencies></dependencyManagement>
                  <build><plugins><plugin><executions><execution><configuration><artifactItems><artifactItem>
                    <groupId>org.camunda.community.x</groupId><artifactId>item</artifactId><version>9</version>
                  </artifactItem></artifactItems></configuration></execution></executions></plugin></plugins></build>
                  <dependencies>
                    <dependency><groupId>org.camunda.community.x</groupId><artifactId>real</artifactId>
                      <version>${x.version}</version></dependency>
                    <dependency><groupId>org.other</groupId><artifactId>other</artifactId>
                      <version>1</version></dependency>
                  </dependencies>
                </project>
                """).getBytes(StandardCharsets.UTF_8)));

        assertThat(hubDependencies(pom, Map.of("x.version", "2.2.0")))
                .containsExactly("org.camunda.community.x:real:2.2.0");
    }

    @Test
    void anUnlistedHubCoordinateInTheReadmeIsFound() {
        String text = "- `org.camunda.bpm.extension:camunda-bpm-mail-core:7.23.0` and"
                + " `org.camunda.bpm.extension:camunda-bpm-mail-new:7.23.0` and org.camunda.community.x:y: z and"
                + " io.holunda.data:d and org.camunda.bpm:camunda-bpm-assert and org.camunda.bpm:camunda-engine";

        assertThat(unlistedHubCoordinates(text, Set.of("org.camunda.bpm.extension:camunda-bpm-mail-core")))
                .containsExactly(
                        "io.holunda.data:d",
                        "org.camunda.bpm.extension:camunda-bpm-mail-new",
                        "org.camunda.bpm:camunda-bpm-assert",
                        "org.camunda.community.x:y");
    }

    @Test
    void aSubGroupOfAHubPrefixIsForcedIntoTheList() throws Exception {
        Document pom = parse(new ByteArrayInputStream(("""
                <project>
                  <dependencies>
                    <dependency><groupId>io.holunda.c7</groupId><artifactId>c7-sub</artifactId>
                      <version>2025.12.2</version></dependency>
                    <dependency><groupId>org.camunda.bpm.extension.sub</groupId><artifactId>deep</artifactId>
                      <version>1</version></dependency>
                    <dependency><groupId>io.holundax</groupId><artifactId>no-hub</artifactId>
                      <version>1</version></dependency>
                  </dependencies>
                </project>
                """).getBytes(StandardCharsets.UTF_8)));

        assertThat(hubDependencies(pom, Map.of()))
                .containsExactly("io.holunda.c7:c7-sub:2025.12.2", "org.camunda.bpm.extension.sub:deep:1");
        assertThat(unlistedHubCoordinates(
                        "io.holunda.c7:c7-sub and org.camunda.bpm.extension.sub:deep and io.holundax:no-hub", Set.of()))
                .containsExactly("io.holunda.c7:c7-sub", "org.camunda.bpm.extension.sub:deep");
    }

    @Test
    void aLimitsSuffixOnAReadmeItemIsParsedAndAnyOtherSuffixIsNot() {
        assertThat(README_ITEM
                        .matcher("- `g:a:1.0.0` (`AVerificationTest`)" + LIMITS_SUFFIX)
                        .matches())
                .isTrue();
        assertThat(README_ITEM
                        .matcher("- `g:a:1.0.0` (`AVerificationTest`) (limits: elsewhere)")
                        .matches())
                .isFalse();
    }

    @Test
    void aBuildPluginOfAPomCountsToo() throws Exception {
        Document pom = parse(new ByteArrayInputStream(("""
                <project>
                  <build><plugins>
                    <plugin><groupId>org.camunda.community</groupId><artifactId>tool-maven-plugin</artifactId>
                      <version>${t.version}</version></plugin>
                    <plugin><groupId>org.apache.maven.plugins</groupId><artifactId>maven-antrun-plugin</artifactId>
                      <version>3</version></plugin>
                  </plugins></build>
                  <dependencies>
                    <dependency><groupId>org.camunda.bpm</groupId><artifactId>camunda-engine</artifactId>
                      <version>7</version></dependency>
                    <dependency><groupId>org.camunda.bpm</groupId><artifactId>camunda-bpm-assert</artifactId>
                      <version>7.24.0</version></dependency>
                  </dependencies>
                </project>
                """).getBytes(StandardCharsets.UTF_8)));

        assertThat(hubDependencies(pom, Map.of("t.version", "1.6.0")))
                .containsExactly(
                        "org.camunda.bpm:camunda-bpm-assert:7.24.0", "org.camunda.community:tool-maven-plugin:1.6.0");
    }

    // The comparisons ///////////////////////////////////////////////////////

    /** One message per entry that is in one side only, the first side's before the second's, each sorted. */
    static List<String> differences(String leftName, Set<Entry> left, String rightName, Set<Entry> right) {
        List<String> messages = new ArrayList<>();
        new TreeSet<>(left)
                .stream()
                        .filter(entry -> !right.contains(entry))
                        .forEach(entry -> messages.add(
                                "in " + leftName + ", not in " + rightName + ": " + entry.gav() + " " + entry.test()));
        new TreeSet<>(right)
                .stream()
                        .filter(entry -> !left.contains(entry))
                        .forEach(entry -> messages.add(
                                "in " + rightName + ", not in " + leftName + ": " + entry.gav() + " " + entry.test()));
        return messages;
    }

    /**
     * For each listed entry: its test class exists, and one of the modules that holds it declares the entry's
     * artifact (groupId, artifactId and version) as a dependency.
     */
    static List<String> placementProblems(
            Set<Entry> listed, Map<String, Set<String>> declaredByModule, Map<String, Set<String>> modulesOfTest) {
        List<String> problems = new ArrayList<>();
        for (Entry entry : new TreeSet<>(listed)) {
            Set<String> modules = modulesOfTest.get(entry.test());
            if (modules == null) {
                problems.add(entry.test() + " is listed for " + entry.gav() + " but no module has that test class");
            } else if (modules.stream()
                    .noneMatch(module ->
                            declaredByModule.getOrDefault(module, Set.of()).contains(entry.gav()))) {
                problems.add(entry.test() + " is listed for " + entry.gav() + " but its modules "
                        + new TreeSet<>(modules) + " do not declare that artifact");
            }
        }
        return problems;
    }

    /** Every {@code groupId:artifactId} under the Hub's groupIds in the text that is not in {@code known}, sorted. */
    static Set<String> unlistedHubCoordinates(String text, Set<String> known) {
        Set<String> unlisted = new TreeSet<>();
        Matcher coordinate = HUB_COORDINATE.matcher(text);
        while (coordinate.find()) {
            // a trailing dot or colon is the sentence's, not the artifact's
            String ga = (coordinate.group(1) + ":" + coordinate.group(2)).replaceAll("[.:]+$", "");
            if (!known.contains(ga)) {
                unlisted.add(ga);
            }
        }
        return unlisted;
    }

    // Reading the repository ////////////////////////////////////////////////

    static VerifiedFile parseVerified(List<String> lines) {
        Set<Entry> listed = new TreeSet<>();
        Map<String, String> excepts = new TreeMap<>();
        for (String raw : lines) {
            String line = raw.strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            Matcher entry = LIST_LINE.matcher(line);
            Matcher except = EXCEPT_LINE.matcher(line);
            if (entry.matches()) {
                assertThat(listed.add(new Entry(entry.group("gav"), entry.group("test"))))
                        .as("duplicate line: %s", line)
                        .isTrue();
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

    private static VerifiedFile verifiedLines() throws IOException {
        return parseVerified(Files.readAllLines(EXTENSION.resolve("verified-extensions.txt"), StandardCharsets.UTF_8));
    }

    private static String compatibilitySection() throws IOException {
        String readme = Files.readString(EXTENSION.resolve("README.md"), StandardCharsets.UTF_8);
        int start = readme.indexOf("\n## Compatibility\n");
        assertThat(start).as("'## Compatibility' in the README").isNotNegative();
        int end = readme.indexOf("\n## ", start + 1);
        assertThat(end).as("a section after '## Compatibility'").isGreaterThan(start);
        return readme.substring(start, end);
    }

    private static Set<Entry> readmeList() throws IOException {
        String section = compatibilitySection();
        int begin = section.indexOf("<!-- verified-extensions:begin");
        int end = section.indexOf("<!-- verified-extensions:end -->");
        assertThat(begin).as("the list's begin marker").isNotNegative();
        assertThat(end).as("the list's end marker").isGreaterThan(begin);
        Set<Entry> list = new TreeSet<>();
        for (String line :
                section.substring(section.indexOf('\n', begin) + 1, end).lines().toList()) {
            if (line.isBlank()) {
                continue;
            }
            Matcher item = README_ITEM.matcher(line.strip());
            assertThat(item.matches()).as("README list line: %s", line).isTrue();
            assertThat(list.add(new Entry(item.group("gav"), item.group("test"))))
                    .as("duplicate README line: %s", line)
                    .isTrue();
        }
        return list;
    }

    /** The {@code groupId:artifactId} of each item of the README block {@code <!-- name:begin -->} to {@code end}. */
    private static Set<String> readmeBlock(String section, String name) {
        int begin = section.indexOf("<!-- " + name + ":begin -->");
        int end = section.indexOf("<!-- " + name + ":end -->");
        assertThat(begin).as("begin marker of %s", name).isNotNegative();
        assertThat(end).as("end marker of %s", name).isGreaterThan(begin);
        Set<String> entries = new TreeSet<>();
        Pattern item = Pattern.compile("^- `(?<ga>[^`:\\s]+:[^`:\\s]+)`( — .+)?$");
        for (String line : section.substring(begin, end).lines().skip(1).toList()) {
            Matcher matcher = item.matcher(line.strip());
            assertThat(matcher.matches()).as("README %s line: %s", name, line).isTrue();
            assertThat(entries.add(matcher.group("ga")))
                    .as("duplicate %s line: %s", name, line)
                    .isTrue();
        }
        return entries;
    }

    /** The verification modules (not the claim module itself) and their parsed POMs, by folder name. */
    private static Map<String, Document> modulePoms() throws Exception {
        Map<String, Document> poms = new TreeMap<>();
        try (Stream<Path> modules = Files.list(EXTENSION)) {
            for (Path module : modules.filter(p -> p.getFileName().toString().startsWith(MODULE_PREFIX))
                    .sorted()
                    .toList()) {
                try (InputStream in = Files.newInputStream(module.resolve("pom.xml"))) {
                    poms.put(module.getFileName().toString(), parse(in));
                }
            }
        }
        assertThat(poms).isNotEmpty();
        return poms;
    }

    /** Test class simple name to the verification modules that hold it, for every {@code *VerificationTest}. */
    private static Map<String, Set<String>> testClassesByModule() throws IOException {
        Map<String, Set<String>> result = new TreeMap<>();
        try (Stream<Path> modules = Files.list(EXTENSION)) {
            for (Path module : modules.filter(p -> p.getFileName().toString().startsWith(MODULE_PREFIX))
                    .toList()) {
                Path tests = module.resolve("src/test/java");
                if (!Files.isDirectory(tests)) {
                    continue;
                }
                try (Stream<Path> files = Files.walk(tests)) {
                    files.map(p -> p.getFileName().toString())
                            .filter(n -> n.endsWith("VerificationTest.java"))
                            .forEach(n -> result.computeIfAbsent(
                                            n.substring(0, n.length() - ".java".length()), k -> new TreeSet<>())
                                    .add(module.getFileName().toString()));
                }
            }
        }
        return result;
    }

    private static Map<String, String> rootProperties() throws Exception {
        try (InputStream in = Files.newInputStream(EXTENSION.resolve("pom.xml"))) {
            Document pom = parse(in);
            Map<String, String> properties = new TreeMap<>();
            NodeList entries = (NodeList) xpath().evaluate("/project/properties/*", pom, XPathConstants.NODESET);
            for (int i = 0; i < entries.getLength(); i++) {
                Node entry = entries.item(i);
                properties.put(entry.getNodeName(), entry.getTextContent().strip());
            }
            return properties;
        }
    }

    /**
     * The Hub artifacts a POM declares in {@code /project/dependencies} or {@code /project/build/plugins}, as
     * groupId:artifactId:version with {@code ${property}} versions resolved from {@code properties}.
     */
    static Set<String> hubDependencies(Document pom, Map<String, String> properties) {
        Set<String> found = new TreeSet<>();
        try {
            NodeList dependencies = (NodeList) xpath().evaluate(
                            "/project/dependencies/dependency | /project/build/plugins/plugin",
                            pom,
                            XPathConstants.NODESET);
            for (int i = 0; i < dependencies.getLength(); i++) {
                Element dependency = (Element) dependencies.item(i);
                String group = child(dependency, "groupId");
                String artifact = child(dependency, "artifactId");
                if (!isHub(group, artifact)) {
                    continue;
                }
                String version = child(dependency, "version");
                assertThat(version).as("version of %s:%s", group, artifact).isNotNull();
                Matcher property = Pattern.compile("^\\$\\{(.+)}$").matcher(version);
                if (property.matches()) {
                    String resolved = properties.get(property.group(1));
                    assertThat(resolved)
                            .as("property %s of the aggregator POM", property.group(1))
                            .isNotNull();
                    version = resolved;
                }
                found.add(group + ":" + artifact + ":" + version);
            }
        } catch (XPathExpressionException e) {
            throw new IllegalStateException("bad XPath", e);
        }
        return found;
    }

    private static boolean isHub(String group, String artifact) {
        if (group == null) {
            return false;
        }
        return HUB_PREFIXES.stream().anyMatch(prefix -> group.equals(prefix) || group.startsWith(prefix + "."))
                || (group.equals(ASSERT_GROUP) && ASSERT_ARTIFACT.equals(artifact));
    }

    private static XPath xpath() {
        return XPathFactory.newInstance().newXPath();
    }

    private static Document parse(InputStream in) throws IOException, ParserConfigurationException, SAXException {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        return factory.newDocumentBuilder().parse(in);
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
