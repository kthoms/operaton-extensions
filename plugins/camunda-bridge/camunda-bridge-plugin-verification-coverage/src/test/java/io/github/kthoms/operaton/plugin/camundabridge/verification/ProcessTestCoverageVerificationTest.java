/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.camundabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.camunda.bpm.engine.ProcessEngine;
import org.camunda.bpm.engine.RepositoryService;
import org.camunda.bpm.engine.RuntimeService;
import org.camunda.bpm.engine.TaskService;
import org.camunda.bpm.engine.impl.bpmn.parser.AbstractBpmnParseListener;
import org.camunda.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.camunda.bpm.engine.impl.util.xml.Element;
import org.camunda.bpm.engine.test.Deployment;
import org.camunda.community.process_test_coverage.core.export.CoverageStateJsonExporter;
import org.camunda.community.process_test_coverage.core.export.CoverageStateResult;
import org.camunda.community.process_test_coverage.core.model.Event;
import org.camunda.community.process_test_coverage.core.model.EventType;
import org.camunda.community.process_test_coverage.core.model.Model;
import org.camunda.community.process_test_coverage.junit4.platform7.rules.TestCoverageProcessEngineRule;
import org.camunda.community.process_test_coverage.junit4.platform7.rules.TestCoverageProcessEngineRuleBuilder;
import org.camunda.community.process_test_coverage.junit5.platform7.ProcessEngineCoverageExtension;
import org.junit.ClassRule;
import org.junit.Rule;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.platform.testkit.engine.EngineTestKit;
import org.junit.runner.JUnitCore;
import org.junit.runner.Result;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * The released process-test-coverage 3.0.1 of the Camunda 7 Community Hub (its JUnit 5 extension, JUnit 4 rule and
 * Spring test
 * listener with the Spring Boot starter), unchanged, on an Operaton engine through the bridge: each fixture is run
 * as its user would run it, and the coverage report it writes ({@code target/process-test-coverage/<test
 * class>/report.json}) is read back with the extension's own reader.
 */
class ProcessTestCoverageVerificationTest {

    private static final Path REPORTS = Path.of("target", "process-test-coverage");

    /** The fixtures' engine: the camunda.cfg.xml of this module names the extension's configuration class. */
    private static final String LOOP = "coverage-loop.bpmn";

    private static final String COMPENSATION = "coverage-compensation.bpmn";

    /** start, decide, review and the flows toDecide, toReview, backToDecide: 6 of the model's 8 elements. */
    private static final List<String> LOOP_WALKED =
            List.of("start", "decide", "review", "toDecide", "toReview", "backToDecide");

    /**
     * The jars of the nine released artifacts, as {class that the artifact holds, artifactId}. A class of every
     * artifact except {@code starter-platform-7} (no class, only the auto-configuration list: see
     * {@link #starterJar()}) is loaded and must come from that artifact's own jar.
     */
    private static final Map<String, String> CLASS_TO_ARTIFACT = Map.of(
            "core.model.Event", "core",
            "engine.platform7.ElementCoverageParseListener", "engine-platform-7",
            "engine.platform7.ProcessCoverageInMemProcessEngineConfiguration", "engine-platform-7",
            "junit4.platform7.rules.TestCoverageProcessEngineRule", "junit4-platform-7",
            "junit5.common.ProcessEngineCoverageExtensionBuilder", "junit5-common",
            "junit5.platform7.ProcessEngineCoverageExtension", "junit5-platform-7",
            "report.CoverageReportUtil", "report-generator",
            "spring_test.platform7.ProcessEngineCoverageTestExecutionListener", "spring-test-platform-7",
            "spring_test.common.BaseProcessEngineCoverageTestExecutionListener", "spring-test-common");

