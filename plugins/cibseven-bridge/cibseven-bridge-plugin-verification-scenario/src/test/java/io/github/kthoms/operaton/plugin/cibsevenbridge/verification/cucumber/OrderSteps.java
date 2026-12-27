/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.verification.cucumber;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import org.cibseven.bpm.engine.test.Deployment;
import org.cibseven.community.scenario.ProcessScenario;
import org.cibseven.community.scenario.Scenario;
import org.cibseven.community.scenario.cucumber.CamundaCucumberPlugin;

/**
 * Steps of {@code features/order.feature}: the {@code @When} step carries the {@code @Deployment} the extension's
 * Cucumber plugin deploys on the engine it finds through {@code camunda.cfg.xml}.
 */
public class OrderSteps {

    private ProcessScenario scenario;

    @When("the reviewer approves the order")
    @Deployment(resources = "scenario-report-process.bpmn")
    public void theReviewerApprovesTheOrder() {
        scenario = mock(ProcessScenario.class);
        when(scenario.waitsAtUserTask("approve")).thenReturn(task -> task.complete());
        Scenario.run(scenario).startByKey("scenarioReportProcess").execute();
    }

    @Then("the scenario process has finished")
    public void theScenarioProcessHasFinished() {
        verify(scenario, times(1)).hasFinished("end");
        assertThat(CamundaCucumberPlugin.getProcessEngine().getName())
                .isEqualTo("cibseven-bridge-scenario-verification");
    }
}
