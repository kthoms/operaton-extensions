/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * Base of the engine tests: an embedded engine (H2) with the Connect plugin, Spin and the {@link
 * KeycloakAdminPlugin}, whose connections point at the real Keycloak of {@link KeycloakServer}; see {@code
 * operaton.cfg.xml}.
 */
abstract class AbstractEngineTest {

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    static void deploy(String... resources) {
        var deployment = engine.getRepositoryService().createDeployment().name("keycloak-admin-test");
        for (String resource : resources) {
            deployment.addClasspathResource("bpmn/" + resource + ".bpmn");
        }
        Deployment deployed = deployment.deploy();
        engine.manageDeployment(deployed);
    }

    /** Deploys a process with one connector task, optionally asynchronous, with the given input parameters. */
    static void deployConnectorTask(String processId, String connectorId, boolean async, Map<String, String> inputs) {
        StringBuilder parameters = new StringBuilder();
        inputs.forEach((name, value) -> parameters
                .append("<operaton:inputParameter name=\"")
                .append(name)
                .append("\">")
                .append(value)
                .append("</operaton:inputParameter>"));
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<bpmn:definitions xmlns:bpmn=\"http://www.omg.org/spec/BPMN/20100524/MODEL\""
                + " xmlns:operaton=\"http://operaton.org/schema/1.0/bpmn\" id=\"d\" targetNamespace=\"t\">"
                + "<bpmn:process id=\"" + processId + "\" isExecutable=\"true\" operaton:historyTimeToLive=\"P1D\">"
                + "<bpmn:startEvent id=\"start\"/><bpmn:sequenceFlow id=\"f1\" sourceRef=\"start\" targetRef=\"task\"/>"
                + "<bpmn:serviceTask id=\"task\" operaton:asyncBefore=\"" + async + "\"><bpmn:extensionElements>"
                + "<operaton:connector><operaton:inputOutput>" + parameters
                + "</operaton:inputOutput><operaton:connectorId>" + connectorId + "</operaton:connectorId>"
                + "</operaton:connector></bpmn:extensionElements></bpmn:serviceTask>"
                + "<bpmn:sequenceFlow id=\"f2\" sourceRef=\"task\" targetRef=\"end\"/><bpmn:endEvent id=\"end\"/>"
                + "</bpmn:process></bpmn:definitions>";
        Deployment deployed = engine.getRepositoryService()
                .createDeployment()
                .addString(processId + ".bpmn", xml)
                .deploy();
        engine.manageDeployment(deployed);
    }

    static ProcessInstance start(String processKey, Map<String, Object> variables) {
        return engine.getRuntimeService().startProcessInstanceByKey(processKey, variables);
    }

    static Object historic(ProcessInstance instance, String variable) {
        HistoricVariableInstance value = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(variable)
                .singleResult();
        return value == null ? null : value.getValue();
    }

    static List<String> endedActivities(ProcessInstance instance) {
        return engine
                .getHistoryService()
                .createHistoricActivityInstanceQuery()
                .processInstanceId(instance.getId())
                .finished()
                .orderPartiallyByOccurrence()
                .asc()
                .list()
                .stream()
                .map(HistoricActivityInstance::getActivityId)
                .toList();
    }
}