    /**
     * What Maven resolves for the nine coordinates {@code
     * org.camunda.community.process_test_coverage:camunda-process-test-coverage-*:3.0.1}:
     * eight of them are relocation POMs to {@code io.holunda.c7:c7-process-test-coverage-*:2025.12.2} (the same
     * packages), only {@code -junit4-platform-7} is a real 3.0.1 jar. The default surefire execution runs with
     * what Maven resolves, the execution {@code literal-3.0.1} with the nine 3.0.1 jars themselves.
     */
    private static final Map<String, String> RESOLVED_JAR = Map.of(
            "core", "c7-process-test-coverage-core-2025.12.2.jar",
            "engine-platform-7", "c7-process-test-coverage-engine-2025.12.2.jar",
            "junit4-platform-7", "camunda-process-test-coverage-junit4-platform-7-3.0.1.jar",
            "junit5-common", "c7-process-test-coverage-junit5-common-2025.12.2.jar",
            "junit5-platform-7", "c7-process-test-coverage-junit5-2025.12.2.jar",
            "report-generator", "c7-process-test-coverage-report-generator-2025.12.2.jar",
            "spring-test-common", "c7-process-test-coverage-spring-test-common-2025.12.2.jar",
            "spring-test-platform-7", "c7-process-test-coverage-spring-test-2025.12.2.jar");

    /** True in the {@code literal-3.0.1} execution (a system property of the surefire configuration). */
    static final boolean LITERAL = "literal".equals(System.getProperty("process-test-coverage.jars"));

    static String expectedJar(String artifact) {
        return LITERAL ? "camunda-process-test-coverage-" + artifact + "-3.0.1.jar" : RESOLVED_JAR.get(artifact);
    }

    /** The jar that holds the starter's auto-configuration list: the artifact has no class. */
    static String starterJar() throws IOException {
        List<String> jars = new ArrayList<>();
        for (java.net.URL url : java.util.Collections.list(ProcessTestCoverageVerificationTest.class
                .getClassLoader()
                .getResources("META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports"))) {
            String path = url.toString();
            if (path.contains("process-test-coverage")) {
                String jar = path.substring(path.lastIndexOf('/', path.indexOf("!/")) + 1, path.indexOf("!/"));
                jars.add(jar);
            }
        }
        assertThat(jars).as("jars with a coverage auto-configuration list").hasSize(1);
        return jars.get(0);
    }

    /**
     * Every artifact of the extension resolves to its own jar, so that the other tests of this class run on all of
     * them: core (the coverage model the assertions read), engine-platform-7 (the parse listener and configuration
     * the engines in {@code subclassInitHookAndFieldReachEngine} and {@code
     * springConfigurationSubclassesInstallCoverage}
     * install), junit4-platform-7 (the rule), junit5-common (the extension builder), junit5-platform-7 (the
     * extension), report-generator (the report the assertions read), spring-test-platform-7 and spring-test-common
     * (the listener {@code springTestListenerReportsCoverage} runs) and starter-platform-7 (the auto-configuration
     * list).
     */
    @Test
    void everyArtifactOfTheExtensionIsOnTheClassPathAndUsed() throws ClassNotFoundException, IOException {
        String base = "org.camunda.community.process_test_coverage.";
        assertThat(CLASS_TO_ARTIFACT.values().stream().distinct())
                .containsExactlyInAnyOrder(
                        "core",
                        "engine-platform-7",
                        "junit4-platform-7",
                        "junit5-common",
                        "junit5-platform-7",
                        "report-generator",
                        "spring-test-platform-7",
                        "spring-test-common");
        for (Map.Entry<String, String> entry : CLASS_TO_ARTIFACT.entrySet()) {
            Class<?> type = Class.forName(base + entry.getKey());
            assertThat(Path.of(java.net.URI.create(type.getProtectionDomain()
                                    .getCodeSource()
                                    .getLocation()
                                    .toString()))
                            .getFileName()
                            .toString())
                    .as("jar of %s", entry.getKey())
                    .isEqualTo(expectedJar(entry.getValue()));
        }
        assertThat(starterJar())
                .isEqualTo(
                        LITERAL
                                ? "camunda-process-test-coverage-starter-platform-7-3.0.1.jar"
                                : "c7-process-test-coverage-spring-test-starter-2025.12.2.jar");
    }

