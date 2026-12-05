/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.camel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.Map;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.component.mock.MockEndpoint;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.delegate.BpmnError;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** BPMN to Camel: {@code ${camel.sendTo(...)}} and the {@code camelSend} delegate against a real engine and routes. */
class BpmnToCamelTest {

    static final CamelEngine CE = new CamelEngine();

    @RegisterExtension
    static ProcessEngineExtension engine = CE.extension;

    @BeforeEach
    void start() throws Exception {
        CE.start(new RouteBuilder() {
            @Override
            public void configure() {
                from("direct:echo").to("mock:echo").process(exchange -> {
                    Map<String, Object> reply = new HashMap<>();
                    reply.put("echoed", exchange.getMessage().getBody());
                    exchange.getMessage().setBody(reply);
                });
                from("direct:upper")
                        .process(exchange -> exchange.getMessage()
                                .setBody(exchange.getMessage()
                                        .getBody(String.class)
                                        .toUpperCase()));
                from("direct:business-error").process(exchange -> {
                    throw new BpmnError("OUT_OF_STOCK", "no stock");
                });
                from("direct:business-error-header").process(exchange -> {
                    exchange.getMessage().setHeader("CamelOperatonBpmErrorCode", "REJECTED");
                    exchange.getMessage().setHeader("CamelOperatonBpmErrorMessage", "rejected by the route");
                });
                from("direct:technical-error").process(exchange -> {
                    throw new IllegalStateException("backend down");
                });
                from("direct:in-only").to("mock:in-only");
                from("seda:queue").to("mock:seda");
            }
        });
    }

    @AfterEach
    void cleanUp() {
        CE.cleanUp();
    }

    @AfterAll
    static void stop() throws Exception {
        CE.stop();
    }

    private static final String SEND_ALL = """
            <startEvent id="start"/>
            <sequenceFlow id="f1" sourceRef="start" targetRef="send"/>
            <serviceTask id="send" operaton:expression="${camel.sendTo('direct:echo')}" operaton:resultVariable="reply"/>
            <sequenceFlow id="f2" sourceRef="send" targetRef="end"/>
            <endEvent id="end"/>
            """;

    @Test
    void sendToSendsAllVariablesAsMapAndReturnsTheReply() throws Exception {
        CE.deploy("send-all", SEND_ALL);
        MockEndpoint echo = CE.mock("mock:echo");
        echo.expectedMessageCount(1);

        ProcessInstance instance =
                CE.engine().getRuntimeService().startProcessInstanceByKey("send-all", "bk-1", Map.of("a", 1, "b", "x"));

        echo.assertIsSatisfied();
        assertThat(echo.getExchanges().get(0).getIn().getBody()).isEqualTo(Map.of("a", 1, "b", "x"));
        assertThat(echo.getExchanges().get(0).getProperty("CamelOperatonBpmProcessInstanceId"))
                .isEqualTo(instance.getId());
        assertThat(echo.getExchanges().get(0).getProperty("CamelOperatonBpmBusinessKey"))
                .isEqualTo("bk-1");
        assertThat(echo.getExchanges().get(0).getProperty("CamelOperatonBpmCorrelationKey"))
                .isNull();
        // the process ended; the reply was the result variable: read it from history
        assertThat(CE.engine()
                        .getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("reply")
                        .singleResult()
                        .getValue())
                .isEqualTo(Map.of("echoed", Map.of("a", 1, "b", "x")));
    }

