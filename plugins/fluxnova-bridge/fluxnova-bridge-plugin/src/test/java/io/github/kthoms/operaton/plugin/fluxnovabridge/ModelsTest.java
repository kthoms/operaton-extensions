/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Models;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import javax.xml.parsers.DocumentBuilderFactory;
import org.finos.fluxnova.bpm.engine.RepositoryService;
import org.finos.fluxnova.bpm.model.bpmn.Bpmn;
import org.finos.fluxnova.bpm.model.bpmn.BpmnModelInstance;
import org.finos.fluxnova.bpm.model.bpmn.instance.ServiceTask;
import org.finos.fluxnova.bpm.model.bpmn.instance.UserTask;
import org.finos.fluxnova.bpm.model.cmmn.Cmmn;
import org.finos.fluxnova.bpm.model.cmmn.CmmnModelInstance;
import org.finos.fluxnova.bpm.model.cmmn.instance.HumanTask;
import org.finos.fluxnova.bpm.model.dmn.Dmn;
import org.finos.fluxnova.bpm.model.dmn.DmnModelInstance;
import org.finos.fluxnova.bpm.model.dmn.instance.Decision;
import org.finos.fluxnova.bpm.model.dmn.instance.Input;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.w3c.dom.Document;
import org.w3c.dom.Node;

/** BPMN, CMMN and DMN models crossing the boundary as XML, on a real H2 engine. */
class ModelsTest {

    private static final String CMMN = """
            <?xml version="1.0" encoding="UTF-8"?>
            <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL" xmlns:%1$s="%2$s/cmmn"
                id="loanDefinitions" targetNamespace="http://example.org/cmmn">
              <case id="loanCase" name="Loan">
                <casePlanModel id="plan" autoComplete="false">
                  <planItem id="reviewItem" definitionRef="review"/>
                  <humanTask id="review" name="Review" %1$s:assignee="ada"/>
                </casePlanModel>
              </case>
            </definitions>
            """;

    private static final String DMN = """
            <?xml version="1.0" encoding="UTF-8"?>
            <definitions xmlns="https://www.omg.org/spec/DMN/20191111/MODEL/" xmlns:%1$s="%2$s/dmn"
                id="dishDefinitions" name="Dish" namespace="http://example.org/dmn">
              <decision id="dish" name="Dish">
                <decisionTable id="table" hitPolicy="FIRST">
                  <input id="season" label="Season" %1$s:inputVariable="s">
                    <inputExpression id="seasonExpression" typeRef="string"><text>season</text></inputExpression>
                  </input>
                  <output id="dishOutput" name="dish" typeRef="string"/>
                  <rule id="winter">
                    <inputEntry id="winterIn"><text>"Winter"</text></inputEntry>
                    <outputEntry id="winterOut"><text>"Stew"</text></outputEntry>
                  </rule>
                </decisionTable>
              </decision>
            </definitions>
            """;

    private static final String FLUXNOVA = "http://fluxnova.org/schema/1.0";
    private static final String OPERATON = "http://operaton.org/schema/1.0";

    private ProcessEngine engine;
    private RepositoryService repository;

    @BeforeEach
    void startEngine() {
        engine = TestEngines.inMemory("models");
        repository = TestEngines.facade(engine).getRepositoryService();
    }

    @AfterEach
    void closeEngine() {
        engine.close();
    }

