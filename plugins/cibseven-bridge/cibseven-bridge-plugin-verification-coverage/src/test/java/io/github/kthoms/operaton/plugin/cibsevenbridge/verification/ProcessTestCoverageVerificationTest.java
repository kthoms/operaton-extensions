/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.verification;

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
import org.cibseven.bpm.engine.ProcessEngine;
import org.cibseven.bpm.engine.RepositoryService;
import org.cibseven.bpm.engine.RuntimeService;
import org.cibseven.bpm.engine.TaskService;
import org.cibseven.bpm.engine.impl.bpmn.parser.AbstractBpmnParseListener;
import org.cibseven.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.cibseven.bpm.engine.impl.util.xml.Element;
import org.cibseven.bpm.engine.test.Deployment;
import org.cibseven.community.process_test_coverage.core.export.CoverageStateJsonExporter;
import org.cibseven.community.process_test_coverage.core.export.CoverageStateResult;
import org.cibseven.community.process_test_coverage.core.model.Event;
import org.cibseven.community.process_test_coverage.core.model.EventType;
import org.cibseven.community.process_test_coverage.junit4.platform7.rules.TestCoverageProcessEngineRule;
import org.cibseven.community.process_test_coverage.junit4.platform7.rules.TestCoverageProcessEngineRuleBuilder;
import org.cibseven.community.process_test_coverage.junit5.platform7.ProcessEngineCoverageExtension;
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
 * The released CIB seven process-test-coverage 2.2.0 (its JUnit 5 extension, JUnit 4 rule and Spring test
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
     * Every released artifact of the extension that the three entry artifacts (JUnit 5, JUnit 4, starter) bring in
     * resolves to its own jar, so the other tests of this class run on all of them: core (the coverage model the
     * assertions read), engine-platform-7 (the parse listener and configuration the engines in
     * {@code subclassInitHookAndFieldReachEngine} and {@code springConfigurationSubclassesInstallCoverage} install),
     * junit5-common (the extension builder), report-generator (the report the assertions read), spring-test-platform-7
     * and spring-test-common (the listener {@code springTestListenerReportsCoverage} runs).
     */
    @Test
    void everyArtifactOfTheExtensionIsOnTheClassPathAndUsed() throws ClassNotFoundException {
        String base = "org.cibseven.community.process_test_coverage.";
        java.util.Map<String, String> classToJar = java.util.Map.of(
                base + "core.model.Event", "cibseven-process-test-coverage-core-",
                base + "engine.platform7.ElementCoverageParseListener",
                        "cibseven-process-test-coverage-engine-platform-7-",
                base + "engine.platform7.ProcessCoverageInMemProcessEngineConfiguration",
                        "cibseven-process-test-coverage-engine-platform-7-",
                base + "junit5.common.ProcessEngineCoverageExtensionBuilder",
                        "cibseven-process-test-coverage-junit5-common-",
                base + "report.CoverageReportUtil", "cibseven-process-test-coverage-report-generator-",
                base + "spring_test.platform7.ProcessEngineCoverageTestExecutionListener",
                        "cibseven-process-test-coverage-spring-test-platform-7-",
                base + "spring_test.common.BaseProcessEngineCoverageTestExecutionListener",
                        "cibseven-process-test-coverage-spring-test-common-");
        for (java.util.Map.Entry<String, String> entry : classToJar.entrySet()) {
            Class<?> type = Class.forName(entry.getKey());
            assertThat(java.nio.file.Path.of(java.net.URI.create(type.getProtectionDomain()
                                    .getCodeSource()
                                    .getLocation()
                                    .toString()))
                            .getFileName()
                            .toString())
                    .as("jar of %s", entry.getKey())
                    .startsWith(entry.getValue());
        }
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

    @Test
    void compensationEventsCounted() throws IOException {
        assertSucceeded(runJupiter(CompensationFixture.class));

        CoverageStateResult report = report(CompensationFixture.class);
        List<Event> boundary = report.getEvents("coverageCompensation").stream()
                .filter(event -> event.getDefinitionKey().equals("compensateShipping"))
                .toList();
        // CompensationEventCoverageHandler: one START and one END on the compensation boundary event
        assertThat(boundary).extracting(Event::getType).containsExactly(EventType.START, EventType.END);
        assertThat(boundary).extracting(Event::getElementType).containsOnly("boundaryEvent");
        assertThat(report.getEventsDistinct("coverageCompensation"))
                .filteredOn(event -> event.getDefinitionKey().equals("compensateShipping"))
                .hasSize(1);
        // and the compensation itself ran: Operaton's handler behind super.handleEvent
        assertThat(distinctKeys(report, "coverageCompensation")).contains("undoShipping", "end");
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
     * The extension's two Spring configuration classes (subclasses of CIB seven's SpringProcessEngineConfiguration),
     * built as a Spring application without the starter would build them: their init() installs the coverage parse
     * listener and the compensation handler in the Operaton engine.
     */
    @Test
    void springConfigurationSubclassesInstallCoverage() {
        List<org.cibseven.bpm.engine.spring.SpringProcessEngineConfiguration> configurations = List.of(
                new org.cibseven.community.process_test_coverage.engine.platform7
                        .SpringProcessWithCoverageEngineConfiguration(),
                new org.cibseven.community.process_test_coverage.junit4.platform7.spring
                        .SpringProcessWithCoverageEngineConfiguration());
        for (org.cibseven.bpm.engine.spring.SpringProcessEngineConfiguration configuration : configurations) {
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
                                org.cibseven.community.process_test_coverage.engine.platform7
                                                .ElementCoverageParseListener.class::isInstance)
                        .hasSize(1);
                assertThat(configuration.getEventHandler("compensate"))
                        .isInstanceOf(
                                org.cibseven.community.process_test_coverage.engine.platform7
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

    /** A subclass of CIB seven's configuration that overrides init() and writes a protected field there. */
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
                org.cibseven.bpm.engine.impl.persistence.entity.ProcessDefinitionEntity processDefinition) {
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