    @Test
    void sendToWithNamesSendsOnlyThoseAndAllowsOptionalOnes() throws Exception {
        CE.deploy("send-selected", """
                <startEvent id="start"/>
                <sequenceFlow id="f1" sourceRef="start" targetRef="send"/>
                <serviceTask id="send" operaton:expression="${camel.sendTo('direct:echo', 'a, maybe?', 'corr-7')}"/>
                <sequenceFlow id="f2" sourceRef="send" targetRef="end"/>
                <endEvent id="end"/>
                """);
        MockEndpoint echo = CE.mock("mock:echo");

        CE.engine().getRuntimeService().startProcessInstanceByKey("send-selected", Map.of("a", 1, "b", 2));

        Map<String, Object> expected = new HashMap<>();
        expected.put("a", 1);
        expected.put("maybe", null);
        assertThat(echo.getExchanges()).hasSize(1);
        assertThat(echo.getExchanges().get(0).getIn().getBody()).isEqualTo(expected);
        assertThat(echo.getExchanges().get(0).getProperty("CamelOperatonBpmCorrelationKey"))
                .isEqualTo("corr-7");
    }

    @Test
    void aMissingRequiredVariableFailsLoudlyAndNothingIsSent() {
        CE.deploy("send-missing", """
                <startEvent id="start"/>
                <sequenceFlow id="f1" sourceRef="start" targetRef="send"/>
                <serviceTask id="send" operaton:expression="${camel.sendTo('direct:echo', 'a,absent')}"/>
                <sequenceFlow id="f2" sourceRef="send" targetRef="end"/>
                <endEvent id="end"/>
                """);

        assertThatThrownBy(
                        () -> CE.engine().getRuntimeService().startProcessInstanceByKey("send-missing", Map.of("a", 1)))
                .hasRootCauseInstanceOf(IllegalArgumentException.class)
                .rootCause()
                .hasMessageContaining("'absent' is missing or null");
        assertThat(CE.mock("mock:echo").getExchanges()).isEmpty();
    }

    @Test
    void noVariablesAreSentForTheEmptyList() {
        CE.deploy("send-none", """
                <startEvent id="start"/>
                <sequenceFlow id="f1" sourceRef="start" targetRef="send"/>
                <serviceTask id="send" operaton:expression="${camel.sendTo('direct:echo', '')}"/>
                <sequenceFlow id="f2" sourceRef="send" targetRef="end"/>
                <endEvent id="end"/>
                """);

        CE.engine().getRuntimeService().startProcessInstanceByKey("send-none", Map.of("a", 1));

        assertThat(CE.mock("mock:echo").getExchanges().get(0).getIn().getBody()).isEqualTo(Map.of());
    }

    @Test
    void delegateSendsSelectedVariablesAndStoresTheReply() {
        CE.deploy("delegate-selected", """
                <startEvent id="start"/>
                <sequenceFlow id="f1" sourceRef="start" targetRef="send"/>
                <serviceTask id="send" operaton:delegateExpression="${camelSend}">
                  <extensionElements><operaton:inputOutput>
                    <operaton:inputParameter name="endpoint">direct:echo</operaton:inputParameter>
                    <operaton:inputParameter name="variables">a,b</operaton:inputParameter>
                    <operaton:inputParameter name="resultVariable">reply</operaton:inputParameter>
                    <operaton:inputParameter name="replyAsVariables">true</operaton:inputParameter>
                  </operaton:inputOutput></extensionElements>
                </serviceTask>
                <sequenceFlow id="f2" sourceRef="send" targetRef="wait"/>
                <receiveTask id="wait"/>
                """);

        ProcessInstance instance = CE.engine()
                .getRuntimeService()
                .startProcessInstanceByKey("delegate-selected", Map.of("a", 1, "b", 2, "c", 3));

        assertThat(CE.mock("mock:echo").getExchanges().get(0).getIn().getBody()).isEqualTo(Map.of("a", 1, "b", 2));
        Map<String, Object> variables = CE.engine().getRuntimeService().getVariables(instance.getId());
        assertThat(variables.get("reply")).isEqualTo(Map.of("echoed", Map.of("a", 1, "b", 2)));
        // replyAsVariables: the entry of the reply map is a variable
        assertThat(variables.get("echoed")).isEqualTo(Map.of("a", 1, "b", 2));
        assertThat(variables).containsEntry("c", 3);
    }

