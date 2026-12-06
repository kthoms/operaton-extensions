/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint;

import static io.github.kthoms.operaton.plugin.bpmnlint.Models.flagged;
import static io.github.kthoms.operaton.plugin.bpmnlint.Models.model;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.bpmnlint.rules.TimerIso8601Rule;
import java.util.stream.Stream;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * Shows that the engine business calendars the rule uses are what the engine applies when it creates the timer job of
 * a deployment: a plain engine, without the plugin, deploys a process with a timer start event exactly when the rule
 * accepts the timer text.
 */
class TimerDeploymentAgreementTest {

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .randomEngineName()
            .closeEngineAfterAllTests()
            .build();

    static Stream<Arguments> samples() {
        return Stream.of(
                Arguments.of("timeDuration", "PT30M"),
                Arguments.of("timeDuration", "P1DT12H"),
                Arguments.of("timeDuration", "not a duration"),
                Arguments.of("timeDuration", "P1.5D"),
                Arguments.of("timeDate", "2027-12-31T23:59:00"),
                Arguments.of("timeDate", "2027-12-31T23"),
                Arguments.of("timeDate", "31.12.2027"),
                Arguments.of("timeDate", "2027-13-01T00:00:00"),
                Arguments.of("timeCycle", "R3/PT10H"),
                Arguments.of("timeCycle", "R/P1D"),
                Arguments.of("timeCycle", "0 0/5 * * * ?"),
                Arguments.of("timeCycle", "R3"),
                Arguments.of("timeCycle", "every day"));
    }

    @ParameterizedTest
    @MethodSource("samples")
    void theEngineDeploysATimerStartExactlyWhenTheRuleAcceptsIt(String kind, String text) {
        String elements = "<bpmn:startEvent id=\"start\" name=\"Timed\"><bpmn:timerEventDefinition><bpmn:" + kind + ">"
                + text + "</bpmn:" + kind + "></bpmn:timerEventDefinition></bpmn:startEvent>";
        boolean ruleAccepts = flagged(TimerIso8601Rule.ID, model(elements)).isEmpty();

        boolean engineDeploys;
        try {
            Deployment deployment = engine.getProcessEngine()
                    .getRepositoryService()
                    .createDeployment()
                    .addString("timer.bpmn", Models.xml(Models.process(elements)))
                    .deploy();
            engine.getProcessEngine().getRepositoryService().deleteDeployment(deployment.getId(), true);
            engineDeploys = true;
        } catch (RuntimeException e) {
            engineDeploys = false;
        }

        assertThat(engineDeploys)
                .as("%s '%s': engine deploys vs rule accepts", kind, text)
                .isEqualTo(ruleAccepts);
    }
}
