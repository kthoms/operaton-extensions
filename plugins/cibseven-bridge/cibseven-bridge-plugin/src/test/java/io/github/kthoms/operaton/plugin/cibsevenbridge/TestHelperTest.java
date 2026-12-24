/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.cibseven.bpm.engine.impl.test.TestHelper;
import org.cibseven.bpm.engine.test.Deployment;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.repository.ProcessDefinition;

/** CIB seven's {@code TestHelper} members the bridge backs, on a real Operaton engine seen as the CIB seven engine. */
class TestHelperTest {

    @Deployment(resources = "rule-process.bpmn")
    static class ClassLevel {
        @Deployment(resources = "rule-process.bpmn")
        void annotatedMethod() {}

        void plainMethod() {}
    }

    private ProcessEngine operaton;
    private org.cibseven.bpm.engine.ProcessEngine foreign;

    @BeforeEach
    void engine() {
        operaton = TestEngines.inMemory("test-helper");
        foreign = TestEngines.facade(operaton);
    }

    @AfterEach
    void close() {
        operaton.close();
    }

    private List<ProcessDefinition> definitions() {
        return operaton.getRepositoryService().createProcessDefinitionQuery().list();
    }

    private Deployment annotationOf(String method) throws NoSuchMethodException {
        return ClassLevel.class.getDeclaredMethod(method).getAnnotation(Deployment.class);
    }

    @Test
    void methodAnnotationDeploysAndTearDownLeavesNoDeployment() throws NoSuchMethodException {
        String id = TestHelper.annotationDeploymentSetUp(
                foreign, ClassLevel.class, "annotatedMethod", annotationOf("annotatedMethod"));

        assertThat(id).isNotBlank();
        assertThat(operaton.getRepositoryService()
                        .createDeploymentQuery()
                        .deploymentId(id)
                        .count())
                .isEqualTo(1);
        assertThat(definitions()).extracting(ProcessDefinition::getKey).containsExactly("ruleProcess");

        TestHelper.annotationDeploymentTearDown(foreign, id, ClassLevel.class, "annotatedMethod");

        assertThat(operaton.getRepositoryService().createDeploymentQuery().count())
                .isZero();
        assertThat(definitions()).isEmpty();
    }

    @Test
    void noAnnotationOnMethodOrClassReturnsNullAndDeploysNothing() {
        String id = TestHelper.annotationDeploymentSetUp(foreign, TestHelperTest.class, "plainMethod", null);

        assertThat(id).isNull();
        assertThat(operaton.getRepositoryService().createDeploymentQuery().count())
                .isZero();
    }

    @Test
    void theClassLevelAnnotationIsUsedWhenTheMethodHasNone() {
        String id = TestHelper.annotationDeploymentSetUp(foreign, ClassLevel.class, "plainMethod", null);

        assertThat(id).isNotBlank();
        assertThat(definitions()).extracting(ProcessDefinition::getKey).containsExactly("ruleProcess");
        TestHelper.deleteDeployment(foreign, id);
        assertThat(operaton.getRepositoryService().createDeploymentQuery().count())
                .isZero();
    }

    @Test
    void theSameConfigurationResourceGivesTheSameEngine() {
        org.cibseven.bpm.engine.ProcessEngine first = TestHelper.getProcessEngine("hosted/plugins.cfg.xml");
        org.cibseven.bpm.engine.ProcessEngine second = TestHelper.getProcessEngine("hosted/plugins.cfg.xml");

        assertThat(first.getName()).isEqualTo("cb-hosted-xml-plugins");
        assertThat(second).isSameAs(first);
    }
}