    @Test
    void delegateSendsOneVariableAsTheBody() {
        CE.deploy("delegate-body", """
                <startEvent id="start"/>
                <sequenceFlow id="f1" sourceRef="start" targetRef="send"/>
                <serviceTask id="send" operaton:delegateExpression="${camelSend}">
                  <extensionElements><operaton:inputOutput>
                    <operaton:inputParameter name="endpoint">direct:upper</operaton:inputParameter>
                    <operaton:inputParameter name="bodyVariable">name</operaton:inputParameter>
                    <operaton:inputParameter name="resultVariable">shout</operaton:inputParameter>
                  </operaton:inputOutput></extensionElements>
                </serviceTask>
                <sequenceFlow id="f2" sourceRef="send" targetRef="wait"/>
                <receiveTask id="wait"/>
                """);

        ProcessInstance instance = CE.engine()
                .getRuntimeService()
                .startProcessInstanceByKey("delegate-body", Variables.putValue("name", "invoice"));

        assertThat(CE.engine().getRuntimeService().getVariable(instance.getId(), "shout"))
                .isEqualTo("INVOICE");
    }

    @Test
    void delegateInOnlyDoesNotWaitForAReplyAndSetsNoResult() {
        CE.deploy("delegate-in-only", """
                <startEvent id="start"/>
                <sequenceFlow id="f1" sourceRef="start" targetRef="send"/>
                <serviceTask id="send" operaton:delegateExpression="${camelSend}">
                  <extensionElements><operaton:inputOutput>
                    <operaton:inputParameter name="endpoint">direct:in-only</operaton:inputParameter>
                    <operaton:inputParameter name="inOut">false</operaton:inputParameter>
                    <operaton:inputParameter name="variables">a</operaton:inputParameter>
                  </operaton:inputOutput></extensionElements>
                </serviceTask>
                <sequenceFlow id="f2" sourceRef="send" targetRef="wait"/>
                <receiveTask id="wait"/>
                """);

        ProcessInstance instance =
                CE.engine().getRuntimeService().startProcessInstanceByKey("delegate-in-only", Map.of("a", 1));

        MockEndpoint inOnly = CE.mock("mock:in-only");
        assertThat(inOnly.getExchanges()).hasSize(1);
        assertThat(inOnly.getExchanges().get(0).getPattern().name()).isEqualTo("InOnly");
        assertThat(inOnly.getExchanges().get(0).getIn().getBody()).isEqualTo(Map.of("a", 1));
        assertThat(CE.engine().getRuntimeService().getVariables(instance.getId()))
                .containsOnlyKeys("a");
    }

    @Test
    void delegateWithoutEndpointFails() {
        CE.deploy("delegate-no-endpoint", """
                <startEvent id="start"/>
                <sequenceFlow id="f1" sourceRef="start" targetRef="send"/>
                <serviceTask id="send" operaton:delegateExpression="${camelSend}"/>
                <sequenceFlow id="f2" sourceRef="send" targetRef="end"/>
                <endEvent id="end"/>
                """);

        assertThatThrownBy(() -> CE.engine().getRuntimeService().startProcessInstanceByKey("delegate-no-endpoint"))
                .hasMessageContaining("The Camel endpoint URI is required");
    }

    private String sendTo(String id, String endpoint) {
        CE.deploy(id, """
                <startEvent id="start"/>
                <sequenceFlow id="f1" sourceRef="start" targetRef="send"/>
                <serviceTask id="send" operaton:expression="${camel.sendTo('%s')}"/>
                <sequenceFlow id="f2" sourceRef="send" targetRef="end"/>
                <endEvent id="end"/>
                """.formatted(endpoint));
        return id;
    }