    @Test
    void junit5CoverageReportCountsNodes() throws IOException {
        assertSucceeded(runJupiter(Junit5Fixture.class));

        CoverageStateResult report = report(Junit5Fixture.class);
        assertThat(report.calculateCoverage(report.getModels())).isEqualTo(0.75);
        assertThat(distinctKeys(report, "coverageLoop")).containsExactlyInAnyOrderElementsOf(LOOP_WALKED);
    }

    @Test
    void junit4RuleReportsCoverage() throws IOException {
        clean(Junit4Fixture.class);
        Result result = JUnitCore.runClasses(Junit4Fixture.class);
        assertThat(result.getFailures()).isEmpty();
        assertThat(result.getRunCount()).isEqualTo(1);

        CoverageStateResult report = report(Junit4Fixture.class);
        assertThat(report.calculateCoverage(report.getModels())).isEqualTo(0.75);
        assertThat(distinctKeys(report, "coverageLoop")).containsExactlyInAnyOrderElementsOf(LOOP_WALKED);
    }

    @Test
    void springTestListenerReportsCoverage() throws IOException {
        assertSucceeded(runJupiter(SpringFixture.class));

        CoverageStateResult report = report(SpringFixture.class);
        assertThat(report.calculateCoverage(report.getModels())).isEqualTo(0.75);
        assertThat(distinctKeys(report, "coverageLoop")).containsExactlyInAnyOrderElementsOf(LOOP_WALKED);
    }

    /**
     * The compensation boundary event is counted when the extension's handler overrides the method the engine calls.
     * The relocated jar's {@code CompensationEventCoverageHandler} overrides the six-argument
     * {@code handleEvent}, which Camunda 7.24 (and so the bridge) calls. The 3.0.1 jar's handler overrides the
     * five-argument variant of the Camunda version the extension is compiled against (7.20.0, `camunda.compile.version`
     * in the
     * root POM of 3.0.1), which 7.24 does not have and nothing calls: the compensation runs, the
     * boundary event is not counted. {@link #compensationHandlerOverridesTheMethodTheEngineCalls} shows the cause.
     */
    @Test
    void compensationEventsCounted() throws IOException {
        assertSucceeded(runJupiter(CompensationFixture.class));

        CoverageStateResult report = report(CompensationFixture.class);
        List<Event> boundary = report.getEvents("coverageCompensation").stream()
                .filter(event -> event.getDefinitionKey().equals("compensateShipping"))
                .toList();
        if (LITERAL) {
            // the 3.0.1 handler's override is never called: no event for the boundary event, in total or distinct
            assertThat(boundary).isEmpty();
            assertThat(report.getEventsDistinct("coverageCompensation"))
                    .filteredOn(event -> event.getDefinitionKey().equals("compensateShipping"))
                    .isEmpty();
        } else {
            // CompensationEventCoverageHandler: one START and one END on the compensation boundary event
            assertThat(boundary).extracting(Event::getType).containsExactly(EventType.START, EventType.END);
            assertThat(boundary).extracting(Event::getElementType).containsOnly("boundaryEvent");
            assertThat(report.getEventsDistinct("coverageCompensation"))
                    .filteredOn(event -> event.getDefinitionKey().equals("compensateShipping"))
                    .hasSize(1);
        }
        // and the compensation itself ran: Operaton's handler behind the facade, in both
        assertThat(distinctKeys(report, "coverageCompensation")).contains("undoShipping", "end");
    }

