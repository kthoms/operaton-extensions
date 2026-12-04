/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.dmnxlsx;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.impl.ProcessEngineImpl;
import org.operaton.bpm.engine.repository.DecisionDefinition;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;
import org.operaton.bpm.model.dmn.instance.DecisionTable;

/** Deploys workbooks to a real embedded engine and evaluates the generated decisions. */
class XlsxDeploymentEngineTest {

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .randomEngineName()
            .configurator(cfg -> cfg.getProcessEnginePlugins().add(new XlsxDmnPlugin()))
            .closeEngineAfterAllTests()
            .build();

    ProcessEngine processEngine;

    @BeforeEach
    void setUp() {
        processEngine = engine.getProcessEngine();
    }

    @AfterEach
    void tearDown() {
        for (Deployment deployment :
                processEngine.getRepositoryService().createDeploymentQuery().list()) {
            processEngine.getRepositoryService().deleteDeployment(deployment.getId(), true);
        }
    }

    private Deployment deploy(String name, byte[] bytes) {
        return processEngine
                .getRepositoryService()
                .createDeployment()
                .addInputStream(name, Workbooks.stream(bytes))
                .deploy();
    }

    private Object discount(String tier, int amount) {
        return processEngine
                .getDecisionService()
                .evaluateDecisionByKey("discount")
                .variables(Variables.createVariables().putValue("tier", tier).putValue("amount", amount))
                .evaluate()
                .getSingleResult()
                .getSingleEntry();
    }

    @Test
    void deploymentContainsTheGeneratedDmnResourceAndTheDecisionIsDeployed() {
        Deployment deployment = deploy("discount.dmn.xlsx", Workbooks.discountTable());

        assertThat(processEngine.getRepositoryService().getDeploymentResourceNames(deployment.getId()))
                .containsExactlyInAnyOrder("discount.dmn.xlsx", "discount.dmn");
        DecisionDefinition definition = processEngine
                .getRepositoryService()
                .createDecisionDefinitionQuery()
                .deploymentId(deployment.getId())
                .singleResult();
        assertThat(definition.getKey()).isEqualTo("discount");
        assertThat(definition.getName()).isEqualTo("discount");
        assertThat(definition.getVersion()).isEqualTo(1);
        assertThat(definition.getResourceName()).isEqualTo("discount.dmn");
        assertThat(definition.getHistoryTimeToLive()).isEqualTo(180);
        DecisionTable table = processEngine
                .getRepositoryService()
                .getDmnModelInstance(definition.getId())
                .getModelElementsByType(DecisionTable.class)
                .iterator()
                .next();
        assertThat(table.getRules()).hasSize(6);
    }

    static Stream<Arguments> discounts() {
        return Stream.of(
                Arguments.of("gold", 1000, 0.15),
                Arguments.of("gold", 999, 0.1),
                Arguments.of("silver", 5000, 0.08),
                Arguments.of("silver", 10, 0.05),
                Arguments.of("standard", 5000, 0.03),
                Arguments.of("standard", 4999, 0));
    }

    @ParameterizedTest
    @MethodSource("discounts")
    void evaluatesTheDecisionWithExactOutputs(String tier, int amount, Number expected) {
        deploy("discount.dmn.xlsx", Workbooks.discountTable());

        Object result = discount(tier, amount);

        assertThat(((Number) result).doubleValue()).isEqualTo(expected.doubleValue());
    }

    @Test
    void anUnknownTierMatchesNoRule() {
        deploy("discount.dmn.xlsx", Workbooks.discountTable());

        assertThat(processEngine
                        .getDecisionService()
                        .evaluateDecisionByKey("discount")
                        .variables(Variables.createVariables()
                                .putValue("tier", "bronze")
                                .putValue("amount", 10))
                        .evaluate())
                .isEmpty();
    }