    @Test
    void bpmnCmmnDmnRoundTrip() {
        BpmnModelInstance bpmn = Bpmn.createExecutableProcess("foreignProcess")
                .fluxnovaHistoryTimeToLive(30)
                .startEvent("start")
                .serviceTask("work")
                .fluxnovaAsyncBefore()
                .fluxnovaExpression("${true}")
                .userTask("approve")
                .fluxnovaAssignee("ada")
                .endEvent("end")
                .done();
        CmmnModelInstance cmmn = Cmmn.readModelFromStream(stream(CMMN.formatted("fluxnova", FLUXNOVA)));
        DmnModelInstance dmn = Dmn.readModelFromStream(stream(DMN.formatted("fluxnova", FLUXNOVA)));

        repository
                .createDeployment()
                .addModelInstance("foreign.bpmn", bpmn)
                .addModelInstance("loan.cmmn", cmmn)
                .addModelInstance("dish.dmn", dmn)
                .deploy();

        String processDefinitionId = engine.getRepositoryService()
                .createProcessDefinitionQuery()
                .processDefinitionKey("foreignProcess")
                .singleResult()
                .getId();
        String caseDefinitionId = engine.getRepositoryService()
                .createCaseDefinitionQuery()
                .caseDefinitionKey("loanCase")
                .singleResult()
                .getId();
        String decisionDefinitionId = engine.getRepositoryService()
                .createDecisionDefinitionQuery()
                .decisionDefinitionKey("dish")
                .singleResult()
                .getId();

        BpmnModelInstance bpmnBack = repository.getBpmnModelInstance(processDefinitionId);
        CmmnModelInstance cmmnBack = repository.getCmmnModelInstance(caseDefinitionId);
        DmnModelInstance dmnBack = repository.getDmnModelInstance(decisionDefinitionId);
        // the foreign model read back is the engine's model: the same document Operaton returns for the definition
        // (the engine adds the BPMN default attributes, isClosed="false" and others, on both sides alike)
        org.operaton.bpm.engine.RepositoryService operatonRepository = engine.getRepositoryService();
        assertSameXml(
                Bpmn.convertToString(bpmnBack),
                org.operaton.bpm.model.bpmn.Bpmn.convertToString(
                        operatonRepository.getBpmnModelInstance(processDefinitionId)));
        assertSameXml(
                Cmmn.convertToString(cmmnBack),
                org.operaton.bpm.model.cmmn.Cmmn.convertToString(
                        operatonRepository.getCmmnModelInstance(caseDefinitionId)));
        assertSameXml(
                Dmn.convertToString(dmnBack),
                org.operaton.bpm.model.dmn.Dmn.convertToString(
                        operatonRepository.getDmnModelInstance(decisionDefinitionId)));
        // and it carries every element deployed, fluxnova: attributes included
        for (String id : List.of("start", "work", "approve", "end")) {
            assertThat((Object) bpmnBack.getModelElementById(id)).as(id).isNotNull();
        }
        assertThat(Bpmn.convertToString(bpmnBack)).contains("fluxnova:historyTimeToLive=\"30\"");
        assertThat(((ServiceTask) bpmnBack.getModelElementById("work")).isFluxnovaAsyncBefore())
                .isTrue();
        assertThat(((UserTask) bpmnBack.getModelElementById("approve")).getFluxnovaAssignee())
                .isEqualTo("ada");

        // the engine read the fluxnova: attributes: asyncBefore makes a job, the assignee lands on the task
        String instanceId = engine.getRuntimeService()
                .startProcessInstanceByKey("foreignProcess")
                .getId();
        org.operaton.bpm.engine.runtime.Job job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instanceId)
                .singleResult();
        assertThat(job).isNotNull();
        engine.getManagementService().executeJob(job.getId());
        assertThat(engine.getTaskService()
                        .createTaskQuery()
                        .processInstanceId(instanceId)
                        .singleResult()
                        .getAssignee())
                .isEqualTo("ada");
        Object dish = engine.getDecisionService()
                .evaluateDecisionTableByKey("dish")
                .variables(org.operaton.bpm.engine.variable.Variables.createVariables()
                        .putValue("season", "Winter"))
                .evaluate()
                .getSingleEntry();
        assertThat(dish).isEqualTo("Stew");
    }

    @Test
    void operatonNamespaceBecomesFluxnovaTowardsForeign() {
        org.operaton.bpm.model.bpmn.BpmnModelInstance operatonBpmn =
                org.operaton.bpm.model.bpmn.Bpmn.createExecutableProcess("operatonProcess")
                        .operatonHistoryTimeToLive(30)
                        .startEvent()
                        .serviceTask("work")
                        .operatonClass("com.example.Work")
                        .operatonAsyncBefore()
                        .endEvent()
                        .done();
        assertThat(org.operaton.bpm.model.bpmn.Bpmn.convertToString(operatonBpmn))
                .contains(OPERATON + "/bpmn");
        TestEngines.deploy(engine, "operaton.bpmn", operatonBpmn);
        String processDefinitionId = engine.getRepositoryService()
                .createProcessDefinitionQuery()
                .processDefinitionKey("operatonProcess")
                .singleResult()
                .getId();

        BpmnModelInstance foreign = repository.getBpmnModelInstance(processDefinitionId);
        ServiceTask work = foreign.getModelElementById("work");
        assertThat(work.getFluxnovaClass()).isEqualTo("com.example.Work");
        assertThat(work.isFluxnovaAsyncBefore()).isTrue();
        assertThat(work.getAttributeValueNs(FLUXNOVA + "/bpmn", "class")).isEqualTo("com.example.Work");
        String foreignXml = Bpmn.convertToString(foreign);
        assertThat(foreignXml).contains(FLUXNOVA + "/bpmn").doesNotContain(OPERATON);

        // CMMN and DMN the same way
        CmmnModelInstance cmmn = Models.toForeign(
                org.operaton.bpm.model.cmmn.Cmmn.readModelFromStream(stream(CMMN.formatted("operaton", OPERATON))));
        assertThat(((HumanTask) cmmn.getModelElementById("review")).getFluxnovaAssignee())
                .isEqualTo("ada");
        assertThat(Cmmn.convertToString(cmmn)).contains(FLUXNOVA + "/cmmn").doesNotContain(OPERATON);
        DmnModelInstance dmn = Models.toForeign(
                org.operaton.bpm.model.dmn.Dmn.readModelFromStream(stream(DMN.formatted("operaton", OPERATON))));
        assertThat(((Input) dmn.getModelElementById("season")).getFluxnovaInputVariable())
                .isEqualTo("s");
        assertThat(((Decision) dmn.getModelElementById("dish")).getName()).isEqualTo("Dish");
        assertThat(Dmn.convertToString(dmn)).contains(FLUXNOVA + "/dmn").doesNotContain(OPERATON);

        // towards Operaton the fluxnova: attributes are understood as they are
        org.operaton.bpm.model.bpmn.BpmnModelInstance back = Models.toOperaton(foreign);
        org.operaton.bpm.model.bpmn.instance.ServiceTask operatonWork = back.getModelElementById("work");
        assertThat(operatonWork.getOperatonClass()).isEqualTo("com.example.Work");
        assertThat(operatonWork.isOperatonAsyncBefore()).isTrue();
    }

    private static ByteArrayInputStream stream(String xml) {
        return new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8));
    }

    /** Compares two documents ignoring whitespace-only text and attribute order. */
    private static void assertSameXml(String actual, String expected) {
        Document a = parse(actual);
        Document e = parse(expected);
        assertThat(a.getDocumentElement().isEqualNode(e.getDocumentElement()))
                .as("XML differs:%nactual:%n%s%nexpected:%n%s", actual, expected)
                .isTrue();
    }

    private static Document parse(String xml) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            Document document = factory.newDocumentBuilder().parse(stream(xml));
            stripWhitespace(document.getDocumentElement());
            document.normalizeDocument();
            return document;
        } catch (Exception e) {
            throw new IllegalStateException("cannot parse " + xml, e);
        }
    }

    private static void stripWhitespace(Node node) {
        Node child = node.getFirstChild();
        while (child != null) {
            Node next = child.getNextSibling();
            if (child.getNodeType() == Node.TEXT_NODE && child.getTextContent().isBlank()) {
                node.removeChild(child);
            } else {
                stripWhitespace(child);
            }
            child = next;
        }
    }
}
