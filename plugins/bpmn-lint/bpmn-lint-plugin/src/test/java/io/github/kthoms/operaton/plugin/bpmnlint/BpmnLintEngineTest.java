/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint;

import static io.github.kthoms.operaton.plugin.bpmnlint.Models.process;
import static io.github.kthoms.operaton.plugin.bpmnlint.Models.xml;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.slf4j.LoggerFactory;

/** Deploys BPMN to a real embedded engine (H2) with the plugin in its default configuration. */
class BpmnLintEngineTest {

    static final List<LintReport> REPORTS = new CopyOnWriteArrayList<>();

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .randomEngineName()
            .configurator(cfg -> {
                BpmnLintPlugin plugin = new BpmnLintPlugin();
                plugin.setReportListener((name, report) -> REPORTS.add(report));
                cfg.getProcessEnginePlugins().add(plugin);
            })
            .closeEngineAfterAllTests()
            .build();

    private ProcessEngine processEngine;
    private ListAppender<ILoggingEvent> log;
    private Logger logger;

    @BeforeEach
    void setUp() {
        processEngine = engine.getProcessEngine();
        REPORTS.clear();
        logger = (Logger) LoggerFactory.getLogger(BpmnLintDeployer.class);
        log = new ListAppender<>();
        log.start();
        logger.addAppender(log);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(log);
        for (Deployment deployment :
                processEngine.getRepositoryService().createDeploymentQuery().list()) {
            processEngine.getRepositoryService().deleteDeployment(deployment.getId(), true);
        }
    }

    /** A named, assigned start-task-end process, with the given extra attributes on the user task. */
    static String order(String id, String taskElement) {
        return xml(process(id, "isExecutable=\"true\" operaton:historyTimeToLive=\"P30D\"", """
                <bpmn:startEvent id="start" name="Order received"><bpmn:outgoing>f1</bpmn:outgoing></bpmn:startEvent>
                <bpmn:sequenceFlow id="f1" sourceRef="start" targetRef="task"/>
                """ + taskElement + """
                <bpmn:sequenceFlow id="f2" sourceRef="task" targetRef="end"/>
                <bpmn:endEvent id="end" name="Order done"><bpmn:incoming>f2</bpmn:incoming></bpmn:endEvent>
                """));
    }

    static final String GOOD_TASK =
            "<bpmn:userTask id=\"task\" name=\"Check order\" operaton:assignee=\"demo\"><bpmn:incoming>f1</bpmn:incoming><bpmn:outgoing>f2</bpmn:outgoing></bpmn:userTask>";
    static final String NO_IMPLEMENTATION =
            "<bpmn:serviceTask id=\"task\" name=\"Charge card\"><bpmn:incoming>f1</bpmn:incoming><bpmn:outgoing>f2</bpmn:outgoing></bpmn:serviceTask>";
    static final String UNASSIGNED_UNNAMED =
            "<bpmn:userTask id=\"task\"><bpmn:incoming>f1</bpmn:incoming><bpmn:outgoing>f2</bpmn:outgoing></bpmn:userTask>";

    private Deployment deploy(String resourceName, String bpmn) {
        return processEngine
                .getRepositoryService()
                .createDeployment()
                .name("lint-test")
                .addString(resourceName, bpmn)
                .deploy();
    }

    private long deployments() {
        return processEngine.getRepositoryService().createDeploymentQuery().count();
    }

    private List<String> warnings() {
        return log.list.stream()
                .filter(event -> event.getLevel() == Level.WARN)
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
    }

    @Test
    void aCleanModelIsDeployedWithoutAReport() {
        Deployment deployment = deploy("order.bpmn", order("order", GOOD_TASK));

        assertThat(processEngine
                        .getRepositoryService()
                        .createProcessDefinitionQuery()
                        .deploymentId(deployment.getId())
                        .singleResult()
                        .getKey())
                .isEqualTo("order");
        assertThat(REPORTS).isEmpty();
        assertThat(warnings()).isEmpty();
    }

    @Test
    void aModelWithErrorsIsRejectedAndNothingIsDeployed() {
        assertThatThrownBy(() -> deploy("order.bpmn", order("order", NO_IMPLEMENTATION)))
                .isInstanceOf(BpmnLintException.class)
                .hasMessageContaining("BPMN lint rejected deployment 'lint-test': 1 error(s), 0 warning(s)")
                .hasMessageContaining(
                        "[ERROR] service-task-implementation order.bpmn#task: Service task has no implementation")
                .satisfies(e -> {
                    LintReport report = ((BpmnLintException) e).getReport();
                    assertThat(report.errors()).singleElement().satisfies(finding -> {
                        assertThat(finding.ruleId()).isEqualTo("service-task-implementation");
                        assertThat(finding.resource()).isEqualTo("order.bpmn");
                        assertThat(finding.elementId()).isEqualTo("task");
                    });
                });

        assertThat(deployments()).isZero();
        assertThat(processEngine
                        .getRepositoryService()
                        .createProcessDefinitionQuery()
                        .count())
                .isZero();
        assertThat(REPORTS).hasSize(1);
    }