    @Test
    void anEndpointWithASchemeThatIsNotAllowedIsRefusedBeforeAnEndpointIsCreated() {
        String[] refused = {
            "file:target/camel-refused-output?fileName=x.txt",
            "exec:rm?args=-rf",
            "http://169.254.169.254/latest/meta-data",
            "bean:someBean",
            "language:constant:x"
        };
        for (String uri : refused) {
            String scheme = uri.substring(0, uri.indexOf(':'));
            String id = sendTo("refused-" + scheme, uri);

            assertThatThrownBy(() -> CE.engine().getRuntimeService().startProcessInstanceByKey(id))
                    .hasMessageContaining("Camel endpoint scheme '" + scheme + "' is not allowed")
                    .hasMessageContaining("allowed schemes: [direct, direct-vm, seda]")
                    .hasMessageContaining("operaton.extensions.connector.camel.allowed-schemes");
            assertThat(CE.camel.hasEndpoint(uri)).isNull();
            assertThat(CE.engine()
                            .getRuntimeService()
                            .createProcessInstanceQuery()
                            .count())
                    .isZero();
        }
        assertThat(java.nio.file.Files.exists(java.nio.file.Path.of("target/camel-refused-output")))
                .isFalse();
    }

    @Test
    void anEndpointWithoutASchemeOrWithAPlaceholderIsRefused() {
        for (String uri : new String[] {"nowhere", "{{some.property}}", "../x:y"}) {
            String id = sendTo("no-scheme-" + Math.abs(uri.hashCode()), uri);

            assertThatThrownBy(() -> CE.engine().getRuntimeService().startProcessInstanceByKey(id))
                    .hasMessageContaining("Camel endpoint scheme '(none)' is not allowed");
        }
    }

