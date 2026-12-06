/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint;

import static io.github.kthoms.operaton.plugin.bpmnlint.BpmnLintEngineTest.GOOD_TASK;
import static io.github.kthoms.operaton.plugin.bpmnlint.BpmnLintEngineTest.UNASSIGNED_UNNAMED;
import static io.github.kthoms.operaton.plugin.bpmnlint.BpmnLintEngineTest.order;
import static io.github.kthoms.operaton.plugin.bpmnlint.Models.xml;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.repository.ProcessDefinition;
import org.slf4j.LoggerFactory;

/** Engines with non-default plugin settings, each on its own in-memory H2 database. */
class BpmnLintConfiguredEngineTest {

    private final List<ProcessEngine> engines = new CopyOnWriteArrayList<>();
    private final List<LintReport> reports = new CopyOnWriteArrayList<>();
    private ListAppender<ILoggingEvent> log;
    private Logger logger;

    @BeforeEach
    void captureLog() {
        logger = (Logger) LoggerFactory.getLogger(BpmnLintDeployer.class);
        log = new ListAppender<>();
        log.start();
        logger.addAppender(log);
    }

    @AfterEach
    void closeEngines() {
        logger.detachAppender(log);
        engines.forEach(ProcessEngine::close);
    }

    private ProcessEngine engine(String database, BpmnLintPlugin plugin) {
        ProcessEngineConfigurationImpl cfg = new StandaloneInMemProcessEngineConfiguration();
        cfg.setProcessEngineName("lint-" + UUID.randomUUID());
        cfg.setJdbcUrl("jdbc:h2:mem:" + database + ";DB_CLOSE_DELAY=-1");
        cfg.setDatabaseSchemaUpdate("true");
        cfg.setJobExecutorActivate(false);
        cfg.setHistory("full");
        cfg.getProcessEnginePlugins().add(plugin);
        ProcessEngine engine = cfg.buildProcessEngine();
        engines.add(engine);
        return engine;
    }

    private BpmnLintPlugin plugin(boolean failOnError, boolean failOnWarning) {
        BpmnLintPlugin plugin = new BpmnLintPlugin();
        plugin.setFailOnError(failOnError);
        plugin.setFailOnWarning(failOnWarning);
        plugin.setReportListener((name, report) -> reports.add(report));
        return plugin;
    }

    private static String database() {
        return "lint" + UUID.randomUUID().toString().replace("-", "");
    }

    private List<ILoggingEvent> logged(Level level) {
        return log.list.stream().filter(e -> e.getLevel() == level).toList();
    }

    /** A plugin that turns the unnamed-element warning into an error, so that an engine-valid model has an ERROR. */
    private BpmnLintPlugin strictNames(boolean failOnError, boolean failOnWarning) {
        BpmnLintPlugin plugin = plugin(failOnError, failOnWarning);
        plugin.setSeverities("element-name=ERROR");
        return plugin;
    }

    @Test
    void failOnErrorFalseDeploysAModelWithErrorsLogsThemAtWarnAndReportsThem() {
        ProcessEngine engine = engine(database(), strictNames(false, false));

        engine.getRepositoryService()
                .createDeployment()
                .addString("m.bpmn", order("m", UNASSIGNED_UNNAMED))
                .deploy();

        assertThat(engine.getRepositoryService().createProcessDefinitionQuery().count())
                .isEqualTo(1);
        assertThat(reports)
                .singleElement()
                .satisfies(report ->
                        assertThat(report.errors()).extracting(Finding::ruleId).containsExactly("element-name"));
        assertThat(logged(Level.ERROR)).isEmpty();
        assertThat(logged(Level.WARN))
                .extracting(ILoggingEvent::getFormattedMessage)
                .anyMatch(message -> message.startsWith("[ERROR] element-name m.bpmn#task:"));
    }

    @Test
    void failOnWarningRejectsAModelWithOnlyWarningsAndStillAcceptsAClean() {
        ProcessEngine engine = engine(database(), plugin(true, true));

        assertThatThrownBy(() -> engine.getRepositoryService()
                        .createDeployment()
                        .name("warned")
                        .addString("order.bpmn", order("order", UNASSIGNED_UNNAMED))
                        .deploy())
                .isInstanceOf(BpmnLintException.class)
                .hasMessageContaining("0 error(s), 2 warning(s)")
                .satisfies(e -> assertThat(((BpmnLintException) e).getReport().hasErrors())
                        .isFalse());
        assertThat(engine.getRepositoryService().createDeploymentQuery().count())
                .isZero();

        engine.getRepositoryService()
                .createDeployment()
                .addString("order.bpmn", order("order", GOOD_TASK))
                .deploy();
        assertThat(engine.getRepositoryService().createDeploymentQuery().count())
                .isEqualTo(1);
    }