    /**
     * The cause of the literal-3.0.1 outcome of {@link #compensationEventsCounted}: Camunda's
     * {@code CompensationEventHandler} (the bridge declares the 7.24 API, pinned by PortedTypesMatchCamundaApiTest)
     * has the six-argument {@code handleEvent} only. The 3.0.1 coverage handler declares a five-argument overload,
     * which overrides nothing and is never called; the relocated jar declares the six-argument override.
     */
    @Test
    void compensationHandlerOverridesTheMethodTheEngineCalls() throws ClassNotFoundException {
        Class<?> camunda = Class.forName("org.camunda.bpm.engine.impl.event.CompensationEventHandler");
        assertThat(handleEventArities(camunda)).containsExactly(6);

        Class<?> coverage = Class.forName(
                "org.camunda.community.process_test_coverage.engine.platform7.CompensationEventCoverageHandler");
        assertThat(coverage.getSuperclass()).isEqualTo(camunda);
        assertThat(handleEventArities(coverage)).containsExactly(LITERAL ? 5 : 6);
    }

    private static List<Integer> handleEventArities(Class<?> type) {
        return java.util.Arrays.stream(type.getDeclaredMethods())
                .filter(method -> method.getName().equals("handleEvent"))
                .map(java.lang.reflect.Method::getParameterCount)
                .sorted()
                .toList();
    }

    /**
     * The extension registers a model only when an element of it is walked, so no run ends with a registered model and
     * no walked element, and a coverage of {@code 0.0} cannot be reached: an instance that is started and stays before
     * its asynchronous start event leaves no model, the suite's coverage is 0 of 0 (NaN), and the extension logs a
     * warning and writes no report (the test itself succeeds). The 0.0 of the plan is therefore pinned as "no report".
     */
    @Test
    void noNodeWalkedWritesNoReportInsteadOfZero() throws IOException {
        assertSucceeded(runJupiter(NothingWalkedFixture.class));
        assertThat(REPORTS.resolve(NothingWalkedFixture.class.getName()).resolve("report.json"))
                .as("no report for a suite without a walked element")
                .doesNotExist();
        assertThat(REPORTS.resolve(NothingWalkedFixture.class.getName())).doesNotExist();
    }

    @Test
    void allNodesWalkedIsOne() throws IOException {
        assertSucceeded(runJupiter(EverythingWalkedFixture.class));

        CoverageStateResult report = report(EverythingWalkedFixture.class);
        assertThat(report.calculateCoverage(report.getModels())).isEqualTo(1.0);
        assertThat(distinctKeys(report, "coverageLoop"))
                .containsExactlyInAnyOrder(
                        "start", "decide", "review", "end", "toDecide", "toReview", "toEnd", "backToDecide");
    }

    /**
     * Parent: start, call activity, end and two flows (5 elements); child: start, end and one flow (3 elements). The
     * run walks all of them, so each model is covered 5 of 5 and 3 of 3, together 8 of 8.
     */
    @Test
    void callActivityCountedInParentAndChild() throws IOException {
        assertSucceeded(runJupiter(CallActivityFixture.class));

        CoverageStateResult report = report(CallActivityFixture.class);
        Map<String, Model> models = new java.util.TreeMap<>();
        report.getModels().forEach(model -> models.put(model.getKey(), model));
        assertThat(models).containsOnlyKeys("coverageParent", "coverageChild");
        assertThat(models.get("coverageParent").getTotalElementCount()).isEqualTo(5);
        assertThat(models.get("coverageChild").getTotalElementCount()).isEqualTo(3);

        assertThat(distinctKeys(report, "coverageParent"))
                .containsExactlyInAnyOrder("parentStart", "parentToCall", "callChild", "parentToEnd", "parentEnd");
        assertThat(distinctKeys(report, "coverageChild"))
                .containsExactlyInAnyOrder("childStart", "childToEnd", "childEnd");
        assertThat(report.calculateCoverage(models.get("coverageParent"))).isEqualTo(1.0);
        assertThat(report.calculateCoverage(models.get("coverageChild"))).isEqualTo(1.0);
        assertThat(report.calculateCoverage(report.getModels())).isEqualTo(1.0);
    }

    @Test
    void coverageOfFailedTestStillReported() throws IOException {
        runJupiter(FailingFixture.class)
                .assertStatistics(stats -> stats.succeeded(0).failed(1));

        CoverageStateResult report = report(FailingFixture.class);
        // start, decide, review, toDecide, toReview: 5 of 8
        assertThat(report.calculateCoverage(report.getModels())).isEqualTo(0.625);
        assertThat(distinctKeys(report, "coverageLoop"))
                .containsExactlyInAnyOrder("start", "decide", "review", "toDecide", "toReview");
    }

