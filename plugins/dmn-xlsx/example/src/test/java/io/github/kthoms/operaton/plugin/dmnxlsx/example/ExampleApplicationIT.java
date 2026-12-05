/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.dmnxlsx.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.RepositoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.repository.DecisionDefinition;
import org.operaton.bpm.engine.variable.Variables;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Runs the order pricing process end to end against PostgreSQL, with the discount table from Excel. */
@SpringBootTest
@Testcontainers
class ExampleApplicationIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    HistoryService historyService;

    @Autowired
    RepositoryService repositoryService;

    private String start(String tier, int amount) {
        return runtimeService
                .startProcessInstanceByKey(
                        "order-pricing",
                        Variables.createVariables().putValue("tier", tier).putValue("amount", amount))
                .getId();
    }

    private String endEvent(String instanceId) {
        List<HistoricActivityInstance> ends = historyService
                .createHistoricActivityInstanceQuery()
                .processInstanceId(instanceId)
                .activityType("noneEndEvent")
                .list();
        assertThat(ends).hasSize(1);
        return ends.get(0).getActivityId();
    }

    private Number discount(String instanceId) {
        HistoricVariableInstance variable = historyService
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instanceId)
                .variableName("discount")
                .singleResult();
        return (Number) variable.getValue();
    }

    @Test
    void excelDecisionTableIsDeployedAtStartup() {
        DecisionDefinition definition = repositoryService
                .createDecisionDefinitionQuery()
                .decisionDefinitionKey("discount")
                .singleResult();

        assertThat(definition.getResourceName()).isEqualTo("discount.dmn");
        assertThat(definition.getHistoryTimeToLive()).isEqualTo(30);
        assertThat(repositoryService.getDeploymentResourceNames(definition.getDeploymentId()))
                .contains("discount.dmn.xlsx", "discount.dmn", "order-pricing.bpmn");
    }

    @Test
    void goldCustomerWithALargeOrderGetsFifteenPercent() {
        String instanceId = start("gold", 2500);

        assertThat(endEvent(instanceId)).isEqualTo("orderPriced");
        assertThat(discount(instanceId).doubleValue()).isEqualTo(0.15);
    }

    @Test
    void standardCustomerWithASmallOrderGetsNoDiscountButTheRuleMatches() {
        String instanceId = start("standard", 100);

        assertThat(endEvent(instanceId)).isEqualTo("orderPriced");
        assertThat(discount(instanceId).doubleValue()).isZero();
    }

    @Test
    void unknownTierMatchesNoRuleAndIsPricedAtListPrice() {
        String instanceId = start("bronze", 100);

        assertThat(endEvent(instanceId)).isEqualTo("orderPricedAtListPrice");
        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instanceId)
                        .variableName("discount")
                        .singleResult()
                        .getValue())
                .isNull();
    }

    @Test
    void aBrokenWorkbookIsRejectedAndNothingIsDeployed() {
        long before = repositoryService.createDeploymentQuery().count();

        assertThatThrownBy(() -> repositoryService
                        .createDeployment()
                        .addInputStream(
                                "dmn/broken.dmn.xlsx",
                                new ByteArrayInputStream("not an excel file".getBytes(StandardCharsets.UTF_8)))
                        .deploy())
                .isInstanceOf(ProcessEngineException.class)
                .hasMessageContaining("DMN from Excel: cannot convert 'dmn/broken.dmn.xlsx'");

        assertThat(repositoryService.createDeploymentQuery().count()).isEqualTo(before);
    }
}