    @Test
    void aListenerThatThrowsFailsTheDeploymentAndNothingIsStored() {
        BpmnLintPlugin plugin = new BpmnLintPlugin();
        plugin.setReportListener((name, report) -> {
            throw new IllegalStateException("listener boom");
        });
        ProcessEngine engine = engine(database(), plugin);

        assertThatThrownBy(() -> engine.getRepositoryService()
                        .createDeployment()
                        .addString("order.bpmn", order("order", UNASSIGNED_UNNAMED))
                        .deploy())
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("listener boom");

        assertThat(engine.getRepositoryService().createDeploymentQuery().count())
                .isZero();
    }

    @Test
    void aTenantDeploymentResolvesCalledProcessesOfItsTenantAndOfNoTenantButNotOfAnotherTenant() {
        ProcessEngine engine = engine(database(), plugin(true, false));
        String call =
                "<bpmn:callActivity id=\"task\" name=\"Bill\" calledElement=\"billing\"><bpmn:incoming>f1</bpmn:incoming><bpmn:outgoing>f2</bpmn:outgoing></bpmn:callActivity>";

        // callee only in another tenant: unresolvable for tenant t1
        engine.getRepositoryService()
                .createDeployment()
                .tenantId("other")
                .addString("billing.bpmn", order("billing", GOOD_TASK))
                .deploy();
        engine.getRepositoryService()
                .createDeployment()
                .tenantId("t1")
                .addString("order1.bpmn", order("order1", call))
                .deploy();
        assertThat(reports)
                .singleElement()
                .satisfies(report -> assertThat(report.findings())
                        .extracting(Finding::ruleId, Finding::elementId)
                        .containsExactly(org.assertj.core.groups.Tuple.tuple("call-activity-called-element", "task")));
        reports.clear();

        // callee in the same tenant
        engine.getRepositoryService()
                .createDeployment()
                .tenantId("t1")
                .addString("billing.bpmn", order("billing", GOOD_TASK))
                .deploy();
        engine.getRepositoryService()
                .createDeployment()
                .tenantId("t1")
                .addString("order2.bpmn", order("order2", call))
                .deploy();
        assertThat(reports).isEmpty();

        // callee without tenant, caller in tenant t2
        engine.getRepositoryService()
                .createDeployment()
                .addString("billing.bpmn", order("billing", GOOD_TASK))
                .deploy();
        engine.getRepositoryService()
                .createDeployment()
                .tenantId("t2")
                .addString("order3.bpmn", order("order3", call))
                .deploy();
        assertThat(reports).isEmpty();
    }

    @Test
    void aDeploymentThatIsLoadedFromTheDatabaseIsNotLintedAgain() {
        String database = database();
        // engine A deploys a model with a lint error in report-only mode
        ProcessEngine a = engine(database, strictNames(false, false));
        a.getRepositoryService()
                .createDeployment()
                .addString("m.bpmn", order("m", UNASSIGNED_UNNAMED))
                .deploy();
        ProcessDefinition definition =
                a.getRepositoryService().createProcessDefinitionQuery().singleResult();
        reports.clear();
        log.list.clear();

        // engine B, strict, on the same database, has an empty deployment cache and parses the stored deployment
        ProcessEngine b = engine(database, plugin(true, true));
        b.getRuntimeService().startProcessInstanceById(definition.getId());

        assertThat(reports).isEmpty();
        assertThat(log.list).isEmpty();
    }

    @Test
    void aProcessWithoutIsExecutableIsNotDeployedByTheEngineAndNotLinted() {
        ProcessEngine engine = engine(database(), plugin(true, false));
        String model = xml(Models.process("noflag", "", "<bpmn:startEvent id=\"s\" name=\"S\"/>"));

        engine.getRepositoryService()
                .createDeployment()
                .addString("noflag.bpmn", model)
                .deploy();

        // a new deployment ignores a process without isExecutable (BpmnParse), so there is nothing to lint either
        assertThat(engine.getRepositoryService().createProcessDefinitionQuery().count())
                .isZero();
        assertThat(reports).isEmpty();
    }
}
