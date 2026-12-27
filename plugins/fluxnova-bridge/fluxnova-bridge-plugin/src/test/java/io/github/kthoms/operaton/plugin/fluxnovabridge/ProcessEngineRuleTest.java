/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import org.finos.fluxnova.bpm.engine.impl.util.ClockUtil;
import org.finos.fluxnova.bpm.engine.test.Deployment;
import org.finos.fluxnova.bpm.engine.test.ProcessEngineRule;
import org.junit.Assert;
import org.junit.Rule;
import org.junit.jupiter.api.Test;
import org.junit.runner.JUnitCore;
import org.junit.runner.Result;
import org.junit.runner.notification.Failure;
import org.operaton.bpm.engine.ProcessEngine;

/**
 * Fluxnova 7's JUnit 4 {@code ProcessEngineRule} over an Operaton engine, run by JUnit 4's own runner on fixture
 * classes: it deploys the {@code @Deployment} of the test method or class, deletes it after the test and resets the
 * clock.
 */
class ProcessEngineRuleTest {

    private static final Date FIXED = new Date(1_773_000_000_000L);

    static ProcessEngine engine;
    static final List<String> seen = new ArrayList<>();

    /** A rule fixture with a method-level and a class-level deployment, and a test with none. */
    public static class MethodDeployment {
        @Rule
        public ProcessEngineRule rule =
                new ProcessEngineRule(Bridge.toForeign(engine, org.finos.fluxnova.bpm.engine.ProcessEngine.class));

        @org.junit.Test
        @Deployment(resources = "rule-process.bpmn")
        public void deployed() {
            seen.add("deployed:"
                    + rule.getRepositoryService()
                            .createProcessDefinitionQuery()
                            .processDefinitionKey("ruleProcess")
                            .count());
            seen.add("engine:" + (rule.getProcessEngine().getName().equals(engine.getName())));
            seen.add("configuration:" + (rule.getProcessEngineConfiguration() != null));
            rule.setCurrentTime(FIXED);
            seen.add("clock:" + ClockUtil.getCurrentTime().getTime());
            seen.add("started:"
                    + rule.getRuntimeService()
                            .startProcessInstanceByKey("ruleProcess")
                            .getId()
                            .isEmpty());
        }

        @org.junit.Test
        public void notDeployed() {
            seen.add("notDeployed:"
                    + rule.getRepositoryService().createProcessDefinitionQuery().count());
        }
    }

    @Deployment(resources = "rule-process.bpmn")
    public static class ClassDeployment {
        @Rule
        public ProcessEngineRule rule =
                new ProcessEngineRule(Bridge.toForeign(engine, org.finos.fluxnova.bpm.engine.ProcessEngine.class));

        @org.junit.Test
        public void deployedByTheClass() {
            seen.add("class:"
                    + rule.getRepositoryService()
                            .createProcessDefinitionQuery()
                            .processDefinitionKey("ruleProcess")
                            .count());
        }
    }

    /** The default resource: {@code <package>/<Class>.<method>.bpmn20.xml}. */
    public static class DefaultResource {
        @Rule
        public ProcessEngineRule rule =
                new ProcessEngineRule(Bridge.toForeign(engine, org.finos.fluxnova.bpm.engine.ProcessEngine.class));

        @org.junit.Test
        @Deployment
        public void named() {
            seen.add("named:"
                    + rule.getRepositoryService()
                            .createProcessDefinitionQuery()
                            .processDefinitionKey("namedProcess")
                            .count());
        }
    }

    /** A class-level {@code @Deployment} without resources: {@code <package>/<Class>.bpmn20.xml}. */
    @Deployment
    public static class ClassDefault {
        @Rule
        public ProcessEngineRule rule =
                new ProcessEngineRule(Bridge.toForeign(engine, org.finos.fluxnova.bpm.engine.ProcessEngine.class));

        @org.junit.Test
        public void deployedByTheClassName() {
            seen.add("classDefault:"
                    + rule.getRepositoryService()
                            .createProcessDefinitionQuery()
                            .processDefinitionKey("classDefaultProcess")
                            .count());
        }
    }

    /** A test that fails: the rule still cleans up. */
    public static class Failing {
        @Rule
        public ProcessEngineRule rule =
                new ProcessEngineRule(Bridge.toForeign(engine, org.finos.fluxnova.bpm.engine.ProcessEngine.class));

        @org.junit.Test
        @Deployment(resources = "rule-process.bpmn")
        public void fails() {
            rule.setCurrentTime(FIXED);
            Assert.fail("the test fails on purpose");
        }
    }

    private static Result run(Class<?> fixture) {
        engine = BridgeEngines.withBridge("rule", Map.of());
        seen.clear();
        return JUnitCore.runClasses(fixture);
    }

    private long deployments() {
        return engine.getRepositoryService().createDeploymentQuery().count();
    }

    @Test
    void methodLevelDeploymentIsDeployedForTheTestAndDeletedAfterIt() {
        Result result = run(MethodDeployment.class);

        assertThat(result.getFailures()).isEmpty();
        assertThat(result.getRunCount()).isEqualTo(2);
        assertThat(seen)
                .containsExactlyInAnyOrder(
                        "deployed:1",
                        "engine:true",
                        "configuration:true",
                        "clock:" + FIXED.getTime(),
                        "started:false",
                        "notDeployed:0");
        assertThat(deployments()).isZero();
        assertThat(ClockUtil.getCurrentTime()).isCloseTo(new Date(), 5_000);
        engine.close();
    }

    @Test
    void classLevelDeploymentAppliesToEveryTest() {
        Result result = run(ClassDeployment.class);

        assertThat(result.getFailures()).isEmpty();
        assertThat(seen).containsExactly("class:1");
        assertThat(deployments()).isZero();
        engine.close();
    }

    @Test
    void withoutResourcesTheTestNamesTheDeployment() {
        Result result = run(DefaultResource.class);

        assertThat(result.getFailures()).isEmpty();
        assertThat(seen).containsExactly("named:1");
        assertThat(deployments()).isZero();
        engine.close();
    }

    @Test
    void withoutResourcesTheClassNamesTheDeployment() {
        Result result = run(ClassDefault.class);

        assertThat(result.getFailures()).isEmpty();
        assertThat(seen).containsExactly("classDefault:1");
        assertThat(deployments()).isZero();
        engine.close();
    }

    @Test
    void aFailingTestStillCleansUp() {
        Result result = run(Failing.class);

        assertThat(result.getFailures()).extracting(Failure::getMessage).containsExactly("the test fails on purpose");
        assertThat(deployments()).isZero();
        assertThat(ClockUtil.getCurrentTime()).isCloseTo(new Date(), 5_000);
        engine.close();
    }
}
