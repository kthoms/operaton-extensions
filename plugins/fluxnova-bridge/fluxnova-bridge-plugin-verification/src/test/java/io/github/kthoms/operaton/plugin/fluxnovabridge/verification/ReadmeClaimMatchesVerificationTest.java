/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.verification;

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
 * Ported from {@code camunda-bridge}'s {@code ReadmeClaimMatchesVerificationTest} (Task 7, Global Constraints).
 *
 * <p>The compatibility claim is exactly what is verified: the README's list, {@code verified-extensions.txt}, the
 * FINOS Fluxnova artifacts and versions the verification modules declare as dependencies (through the version
 * properties of the aggregator POM) and the existing {@code *VerificationTest} classes agree, entry by entry, and
 * each test class lives in a module that declares the artifact it is listed for. An {@code except} line is in the
 * README with its reason, and every Fluxnova coordinate the README names is verified, excepted or outside the claim.
 *
 * <p>Unlike the Camunda 7 Community Hub (a separate set of groupIds), every Fluxnova artifact this claim concerns —
 * verified, excepted or outside the claim — lives inside {@code org.finos.fluxnova.*} itself, the same namespace as
 * the mirrored platform's own artifacts (the generator inputs: {@code fluxnova-engine},
 * {@code fluxnova-bpm-junit5}, {@code fluxnova-bpm-assert}, the model/commons/connect/spin standalone libraries kept
 * on the class path as released). Two groups are entirely claim-scope ({@code org.finos.fluxnova.bpm.test}, the
 * testing family and its build tooling; {@code org.finos.fluxnova.plugins}, the backward-compatibility plugin); the
 * bare {@code org.finos.fluxnova.bpm} and {@code org.finos.fluxnova.bpm.dmn} groups are not (they hold the mirrored
 * platform's own generator inputs too), so only the specific artifactIds of Global Constraints count there.
 */
class ReadmeClaimMatchesVerificationTest {

    private static final Path EXTENSION = Path.of("..").toAbsolutePath().normalize();

    private static final String CLAIM = "Verified with the listed FINOS Fluxnova extensions";

    /**
     * Most listed test classes are named {@code *VerificationTest}, one family-wide exception: a single test class
     * that aggregates several artifacts of the same family names itself for what it does, not with that suffix
     * ({@code RegressionAggregateTest}, reviewed and accepted in Task 6). The suffix required here is the looser
     * {@code Test}, and {@link #testClassesByModule()} below matches by the exact set of names this file lists
     * (never a filename-suffix guess), so this looseness never sweeps in an unrelated test class.
     */
    private static final Pattern LIST_LINE = Pattern.compile("^(?<gav>[^:\\s]+:[^:\\s]+:[^:\\s]+) (?<test>\\w+Test)$");

    /**
     * The trailing {@code :version} is optional and only for an except line whose artifact is ALSO verified, at a
     * different version, elsewhere in this file — {@code fluxnova-bpm-testing}: 2.0.0 is verified
     * ({@code RegressionAggregateTest}), 1.0.1 is excepted (Task 7 Step 0c, a different platform generation). Every
     * other except line of this bridge names a groupId:artifactId that is never verified at any version.
     */
    private static final Pattern EXCEPT_LINE =
            Pattern.compile("^except (?<ga>[^:\\s]+:[^:\\s]+)(?::(?<version>[^\\s]+))? (?<reason>\\S.*)$");

    /** Same looser {@code \w+Test} suffix as {@link #LIST_LINE}, for the same {@code RegressionAggregateTest} reason. */
    private static final Pattern README_ITEM = Pattern.compile("^- `(?<gav>[^`]+)` \\(`(?<test>\\w+Test)`\\)$");

    private static final Pattern CHECK_DATE =
            Pattern.compile("checked on (\\d{4}-\\d{2}-\\d{2}) on Operaton 2\\.0, 2\\.1 and\\s+2\\.2");

    /** Groups entirely in claim scope: every released artifact belongs to this claim (verified, excepted or outside). */
    private static final List<String> FULL_SWEEP_GROUPS =
            List.of("org.finos.fluxnova.bpm.test", "org.finos.fluxnova.plugins");

    /**
     * Artifacts of {@code org.finos.fluxnova.bpm} that are claim scope (the rest of that group is the mirrored
     * platform's own generator input, never claimed/excepted/outside as an "extension").
     */
    private static final Set<String> BARE_BPM_CLAIM_ARTIFACTS = Set.of(
            "fluxnova-engine-plugins-ai-mcp-server",
            "fluxnova-engine-plugins-ai-mcp-start-event",
            "fluxnova-engine-plugin-connect",
            "fluxnova-engine-plugin-spin",
            "fluxnova-bpm-archunit",
            "fluxnova-test-utils-testcontainers");

    /** Artifacts of {@code org.finos.fluxnova.bpm.dmn} that are claim scope (the rest is the mirrored DMN engine). */
    private static final Set<String> DMN_CLAIM_ARTIFACTS = Set.of("fluxnova-dmn-junit5");

    private static final String MODULE_PREFIX = "fluxnova-bridge-plugin-verification-";

    /**
     * {@code superseded-artifact-ids}: a predecessor artifactId of a now-excepted testing-family artifact
     * (the old id {@code bpm-testing}, superseded by {@code fluxnova-bpm-testing}), named only because the except
     * line for {@code fluxnova-bpm-testing:1.0.1} mentions it verbatim in its reason (see
     * {@link #readmeStatesTheClaimTheCheckDateAndTheExceptions()}); it is not itself excepted at a pinned version.
     */
    private static final List<String> OUTSIDE_BLOCKS = List.of("build-tooling", "superseded-artifact-ids");

    private static final Pattern FLUXNOVA_COORDINATE =
            Pattern.compile("(org\\.finos\\.fluxnova(?:\\.[A-Za-z0-9_.-]*)?):([A-Za-z0-9_.-]+)");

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

    /**
     * @param excepts groupId:artifactId -> reason
     * @param exceptedVersions groupId:artifactId -> the one specific version the except line names (only present
     *     for an except line that pinned a version); a GA absent here is excepted at every version
     */
    record VerifiedFile(Set<Entry> listed, Map<String, String> excepts, Map<String, String> exceptedVersions) {}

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
        VerifiedFile verified = verifiedLines();
        Set<String> excepted = verified.excepts().keySet();
        Map<String, String> exceptedVersions = verified.exceptedVersions();
        for (Document pom : modulePoms().values()) {
            // a module that holds an excepted artifact carries its expected-failure test; the artifact is not
            // claimed - unless the except line pinned one specific old version (fluxnova-bpm-testing:1.0.1), in
            // which case only that exact version is excluded: a different, verified version of the same GA stays
            fluxnovaDependencies(pom, properties).stream()
                    .filter(gav -> {
                        String ga = gav.substring(0, gav.lastIndexOf(':'));
                        if (!excepted.contains(ga)) {
                            return true;
                        }
                        String pinnedVersion = exceptedVersions.get(ga);
                        return pinnedVersion != null && !gav.endsWith(":" + pinnedVersion);
                    })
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
            declaredByModule.put(module.getKey(), fluxnovaDependencies(module.getValue(), rootProperties()));
        }
        Set<Entry> listed = verifiedLines().listed();
        Set<String> testNames = new TreeSet<>();
        listed.forEach(entry -> testNames.add(entry.test()));
        Map<String, Set<String>> modulesOfTest = testClassesByModule(testNames);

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
            String pinnedVersion = verified.exceptedVersions().get(except.getKey());
            String coordinate = pinnedVersion == null ? except.getKey() : except.getKey() + ":" + pinnedVersion;
            assertThat(section).contains("except " + coordinate + ": " + except.getValue());
            assertThat(claimParagraph)
                    .as("the claim paragraph names %s", artifact)
                    .contains(artifact);
            assertThat(yaml).as("extension.yml names %s", artifact).contains(artifact);
        }
        // five except LINES (one per groupId:artifactId) for the four named exceptions of Global Constraints: the
        // connect/spin exception is one named reason covering two distinct artifacts, each its own file line
        assertThat(verified.excepts())
                .as("the four named exceptions, five except lines")
                .hasSize(5);
    }

    /**
     * The README tells a real user the exact exclusions {@code fluxnova-bridge-plugin-verification-testing/pom.xml}
     * declares on its {@code fluxnova-bpm-testing} dependency (Exclusions table, {@code fluxnova-bpm-testing} row):
     * not a prose approximation, the same set of {@code groupId:artifactId} pairs, parsed from both sides.
     */
    @Test
    void fluxnovaBpmTestingExclusionsMatchTheReadme() throws Exception {
        Set<String> fromPom = fluxnovaBpmTestingPomExclusions();
        Set<String> fromReadme = readmeFluxnovaBpmTestingExclusions();

        assertThat(fromPom).isNotEmpty();
        assertThat(fromReadme)
                .as("fluxnova-bridge-plugin-verification-testing/pom.xml's fluxnova-bpm-testing <exclusions> vs"
                        + " the README's Exclusions table row for fluxnova-bpm-testing")
                .isEqualTo(fromPom);
    }

    @Test
    void everyFluxnovaArtifactNamedInTheReadmeIsVerifiedExceptedOrOutsideTheClaim() throws IOException {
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
        // a GA excepted at every version (no pinned version) must never also be verified; a GA excepted at one
        // specific old version (fluxnova-bpm-testing:1.0.1) may still be verified at a different version - only the
        // exact excepted GAV must then be absent from the verified list
        Set<String> exceptedAtEveryVersion = new TreeSet<>(excepted);
        exceptedAtEveryVersion.removeAll(verified.exceptedVersions().keySet());
        assertThat(verifiedGa)
                .as("verified and excepted-at-every-version")
                .doesNotContainAnyElementsOf(exceptedAtEveryVersion);
        for (Map.Entry<String, String> pinned : verified.exceptedVersions().entrySet()) {
            assertThat(verified.listed())
                    .as(
                            "%s excepted at %s must not also be verified at that exact version",
                            pinned.getKey(), pinned.getValue())
                    .noneMatch(entry -> entry.gav().equals(pinned.getKey() + ":" + pinned.getValue()));
        }

        Set<String> known = new TreeSet<>(verifiedGa);
        known.addAll(excepted);
        known.addAll(outside);
        assertThat(unlistedClaimScopeCoordinates(compatibilitySection(), known)).isEmpty();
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
        assertThat(parsed.exceptedVersions()).isEmpty();
        assertThat(README_ITEM.matcher("- `g:a:1.0.0` (`AVerificationTest`)").matches())
                .isTrue();
        assertThat(LIST_LINE.matcher("g:a AVerificationTest").matches()).isFalse();
        assertThat(EXCEPT_LINE.matcher("except g:a").matches()).isFalse();
    }

    @Test
    void anExceptLineMayPinOneSpecificVersionOfAGaThatIsVerifiedAtAnother() {
        VerifiedFile parsed = parseVerified(List.of(
                "g:a:2.0.0 AVerificationTest", "except g:a:1.0.1 a superseded generation, see the research report"));

        assertThat(parsed.excepts())
                .containsExactly(Map.entry("g:a", "a superseded generation, see the research report"));
        assertThat(parsed.exceptedVersions()).containsExactly(Map.entry("g:a", "1.0.1"));
        assertThat(parsed.listed()).containsExactly(new Entry("g:a:2.0.0", "AVerificationTest"));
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
                    <groupId>org.finos.fluxnova.bpm.test</groupId><artifactId>managed</artifactId><version>9</version>
                  </dependency></dependencies></dependencyManagement>
                  <dependencies>
                    <dependency><groupId>org.finos.fluxnova.bpm.test</groupId><artifactId>real</artifactId>
                      <version>${x.version}</version></dependency>
                    <dependency><groupId>org.other</groupId><artifactId>other</artifactId>
                      <version>1</version></dependency>
                  </dependencies>
                </project>
                """).getBytes(StandardCharsets.UTF_8)));

        assertThat(fluxnovaDependencies(pom, Map.of("x.version", "2.0.0")))
                .containsExactly("org.finos.fluxnova.bpm.test:real:2.0.0");
    }

    @Test
    void anUnlistedClaimScopeCoordinateInTheReadmeIsFound() {
        String text = "- `org.finos.fluxnova.bpm.test:fluxnova-bpm-testing:2.0.0` and"
                + " `org.finos.fluxnova.bpm.test:fluxnova-bpm-testing-new:2.0.0` and"
                + " org.finos.fluxnova.plugins:x and org.finos.fluxnova.bpm:fluxnova-engine-plugin-connect and"
                + " org.finos.fluxnova.bpm:fluxnova-engine (the mirrored platform, never claim scope)";

        assertThat(unlistedClaimScopeCoordinates(text, Set.of("org.finos.fluxnova.bpm.test:fluxnova-bpm-testing")))
                .containsExactly(
                        "org.finos.fluxnova.bpm.test:fluxnova-bpm-testing-new",
                        "org.finos.fluxnova.bpm:fluxnova-engine-plugin-connect",
                        "org.finos.fluxnova.plugins:x");
    }

    @Test
    void theBareBpmGroupSweepsOnlyItsClaimScopeArtifacts() throws Exception {
        Document pom = parse(new ByteArrayInputStream(("""
                <project>
                  <dependencies>
                    <dependency><groupId>org.finos.fluxnova.bpm</groupId><artifactId>fluxnova-engine</artifactId>
                      <version>3.1.1</version></dependency>
                    <dependency><groupId>org.finos.fluxnova.bpm</groupId>
                      <artifactId>fluxnova-engine-plugins-ai-mcp-server</artifactId><version>2.0.0</version></dependency>
                    <dependency><groupId>org.finos.fluxnova.bpm.dmn</groupId><artifactId>fluxnova-engine-dmn</artifactId>
                      <version>3.1.1</version></dependency>
                    <dependency><groupId>org.finos.fluxnova.bpm.dmn</groupId><artifactId>fluxnova-dmn-junit5</artifactId>
                      <version>3.1.1</version></dependency>
                  </dependencies>
                </project>
                """).getBytes(StandardCharsets.UTF_8)));

        assertThat(fluxnovaDependencies(pom, Map.of()))
                .containsExactly(
                        "org.finos.fluxnova.bpm.dmn:fluxnova-dmn-junit5:3.1.1",
                        "org.finos.fluxnova.bpm:fluxnova-engine-plugins-ai-mcp-server:2.0.0");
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

    /** Every {@code groupId:artifactId} of claim scope in the text that is not in {@code known}, sorted. */
    static Set<String> unlistedClaimScopeCoordinates(String text, Set<String> known) {
        Set<String> unlisted = new TreeSet<>();
        Matcher coordinate = FLUXNOVA_COORDINATE.matcher(text);
        while (coordinate.find()) {
            String group = coordinate.group(1);
            // a trailing dot or colon is the sentence's, not the artifact's
            String artifact = coordinate.group(2).replaceAll("[.:]+$", "");
            if (isClaimScope(group, artifact) && !known.contains(group + ":" + artifact)) {
                unlisted.add(group + ":" + artifact);
            }
        }
        return unlisted;
    }

    // Reading the repository ////////////////////////////////////////////////

    static VerifiedFile parseVerified(List<String> lines) {
        Set<Entry> listed = new TreeSet<>();
        Map<String, String> excepts = new TreeMap<>();
        Map<String, String> exceptedVersions = new TreeMap<>();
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
                if (except.group("version") != null) {
                    exceptedVersions.put(except.group("ga"), except.group("version"));
                }
            } else {
                throw new AssertionError("verified-extensions.txt: not 'groupId:artifactId:version <Test>' and not"
                        + " 'except <groupId:artifactId>[:version] <reason>': " + line);
            }
        }
        return new VerifiedFile(listed, excepts, exceptedVersions);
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

    /** Test class simple name to the verification modules that hold it, for every name {@code wanted}. */
    private static Map<String, Set<String>> testClassesByModule(Set<String> wanted) throws IOException {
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
                            .filter(n -> n.endsWith(".java"))
                            .map(n -> n.substring(0, n.length() - ".java".length()))
                            .filter(wanted::contains)
                            .forEach(n -> result.computeIfAbsent(n, k -> new TreeSet<>())
                                    .add(module.getFileName().toString()));
                }
            }
        }
        return result;
    }

    /** The {@code groupId:artifactId} pairs excluded from the {@code fluxnova-bpm-testing} dependency declared in
     * {@code fluxnova-bridge-plugin-verification-testing/pom.xml}. */
    private static Set<String> fluxnovaBpmTestingPomExclusions() throws Exception {
        Path pomPath = EXTENSION.resolve(MODULE_PREFIX + "testing").resolve("pom.xml");
        try (InputStream in = Files.newInputStream(pomPath)) {
            Document pom = parse(in);
            NodeList dependencies =
                    (NodeList) xpath().evaluate("/project/dependencies/dependency", pom, XPathConstants.NODESET);
            for (int i = 0; i < dependencies.getLength(); i++) {
                Element dependency = (Element) dependencies.item(i);
                if ("org.finos.fluxnova.bpm.test".equals(child(dependency, "groupId"))
                        && "fluxnova-bpm-testing".equals(child(dependency, "artifactId"))) {
                    Set<String> exclusions = new TreeSet<>();
                    NodeList exclusionNodes = dependency.getElementsByTagName("exclusion");
                    for (int j = 0; j < exclusionNodes.getLength(); j++) {
                        Element exclusion = (Element) exclusionNodes.item(j);
                        exclusions.add(child(exclusion, "groupId") + ":" + child(exclusion, "artifactId"));
                    }
                    return exclusions;
                }
            }
        }
        throw new AssertionError("org.finos.fluxnova.bpm.test:fluxnova-bpm-testing dependency not found in " + pomPath);
    }

    /** The {@code groupId:artifactId} pairs listed in the README's Exclusions table row for
     * {@code fluxnova-bpm-testing}. */
    private static Set<String> readmeFluxnovaBpmTestingExclusions() throws IOException {
        String readme = Files.readString(EXTENSION.resolve("README.md"), StandardCharsets.UTF_8);
        int tableStart = readme.indexOf("| Artifact | Exclusions |");
        assertThat(tableStart).as("the Exclusions table in the README").isNotNegative();
        int rowStart = readme.indexOf("| `fluxnova-bpm-testing` |", tableStart);
        assertThat(rowStart)
                .as("the fluxnova-bpm-testing row of the Exclusions table")
                .isGreaterThan(tableStart);
        int rowEnd = readme.indexOf('\n', rowStart);
        String row = readme.substring(rowStart, rowEnd < 0 ? readme.length() : rowEnd);
        // skip the first cell (the artifact name itself): only the Exclusions cell's backtick tokens count
        String exclusionsCell = row.substring(row.indexOf('|', row.indexOf('|') + 1) + 1);
        Set<String> exclusions = new TreeSet<>();
        Matcher token = Pattern.compile("`([^`]+)`").matcher(exclusionsCell);
        while (token.find()) {
            exclusions.add(token.group(1));
        }
        return exclusions;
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
     * The claim-scope Fluxnova artifacts a POM declares in {@code /project/dependencies}, as
     * groupId:artifactId:version with {@code ${property}} versions resolved from {@code properties}.
     */
    static Set<String> fluxnovaDependencies(Document pom, Map<String, String> properties) {
        Set<String> found = new TreeSet<>();
        try {
            NodeList dependencies =
                    (NodeList) xpath().evaluate("/project/dependencies/dependency", pom, XPathConstants.NODESET);
            for (int i = 0; i < dependencies.getLength(); i++) {
                Element dependency = (Element) dependencies.item(i);
                String group = child(dependency, "groupId");
                String artifact = child(dependency, "artifactId");
                if (!isClaimScope(group, artifact)) {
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

    private static boolean isClaimScope(String group, String artifact) {
        if (group == null) {
            return false;
        }
        if (FULL_SWEEP_GROUPS.contains(group)) {
            return true;
        }
        if ("org.finos.fluxnova.bpm".equals(group)) {
            return BARE_BPM_CLAIM_ARTIFACTS.contains(artifact);
        }
        if ("org.finos.fluxnova.bpm.dmn".equals(group)) {
            return DMN_CLAIM_ARTIFACTS.contains(artifact);
        }
        return false;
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