    @Test
    void businessRuleTaskEvaluatesTheConvertedDecision() {
        deploy("discount.dmn.xlsx", Workbooks.discountTable());
        BpmnModelInstance process = Bpmn.createExecutableProcess("price-order")
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .businessRuleTask("determineDiscount")
                .operatonDecisionRef("discount")
                .operatonMapDecisionResult("singleEntry")
                .operatonResultVariable("discount")
                .endEvent()
                .done();
        processEngine
                .getRepositoryService()
                .createDeployment()
                .addModelInstance("price-order.bpmn", process)
                .deploy();

        String instanceId = processEngine
                .getRuntimeService()
                .startProcessInstanceByKey(
                        "price-order",
                        Variables.createVariables().putValue("tier", "silver").putValue("amount", 2500))
                .getId();

        HistoricVariableInstance variable = processEngine
                .getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instanceId)
                .variableName("discount")
                .singleResult();
        assertThat(((Number) variable.getValue()).doubleValue()).isEqualTo(0.08);
        assertThat(processEngine
                        .getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(instanceId)
                        .finished()
                        .count())
                .isEqualTo(1);
    }

    @Test
    void redeployingCreatesANewVersion() {
        deploy("discount.dmn.xlsx", Workbooks.discountTable());
        deploy(
                "discount.dmn.xlsx",
                Workbooks.sheet(
                        "discount", new Object[] {"tier", "amount", "discount"}, new Object[] {"gold", "-", 0.5}));

        assertThat(processEngine
                        .getRepositoryService()
                        .createDecisionDefinitionQuery()
                        .count())
                .isEqualTo(2);
        assertThat(discount("gold", 1)).isEqualTo(0.5);
        assertThat(processEngine
                        .getRepositoryService()
                        .createDecisionDefinitionQuery()
                        .decisionDefinitionKey("discount")
                        .latestVersion()
                        .singleResult()
                        .getVersion())
                .isEqualTo(2);
    }

    @Test
    void decisionSurvivesTheDeploymentCacheBeingDropped() {
        Deployment deployment = deploy("discount.dmn.xlsx", Workbooks.discountTable());
        ProcessEngineImpl impl = (ProcessEngineImpl) processEngine;
        impl.getProcessEngineConfiguration().getCommandExecutorTxRequired().execute(commandContext -> {
            impl.getProcessEngineConfiguration().getDeploymentCache().removeDeployment(deployment.getId());
            return null;
        });

        assertThat(((Number) discount("gold", 5000)).doubleValue()).isEqualTo(0.15);
        assertThat(processEngine.getRepositoryService().getDeploymentResourceNames(deployment.getId()))
                .containsExactlyInAnyOrder("discount.dmn.xlsx", "discount.dmn");
    }

    @Test
    void sidecarFileSelectsColumnsAndHistoryTimeToLive() {
        byte[] workbook = Workbooks.sheet(
                "pricing",
                new Object[] {"tier", "ignored", "amount", "discount"},
                new Object[] {"gold", "x", ">=1000", 0.2},
                new Object[] {"gold", "x", "<1000", 0.1});
        String yaml = "inputs: ['A', 'C']\noutputs: ['D']\nhistoryTimeToLive: P30D\ndecisionId: discount\n";

        Deployment deployment = processEngine
                .getRepositoryService()
                .createDeployment()
                .addInputStream("pricing.dmn.xlsx", Workbooks.stream(workbook))
                .addString("pricing.dmn.xlsx.yaml", yaml)
                .deploy();

        DecisionDefinition definition = processEngine
                .getRepositoryService()
                .createDecisionDefinitionQuery()
                .deploymentId(deployment.getId())
                .singleResult();
        assertThat(definition.getKey()).isEqualTo("discount");
        assertThat(definition.getName()).isEqualTo("pricing");
        assertThat(definition.getHistoryTimeToLive()).isEqualTo(30);
        assertThat(((Number) discount("gold", 1500)).doubleValue()).isEqualTo(0.2);
        assertThat(((Number) discount("gold", 5)).doubleValue()).isEqualTo(0.1);
    }

    @Test
    void advancedLayoutWithCollectSumAndDateRange() {
        byte[] workbook = Workbooks.sheet(
                "surcharge",
                new Object[] {null, "Input", "Input", "Output"},
                new Object[] {null, "Region", "Order date", "Surcharge"},
                new Object[] {},
                new Object[] {null, "region", "orderDate", "surcharge"},
                new Object[] {"COLLECT SUM", "string", "date and time", "integer"},
                new Object[] {1, "EU", "-", 5, "EU handling"},
                new Object[] {
                    2,
                    "-",
                    "[date and time(\"2026-12-01T00:00:00\")..date and time(\"2026-12-31T23:59:59\")]",
                    10,
                    "December peak"
                },
                new Object[] {3, "=\"EU\",\"UK\"", "-", 1, "Customs"});
        String yaml = "layout: advanced\n";

        processEngine
                .getRepositoryService()
                .createDeployment()
                .addInputStream("surcharge.dmn.xlsx", Workbooks.stream(workbook))
                .addString("surcharge.dmn.xlsx.yaml", yaml)
                .deploy();

        Object december = processEngine
                .getDecisionService()
                .evaluateDecisionByKey("surcharge")
                .variables(Variables.createVariables()
                        .putValue("region", "EU")
                        .putValue(
                                "orderDate",
                                java.util.Date.from(LocalDateTime.of(2026, 12, 15, 12, 0)
                                        .atZone(java.time.ZoneId.systemDefault())
                                        .toInstant())))
                .evaluate()
                .getSingleResult()
                .getSingleEntry();
        Object july = processEngine
                .getDecisionService()
                .evaluateDecisionByKey("surcharge")
                .variables(Variables.createVariables()
                        .putValue("region", "UK")
                        .putValue(
                                "orderDate",
                                java.util.Date.from(LocalDateTime.of(2026, 7, 15, 12, 0)
                                        .atZone(java.time.ZoneId.systemDefault())
                                        .toInstant())))
                .evaluate()
                .getSingleResult()
                .getSingleEntry();

        assertThat(((Number) december).intValue()).isEqualTo(16);
        assertThat(((Number) july).intValue()).isEqualTo(1);
    }

    @Test
    void aBrokenWorkbookFailsTheWholeDeployment() {
        assertThatThrownBy(() -> processEngine
                        .getRepositoryService()
                        .createDeployment()
                        .addInputStream(
                                "broken.dmn.xlsx",
                                new java.io.ByteArrayInputStream("not excel".getBytes(StandardCharsets.UTF_8)))
                        .deploy())
                .isInstanceOf(ProcessEngineException.class)
                .hasMessageContaining(
                        "DMN from Excel: cannot convert 'broken.dmn.xlsx': cannot read the workbook as .xlsx");

        assertThat(processEngine.getRepositoryService().createDeploymentQuery().count())
                .isZero();
    }

    @Test
    void aBadSidecarFailsTheDeploymentWithTheReason() {
        assertThatThrownBy(() -> processEngine
                        .getRepositoryService()
                        .createDeployment()
                        .addInputStream("discount.dmn.xlsx", Workbooks.stream(Workbooks.discountTable()))
                        .addString("discount.dmn.xlsx.yaml", "colums: ['A']\n")
                        .deploy())
                .isInstanceOf(ProcessEngineException.class)
                .hasMessageContaining("cannot convert 'discount.dmn.xlsx'")
                .hasMessageContaining("unknown key 'colums'");

        assertThat(processEngine.getRepositoryService().createDeploymentQuery().count())
                .isZero();
    }

    @Test
    void redeployingAnExistingDeploymentKeepsTheStoredDmnAndCreatesANewVersion() {
        Deployment first = deploy("discount.dmn.xlsx", Workbooks.discountTable());

        Deployment second = processEngine
                .getRepositoryService()
                .createDeployment()
                .addDeploymentResources(first.getId())
                .deploy();

        assertThat(processEngine.getRepositoryService().getDeploymentResourceNames(second.getId()))
                .containsExactlyInAnyOrder("discount.dmn.xlsx", "discount.dmn");
        assertThat(processEngine
                        .getRepositoryService()
                        .createDecisionDefinitionQuery()
                        .count())
                .isEqualTo(2);
        DecisionDefinition latest = processEngine
                .getRepositoryService()
                .createDecisionDefinitionQuery()
                .decisionDefinitionKey("discount")
                .latestVersion()
                .singleResult();
        assertThat(latest.getVersion()).isEqualTo(2);
        assertThat(latest.getDeploymentId()).isEqualTo(second.getId());
        assertThat(((Number) discount("gold", 5000)).doubleValue()).isEqualTo(0.15);
    }

    @Test
    void aSettingsFileWithoutItsWorkbookFailsTheDeployment() {
        assertThatThrownBy(() -> processEngine
                        .getRepositoryService()
                        .createDeployment()
                        .addString("discount.dmn.xlsx.yaml", "layout: advanced\n")
                        .deploy())
                .isInstanceOf(ProcessEngineException.class)
                .hasMessageContaining("DMN from Excel: settings file 'discount.dmn.xlsx.yaml' has no workbook"
                        + " 'discount.dmn.xlsx' in the deployment");

        assertThat(processEngine.getRepositoryService().createDeploymentQuery().count())
                .isZero();
    }

    @Test
    void quotesAndBackslashesInTextCellsMatchExactlyWhenEvaluated() {
        String phrase = "a \"q\" \\ b";
        deploy("quote.dmn.xlsx", Workbooks.sheet("quote", new Object[] {"phrase", "result"}, new Object[] {phrase, "hit"
        }));

        Object hit = processEngine
                .getDecisionService()
                .evaluateDecisionByKey("quote")
                .variables(Variables.createVariables().putValue("phrase", phrase))
                .evaluate()
                .getSingleResult()
                .getSingleEntry();
        assertThat(hit).isEqualTo("hit");
        assertThat(processEngine
                        .getDecisionService()
                        .evaluateDecisionByKey("quote")
                        .variables(Variables.createVariables().putValue("phrase", "a q b"))
                        .evaluate())
                .isEmpty();
        assertThat(processEngine
                        .getDecisionService()
                        .evaluateDecisionByKey("quote")
                        .variables(Variables.createVariables().putValue("phrase", "a \"q\" \\\\ b"))
                        .evaluate())
                .isEmpty();
    }

    @Test
    void aClashWithAnExistingDmnResourceFailsTheDeployment() {
        assertThatThrownBy(() -> processEngine
                        .getRepositoryService()
                        .createDeployment()
                        .addInputStream("discount.dmn.xlsx", Workbooks.stream(Workbooks.discountTable()))
                        .addString("discount.dmn", "<definitions/>")
                        .deploy())
                .isInstanceOf(ProcessEngineException.class)
                .hasMessageContaining("already contains a different resource with that name");
    }

    @Test
    void workbooksWithoutTheSuffixAreStoredButNotConverted() {
        Deployment deployment = deploy("notes.xlsx", Workbooks.discountTable());

        assertThat(processEngine.getRepositoryService().getDeploymentResourceNames(deployment.getId()))
                .containsExactly("notes.xlsx");
        assertThat(processEngine
                        .getRepositoryService()
                        .createDecisionDefinitionQuery()
                        .count())
                .isZero();
    }
}
