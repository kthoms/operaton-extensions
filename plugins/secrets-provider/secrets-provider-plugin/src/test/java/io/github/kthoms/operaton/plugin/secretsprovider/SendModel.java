/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider;

import java.util.Map;
import org.operaton.bpm.engine.ProcessEngine;

/**
 * Deploys and runs a one-task process whose input parameter reads one literal secret name and hands it to
 * {@code crmClient.send(...)}: the way the tests resolve different names (a name cannot come from a variable).
 */
final class SendModel {

    private SendModel() {}

    static String bpmn(String processKey, String secretName) {
        return """
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:operaton="http://operaton.org/schema/1.0/bpmn"
                             targetNamespace="http://operaton.org/extensions/secrets-provider/test">
                  <process id="%s" isExecutable="true" operaton:historyTimeToLive="P1D">
                    <startEvent id="start"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="send"/>
                    <serviceTask id="send" operaton:expression="${crmClient.send(apiToken, 'c-7')}">
                      <extensionElements><operaton:inputOutput>
                        <operaton:inputParameter name="apiToken">${secret('%s')}</operaton:inputParameter>
                      </operaton:inputOutput></extensionElements>
                    </serviceTask>
                    <sequenceFlow id="f2" sourceRef="send" targetRef="end"/>
                    <endEvent id="end"/>
                  </process>
                </definitions>
                """.formatted(processKey, secretName);
    }

    /**
     * Deploys a one-task process whose delegate bean receives the token as the input parameter {@code apiToken}.
     *
     * @param engine the engine
     * @param processKey the process key
     * @param delegateBean the name of the delegate bean
     */
    static void deployDelegate(ProcessEngine engine, String processKey, String delegateBean) {
        String bpmn = bpmn(processKey, "crm/api-token")
                .replace(
                        "operaton:expression=\"${crmClient.send(apiToken, 'c-7')}\"",
                        "operaton:delegateExpression=\"${" + delegateBean + "}\"");
        engine.getRepositoryService()
                .createDeployment()
                .name("send-model")
                .addString(processKey + ".bpmn", bpmn)
                .deploy();
    }

    /**
     * Runs the model for {@code secretName} and returns the token the CRM client received.
     *
     * @param engine the engine
     * @param crm the CRM client bean of the engine
     * @param secretName the literal secret name
     * @return the value
     */
    static String send(ProcessEngine engine, CrmClient crm, String secretName) {
        String key = "send-" + secretName.replaceAll("[^A-Za-z0-9]", "-");
        if (engine.getRepositoryService()
                        .createProcessDefinitionQuery()
                        .processDefinitionKey(key)
                        .count()
                == 0) {
            engine.getRepositoryService()
                    .createDeployment()
                    .name("send-model")
                    .addString(key + ".bpmn", bpmn(key, secretName))
                    .deploy();
        }
        engine.getRuntimeService().startProcessInstanceByKey(key, Map.of());
        return crm.sendCalls.get(crm.sendCalls.size() - 1).split("\\|")[0];
    }

    /** Removes the deployments of {@link #send}, so that tests sharing the in-memory database start clean. */
    static void undeploy(ProcessEngine engine) {
        engine.getRepositoryService()
                .createDeploymentQuery()
                .deploymentName("send-model")
                .list()
                .forEach(d -> engine.getRepositoryService().deleteDeployment(d.getId(), true));
    }
}