    @Test
    void subclassInitHookAndFieldReachEngine() {
        RecordingParseListener listener = new RecordingParseListener();
        HookedConfiguration configuration = new HookedConfiguration(listener);
        String name = "cb-coverage-hook-" + UUID.randomUUID();
        configuration
                .setProcessEngineName(name)
                .setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000")
                .setDatabaseSchemaUpdate("true")
                .setJobExecutorActivate(false)
                .setEnforceHistoryTimeToLive(false);

        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            // the overridden init() ran once, inside Operaton's build
            assertThat(configuration.initCalls).isEqualTo(1);
            assertThat(engine.getName()).isEqualTo(name);
            assertThat(org.operaton.bpm.engine.ProcessEngines.getProcessEngine(name))
                    .isNotNull();
            // the protected field it wrote reached the engine: the parse listener sees the deployment
            engine.getRepositoryService()
                    .createDeployment()
                    .addClasspathResource(LOOP)
                    .deploy();
            assertThat(listener.parsed).containsExactly("coverageLoop");
            // read back after init: the field holds the list the engine uses
            // (with the bridge's swap listener and Operaton's failed-job listener, which the engine adds in init)
            assertThat(configuration.getCustomPostBPMNParseListeners())
                    .hasSize(3)
                    .first()
                    .isSameAs(listener);
        } finally {
            engine.close();
        }
    }

    /**
     * The extension's two Spring configuration classes (subclasses of Camunda 7's SpringProcessEngineConfiguration),
     * built as a Spring application without the starter would build them: their init() installs the coverage parse
     * listener and the compensation handler in the Operaton engine.
     */
    @Test
    void springConfigurationSubclassesInstallCoverage() {
        List<org.camunda.bpm.engine.spring.SpringProcessEngineConfiguration> configurations = List.of(
                new org.camunda.community.process_test_coverage.engine.platform7
                        .SpringProcessWithCoverageEngineConfiguration(),
                new org.camunda.community.process_test_coverage.junit4.platform7.spring
                        .SpringProcessWithCoverageEngineConfiguration());
        for (org.camunda.bpm.engine.spring.SpringProcessEngineConfiguration configuration : configurations) {
            String name = "cb-coverage-spring-" + UUID.randomUUID();
            javax.sql.DataSource dataSource = new org.springframework.jdbc.datasource.SimpleDriverDataSource(
                    new org.h2.Driver(), "jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000", "sa", "");
            org.springframework.context.support.GenericApplicationContext applicationContext =
                    new org.springframework.context.support.GenericApplicationContext();
            applicationContext.refresh();
            configuration.setApplicationContext(applicationContext);
            configuration.setDataSource(dataSource);
            configuration.setTransactionManager(
                    new org.springframework.jdbc.datasource.DataSourceTransactionManager(dataSource));
            configuration
                    .setProcessEngineName(name)
                    .setDatabaseSchemaUpdate("true")
                    .setJobExecutorActivate(false)
                    .setEnforceHistoryTimeToLive(false);

            ProcessEngine engine = configuration.buildProcessEngine();
            try {
                assertThat(engine.getProcessEngineConfiguration()).isSameAs(configuration);
                assertThat(configuration.getCustomPostBPMNParseListeners())
                        .filteredOn(
                                org.camunda.community.process_test_coverage.engine.platform7
                                                .ElementCoverageParseListener.class::isInstance)
                        .hasSize(1);
                assertThat(configuration.getEventHandler("compensate"))
                        .isInstanceOf(
                                org.camunda.community.process_test_coverage.engine.platform7
                                        .CompensationEventCoverageHandler.class);
            } finally {
                engine.close();
            }
        }
    }

    /** The JUnit 5 extension as its README declares it, over this module's camunda.cfg.xml. */
    @ExtendWith(ProcessEngineCoverageExtension.class)
    static class Junit5Fixture {
        ProcessEngine engine;

        @Test
        @Deployment(resources = LOOP)
        void loopsOnceThroughTheReview() {
            walkLoop(engine.getRuntimeService(), engine.getTaskService());
        }
    }

    /** As Junit5Fixture, but compensating. */
    @ExtendWith(ProcessEngineCoverageExtension.class)
    static class CompensationFixture {
        ProcessEngine engine;

        @Test
        @Deployment(resources = COMPENSATION)
        void compensatesShipping() {
            String id = engine.getRuntimeService()
                    .startProcessInstanceByKey("coverageCompensation")
                    .getId();
            assertThat(engine.getHistoryService()
                            .createHistoricProcessInstanceQuery()
                            .processInstanceId(id)
                            .singleResult()
                            .getEndTime())
                    .isNotNull();
        }
    }

    /** A process instance that is started and does not get past its asynchronous start event. */
    @ExtendWith(ProcessEngineCoverageExtension.class)
    static class NothingWalkedFixture {
        ProcessEngine engine;

        @Test
        @Deployment(resources = "coverage-async.bpmn")
        void startsButWalksNothing() {
            String id = engine.getRuntimeService()
                    .startProcessInstanceByKey("coverageAsync")
                    .getId();
            assertThat(engine.getManagementService()
                            .createJobQuery()
                            .processInstanceId(id)
                            .count())
                    .isEqualTo(1);
        }
    }

    /** The review is accepted at once: every node and every flow is walked. */
    @ExtendWith(ProcessEngineCoverageExtension.class)
    static class EverythingWalkedFixture {
        ProcessEngine engine;

        @Test
        @Deployment(resources = LOOP)
        void walksEveryElement() {
            RuntimeService runtime = engine.getRuntimeService();
            TaskService tasks = engine.getTaskService();
            String id = runtime.startProcessInstanceByKey("coverageLoop", Map.of("done", false))
                    .getId();
            tasks.complete(
                    tasks.createTaskQuery().processInstanceId(id).singleResult().getId(), Map.of("done", true));
            assertThat(engine.getHistoryService()
                            .createHistoricProcessInstanceQuery()
                            .processInstanceId(id)
                            .singleResult()
                            .getEndTime())
                    .isNotNull();
        }
    }

    /** A parent process that calls a child. */
    @ExtendWith(ProcessEngineCoverageExtension.class)
    static class CallActivityFixture {
        ProcessEngine engine;

        @Test
        @Deployment(resources = {"coverage-parent.bpmn", "coverage-child.bpmn"})
        void parentCallsChild() {
            String id = engine.getRuntimeService()
                    .startProcessInstanceByKey("coverageParent")
                    .getId();
            assertThat(engine.getHistoryService()
                            .createHistoricProcessInstanceQuery()
                            .processInstanceId(id)
                            .singleResult()
                            .getEndTime())
                    .isNotNull();
        }
    }

    /** A test that walks part of the process and then fails. */
    @ExtendWith(ProcessEngineCoverageExtension.class)
    static class FailingFixture {
        ProcessEngine engine;

        @Test
        @Deployment(resources = LOOP)
        void failsAfterReachingTheReview() {
            engine.getRuntimeService().startProcessInstanceByKey("coverageLoop", Map.of("done", false));
            throw new AssertionError("deliberately failed after reaching the review");
        }
    }

    /** The JUnit 4 rule as its README declares it: one object as class rule and rule. */
    public static class Junit4Fixture {
        @ClassRule
        @Rule
        public static TestCoverageProcessEngineRule rule =
                TestCoverageProcessEngineRuleBuilder.create().build();

        @org.junit.Test
        @Deployment(resources = LOOP)
        public void loopsOnceThroughTheReview() {
            walkLoop(rule.getRuntimeService(), rule.getTaskService());
        }
    }

    /** A Spring Boot application: Operaton's starter, the bridge starter and process-test-coverage's starter. */
    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class CoverageApp {}

    /** A Spring Boot test: the coverage starter's test execution listener is picked up from spring.factories. */
    @SpringBootTest(
            classes = CoverageApp.class,
            webEnvironment = SpringBootTest.WebEnvironment.NONE,
            properties = {
                "spring.datasource.url=jdbc:h2:mem:cb-coverage-boot;DB_CLOSE_DELAY=-1",
                "operaton.bpm.process-engine-name=cbcoverageboot",
                "operaton.bpm.database.schema-update=true",
                "operaton.bpm.job-execution.enabled=false",
                "operaton.bpm.auto-deployment-enabled=false",
                "operaton.bpm.generic-properties.properties.enforce-history-time-to-live=false"
            })
    static class SpringFixture {
        @Autowired
        RepositoryService repositoryService;

        @Autowired
        RuntimeService runtimeService;

        @Autowired
        TaskService taskService;

        @Test
        void loopsOnceThroughTheReview() {
            repositoryService.createDeployment().addClasspathResource(LOOP).deploy();
            walkLoop(runtimeService, taskService);
        }
    }

    /** start, decide, review; the review sends it back once: 3 of 4 nodes, 3 of 4 flows. */
    static void walkLoop(RuntimeService runtime, TaskService tasks) {
        String id = runtime.startProcessInstanceByKey("coverageLoop", Map.of("done", false))
                .getId();
        tasks.complete(
                tasks.createTaskQuery().processInstanceId(id).singleResult().getId(), Map.of("done", false));
        assertThat(tasks.createTaskQuery().processInstanceId(id).count()).isEqualTo(1);
    }

    /** A subclass of Camunda 7's configuration that overrides init() and writes a protected field there. */
    static final class HookedConfiguration extends StandaloneInMemProcessEngineConfiguration {
        private final RecordingParseListener listener;
        int initCalls;

        HookedConfiguration(RecordingParseListener listener) {
            this.listener = listener;
        }

        @Override
        protected void init() {
            initCalls++;
            postParseListeners = new ArrayList<>(List.of(listener));
            super.init();
        }
    }

    static final class RecordingParseListener extends AbstractBpmnParseListener {
        final List<String> parsed = new ArrayList<>();

        @Override
        public void parseProcess(
                Element processElement,
                org.camunda.bpm.engine.impl.persistence.entity.ProcessDefinitionEntity processDefinition) {
            parsed.add(processDefinition.getKey());
        }
    }

    /** The fixture's single test succeeded; a failure shows its cause. */
    private static void assertSucceeded(org.junit.platform.testkit.engine.Events events) {
        assertThat(events.failed().stream()
                        .map(event -> event.getPayload(org.junit.platform.engine.TestExecutionResult.class)
                                .flatMap(org.junit.platform.engine.TestExecutionResult::getThrowable)
                                .map(Throwable::toString)
                                .orElseThrow())
                        .toList())
                .isEmpty();
        events.assertStatistics(stats -> stats.succeeded(1).failed(0));
    }

    private static org.junit.platform.testkit.engine.Events runJupiter(Class<?> fixture) throws IOException {
        clean(fixture);
        return EngineTestKit.engine("junit-jupiter")
                .selectors(selectClass(fixture))
                .execute()
                .testEvents();
    }

    private static CoverageStateResult report(Class<?> suite) throws IOException {
        Path json = REPORTS.resolve(suite.getName()).resolve("report.json");
        assertThat(json).as("the coverage report of %s", suite.getName()).isRegularFile();
        return CoverageStateJsonExporter.readCoverageStateResult(Files.readString(json, StandardCharsets.UTF_8));
    }

    private static List<String> distinctKeys(CoverageStateResult report, String modelKey) {
        return report.getEventsDistinct(modelKey).stream()
                .map(Event::getDefinitionKey)
                .toList();
    }

    private static void clean(Class<?> suite) throws IOException {
        Path dir = REPORTS.resolve(suite.getName());
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> files = Files.walk(dir)) {
            for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(file);
            }
        }
    }
}