    @Test
    void theDefaultAllowlistLetsDirectDirectVmAndSedaThrough() {
        MockEndpoint seda = CE.mock("mock:seda");
        seda.expectedMessageCount(1);
        CE.deploy("seda-send", """
                <startEvent id="start"/>
                <sequenceFlow id="f1" sourceRef="start" targetRef="send"/>
                <serviceTask id="send" operaton:expression="${camel.sendTo('seda:queue')}"/>
                <sequenceFlow id="f2" sourceRef="send" targetRef="end"/>
                <endEvent id="end"/>
                """);

        CE.engine().getRuntimeService().startProcessInstanceByKey("seda-send", Map.of("a", 1));

        assertThat(CE.sender.allowedSchemes()).containsExactlyInAnyOrder("direct", "direct-vm", "seda");
        try {
            seda.assertIsSatisfied(5000);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void aConfiguredAllowlistReplacesTheDefault() {
        MockEndpoint echo = CE.mock("mock:echo");
        echo.expectedMessageCount(1);
        CE.deploy("wide-ok", """
                <startEvent id="start"/>
                <sequenceFlow id="f1" sourceRef="start" targetRef="send"/>
                <serviceTask id="send" operaton:delegateExpression="${camelSendMock}">
                  <extensionElements>
                    <operaton:inputOutput><operaton:inputParameter name="endpoint">mock:echo</operaton:inputParameter></operaton:inputOutput>
                  </extensionElements>
                </serviceTask>
                <sequenceFlow id="f2" sourceRef="send" targetRef="end"/>
                <endEvent id="end"/>
                """);
        CE.deploy("wide-seda", """
                <startEvent id="start"/>
                <sequenceFlow id="f1" sourceRef="start" targetRef="send"/>
                <serviceTask id="send" operaton:delegateExpression="${camelSendMock}">
                  <extensionElements>
                    <operaton:inputOutput><operaton:inputParameter name="endpoint">seda:queue</operaton:inputParameter></operaton:inputOutput>
                  </extensionElements>
                </serviceTask>
                <sequenceFlow id="f2" sourceRef="send" targetRef="end"/>
                <endEvent id="end"/>
                """);

        CE.engine().getRuntimeService().startProcessInstanceByKey("wide-ok");
        assertThatThrownBy(() -> CE.engine().getRuntimeService().startProcessInstanceByKey("wide-seda"))
                .hasMessageContaining("Camel endpoint scheme 'seda' is not allowed")
                .hasMessageContaining("allowed schemes: [direct, mock]");

        assertThat(CE.mockSender.allowedSchemes()).containsExactlyInAnyOrder("direct", "mock");
        try {
            echo.assertIsSatisfied(5000);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void anEmptyOrBlankAllowlistIsRejectedWhenTheSenderIsCreated() {
        assertThatThrownBy(() -> new CamelSender(CE.camel, java.util.List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("At least one endpoint scheme must be allowed");
        assertThatThrownBy(() -> new CamelSender(CE.camel, java.util.List.of("direct", " ")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("must not be blank");
    }

    private static String errorBoundaryProcess(String endpoint) {
        return """
                <startEvent id="start"/>
                <sequenceFlow id="f1" sourceRef="start" targetRef="send"/>
                <serviceTask id="send" operaton:expression="${camel.sendTo('%s')}"/>
                <sequenceFlow id="f2" sourceRef="send" targetRef="ok"/>
                <endEvent id="ok"/>
                <boundaryEvent id="onError" attachedToRef="send">
                  <errorEventDefinition id="e1" errorRef="err"/>
                </boundaryEvent>
                <sequenceFlow id="f3" sourceRef="onError" targetRef="handled"/>
                <endEvent id="handled"/>
                """.formatted(endpoint);
    }

    @Test
    void aBpmnErrorOfTheRouteIsRaisedInTheProcessAndHandledByTheBoundaryEvent() {
        deployWithError("bpmn-error", errorBoundaryProcess("direct:business-error"), "OUT_OF_STOCK");

        ProcessInstance instance = CE.engine().getRuntimeService().startProcessInstanceByKey("bpmn-error");

        assertThat(endEventOf(instance)).isEqualTo("handled");
    }

    @Test
    void theErrorCodeHeaderOfTheReplyIsRaisedAsBpmnError() {
        deployWithError("bpmn-error-header", errorBoundaryProcess("direct:business-error-header"), "REJECTED");

        ProcessInstance instance = CE.engine().getRuntimeService().startProcessInstanceByKey("bpmn-error-header");

        assertThat(endEventOf(instance)).isEqualTo("handled");
    }

    @Test
    void anyOtherExceptionFailsTheJobUntilItBecomesAnIncident() {
        CE.deploy("technical-error", """
                <startEvent id="start"/>
                <sequenceFlow id="f1" sourceRef="start" targetRef="send"/>
                <serviceTask id="send" operaton:asyncBefore="true" operaton:expression="${camel.sendTo('direct:technical-error')}"/>
                <sequenceFlow id="f2" sourceRef="send" targetRef="end"/>
                <endEvent id="end"/>
                """);
        ProcessInstance instance = CE.engine().getRuntimeService().startProcessInstanceByKey("technical-error");
        Job job = CE.engine()
                .getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(job.getRetries()).isEqualTo(3);

        for (int attempt = 1; attempt <= 3; attempt++) {
            assertThatThrownBy(() -> CE.engine().getManagementService().executeJob(job.getId()))
                    .hasRootCauseInstanceOf(IllegalStateException.class)
                    .rootCause()
                    .hasMessage("backend down");
        }

        Incident incident = CE.engine()
                .getRuntimeService()
                .createIncidentQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(incident.getIncidentType()).isEqualTo("failedJob");
        assertThat(incident.getActivityId()).isEqualTo("send");
        // the service task did not complete: the instance still waits at it
        assertThat(CE.engine().getRuntimeService().getActiveActivityIds(instance.getId()))
                .containsExactly("send");
    }

    @Test
    void calledOutsideAnExecutionTheServiceFailsLoudly() {
        assertThatThrownBy(() -> new CamelServiceImpl(CE.sender).sendTo("direct:echo"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no current BPMN execution");
    }

    private void deployWithError(String id, String elements, String errorCode) {
        CE.deploy(id, "<error id=\"err\" errorCode=\"" + errorCode + "\"/>", elements);
    }

    private String endEventOf(ProcessInstance instance) {
        assertThat(CE.engine()
                        .getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isZero();
        return CE.engine()
                .getHistoryService()
                .createHistoricActivityInstanceQuery()
                .processInstanceId(instance.getId())
                .activityType("noneEndEvent")
                .singleResult()
                .getActivityId();
    }
}