    @Test
    void warningsDeployTheModelAreLoggedAndReported() {
        Deployment deployment = deploy("order.bpmn", order("order", UNASSIGNED_UNNAMED));

        assertThat(deployment.getId()).isNotNull();
        assertThat(deployments()).isEqualTo(1);
        assertThat(REPORTS).singleElement().satisfies(report -> {
            assertThat(report.hasErrors()).isFalse();
            assertThat(report.warnings())
                    .extracting(Finding::ruleId, Finding::elementId)
                    .containsExactlyInAnyOrder(
                            org.assertj.core.groups.Tuple.tuple("element-name", "task"),
                            org.assertj.core.groups.Tuple.tuple("user-task-assignment", "task"));
        });
        assertThat(warnings())
                .containsExactlyInAnyOrder(
                        "[WARNING] element-name order.bpmn#task: userTask has no name.",
                        "[WARNING] user-task-assignment order.bpmn#task: User task has no assignee, candidate users or"
                                + " candidate groups; nobody will find it in a task list.");
    }

    @Test
    void errorsAndWarningsOfSeveralResourcesAreReportedTogether() {
        assertThatThrownBy(() -> processEngine
                        .getRepositoryService()
                        .createDeployment()
                        .addString("good.bpmn", order("good", UNASSIGNED_UNNAMED))
                        .addString("bad.bpmn20.xml", order("bad", NO_IMPLEMENTATION))
                        .deploy())
                .isInstanceOf(BpmnLintException.class)
                .satisfies(e -> assertThat(((BpmnLintException) e).getReport().findings())
                        .extracting(Finding::resource, Finding::ruleId)
                        .containsExactlyInAnyOrder(
                                org.assertj.core.groups.Tuple.tuple("good.bpmn", "element-name"),
                                org.assertj.core.groups.Tuple.tuple("good.bpmn", "user-task-assignment"),
                                org.assertj.core.groups.Tuple.tuple("bad.bpmn20.xml", "service-task-implementation")));

        assertThat(deployments()).isZero();
    }

    @Test
    void aCallActivityResolvesWithinTheDeploymentAndAgainstDeployedProcesses() {
        String call =
                "<bpmn:callActivity id=\"task\" name=\"Bill\" calledElement=\"billing\"><bpmn:incoming>f1</bpmn:incoming><bpmn:outgoing>f2</bpmn:outgoing></bpmn:callActivity>";

        // same deployment
        processEngine
                .getRepositoryService()
                .createDeployment()
                .addString("order.bpmn", order("order", call))
                .addString("billing.bpmn", order("billing", GOOD_TASK))
                .deploy();
        assertThat(REPORTS).isEmpty();

        // already deployed
        processEngine
                .getRepositoryService()
                .createDeployment()
                .addString("order2.bpmn", order("order2", call))
                .deploy();
        assertThat(REPORTS).isEmpty();
    }

    @Test
    void aCallActivityOfAnUnknownProcessIsAWarning() {
        String call =
                "<bpmn:callActivity id=\"task\" name=\"Bill\" calledElement=\"billing\"><bpmn:incoming>f1</bpmn:incoming><bpmn:outgoing>f2</bpmn:outgoing></bpmn:callActivity>";

        deploy("order.bpmn", order("order", call));

        assertThat(REPORTS)
                .singleElement()
                .satisfies(report -> assertThat(report.findings())
                        .singleElement()
                        .satisfies(finding -> {
                            assertThat(finding.ruleId()).isEqualTo("call-activity-called-element");
                            assertThat(finding.severity()).isEqualTo(Severity.WARNING);
                            assertThat(finding.elementId()).isEqualTo("task");
                        }));
    }

    @Test
    void resourcesThatAreNotBpmnAreNotLinted() {
        Deployment deployment = processEngine
                .getRepositoryService()
                .createDeployment()
                .addString("order.bpmn", order("order", GOOD_TASK))
                .addString("notes.txt", "<bpmn:serviceTask/> not a model")
                .deploy();

        assertThat(deployment.getId()).isNotNull();
        assertThat(REPORTS).isEmpty();
    }

    @Test
    void aResourceThatIsNotParseableFailsTheDeploymentWithItsName() {
        assertThatThrownBy(() -> deploy("broken.bpmn", "<definitions"))
                .isInstanceOf(ProcessEngineException.class)
                .hasMessageContaining("BPMN lint: cannot parse 'broken.bpmn'");

        assertThat(deployments()).isZero();
    }
}
