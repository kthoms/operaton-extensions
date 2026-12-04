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

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.camel.CamelExecutionException;
import org.apache.camel.Exchange;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.support.DefaultHeaderFilterStrategy;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.MismatchingMessageCorrelationException;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** Camel to BPMN: the producers of the operaton-bpm component start, message and signal. */
class CamelToBpmnTest {

    static final CamelEngine CE = new CamelEngine();

    @RegisterExtension
    static ProcessEngineExtension engine = CE.extension;

    private static final String WAIT = """
            <startEvent id="start"/>
            <sequenceFlow id="f1" sourceRef="start" targetRef="waitTask"/>
            <receiveTask id="waitTask"/>
            <sequenceFlow id="f2" sourceRef="waitTask" targetRef="end"/>
            <endEvent id="end"/>
            """;

    ProducerTemplate template;
    RuntimeService runtime;

    @BeforeEach
    void start() throws Exception {
        CE.start(new RouteBuilder() {
            @Override
            public void configure() {
                from("direct:start").to("operaton-bpm:start?processDefinitionKey=wait");
                from("direct:start-body")
                        .to("operaton-bpm:start?processDefinitionKey=wait&copyBodyAsVariable=document");
                from("direct:start-all").to("operaton-bpm:start?processDefinitionKey=wait&copyVariablesToOutBody=*");
                from("direct:start-some").to("operaton-bpm:start?processDefinitionKey=wait&copyVariablesToOutBody=a,c");
                from("direct:start-one").to("operaton-bpm:start?processDefinitionKey=wait&copyVariablesToOutBody=b");
                from("direct:start-headers").to("operaton-bpm:start?processDefinitionKey=wait&copyHeaders=true");
                from("direct:start-no-key").to("operaton-bpm:start");
                from("direct:message").to("operaton-bpm:message?messageName=payment-received");
                from("direct:message-corr")
                        .to("operaton-bpm:message?messageName=payment-received&correlationKeyName=orderId");
                from("direct:message-corr-typed")
                        .setProperty("CamelOperatonBpmCorrelationKeyType", simple("${header.keyType}"))
                        .to("operaton-bpm:message?messageName=payment-received&correlationKeyName=orderId");
                from("direct:message-start").to("operaton-bpm:message?messageName=order-placed");
                from("direct:signal-activity").to("operaton-bpm:signal?activityId=waitTask");
                from("direct:signal-broadcast").to("operaton-bpm:signal?signalName=go");
            }
        });
        template = CE.camel.createProducerTemplate();
        runtime = CE.engine().getRuntimeService();
    }

    @AfterEach
    void cleanUp() throws Exception {
        template.close();
        CE.cleanUp();
    }

    @AfterAll
    static void stop() throws Exception {
        CE.stop();
    }

    @Test
    void startCreatesAnInstanceWithTheMapBodyAsVariablesAndTheBusinessKey() {
        CE.deploy("wait", WAIT);

        Object processInstanceId = template.requestBodyAndHeader(
                "direct:start", Map.of("a", 1, "b", "two"), "CamelOperatonBpmBusinessKey", "bk-1");

        ProcessInstance instance = runtime.createProcessInstanceQuery().singleResult();
        assertThat(processInstanceId).isEqualTo(instance.getId());
        assertThat(instance.getBusinessKey()).isEqualTo("bk-1");
        assertThat(instance.getProcessDefinitionId()).startsWith("wait:");
        assertThat(runtime.getVariables(instance.getId())).isEqualTo(Map.of("a", 1, "b", "two"));
    }

    @Test
    void startCopiesANonMapBodyIntoTheConfiguredVariableAndDefaultsToCamelBody() {
        CE.deploy("wait", WAIT);

        template.requestBody("direct:start-body", "<invoice/>");
        template.requestBody("direct:start", "plain");

        List<ProcessInstance> instances = runtime.createProcessInstanceQuery().list();
        assertThat(instances).hasSize(2);
        assertThat(runtime.createVariableInstanceQuery()
                        .variableName("document")
                        .singleResult()
                        .getValue())
                .isEqualTo("<invoice/>");
        assertThat(runtime.createVariableInstanceQuery()
                        .variableName("camelBody")
                        .singleResult()
                        .getValue())
                .isEqualTo("plain");
    }

    @Test
    void startCanReturnAllSomeOrOneVariableInsteadOfTheInstanceId() {
        CE.deploy("wait", WAIT);
        Map<String, Object> body = Map.of("a", 1, "b", "two", "c", true);

        assertThat(template.requestBody("direct:start-all", body)).isEqualTo(body);
        assertThat(template.requestBody("direct:start-some", body)).isEqualTo(Map.of("a", 1, "c", true));
        assertThat(template.requestBody("direct:start-one", body)).isEqualTo("two");
    }

    @Test
    void startSetsTheProcessIdsAsExchangeProperties() {
        CE.deploy("wait", WAIT);

        Exchange reply = template.request("direct:start", exchange -> {
            exchange.getIn().setBody(Map.of("a", 1));
            exchange.getIn().setHeader("CamelOperatonBpmBusinessKey", "bk-2");
        });

        ProcessInstance instance = runtime.createProcessInstanceQuery().singleResult();
        assertThat(reply.getProperty("CamelOperatonBpmProcessInstanceId")).isEqualTo(instance.getId());
        assertThat(reply.getProperty("CamelOperatonBpmProcessDefinitionId"))
                .isEqualTo(instance.getProcessDefinitionId());
        assertThat(reply.getProperty("CamelOperatonBpmBusinessKey")).isEqualTo("bk-2");
    }

    @Test
    void startCanCopyTheHeadersAsVariables() {
        CE.deploy("wait", WAIT);

        template.requestBodyAndHeaders("direct:start-headers", Map.of("a", 1), Map.of("tenant", "acme"));

        ProcessInstance instance = runtime.createProcessInstanceQuery().singleResult();
        assertThat(runtime.getVariables(instance.getId())).isEqualTo(Map.of("a", 1, "tenant", "acme"));
    }

    @Test
    void startTakesTheProcessKeyFromTheHeaderWhenTheUriHasNone() {
        CE.deploy("wait", WAIT);

        template.requestBodyAndHeader(
                "direct:start-no-key", Map.of("a", 1), "CamelOperatonBpmProcessDefinitionKey", "wait");

        assertThat(runtime.createProcessInstanceQuery().count()).isEqualTo(1);
    }

    @Test
    void startWithoutAnyProcessKeyAndForAnUnknownProcessFailsLoudly() {
        assertThatThrownBy(() -> template.requestBody("direct:start-no-key", Map.of("a", 1)))
                .isInstanceOf(CamelExecutionException.class)
                .hasRootCauseInstanceOf(IllegalArgumentException.class)
                .rootCause()
                .hasMessageContaining("No process to start");
        assertThatThrownBy(() -> template.requestBody("direct:start", Map.of("a", 1)))
                .isInstanceOf(CamelExecutionException.class)
                .hasRootCauseInstanceOf(org.operaton.bpm.engine.exception.NullValueException.class);
        assertThat(runtime.createProcessInstanceQuery().count()).isZero();
    }

    private static final String MESSAGE = "<message id=\"m\" name=\"payment-received\"/>";
    private static final String CATCH_MESSAGE = """
            <startEvent id="start"/>
            <sequenceFlow id="f1" sourceRef="start" targetRef="catch"/>
            <intermediateCatchEvent id="catch"><messageEventDefinition id="md" messageRef="m"/></intermediateCatchEvent>
            <sequenceFlow id="f2" sourceRef="catch" targetRef="end"/>
            <endEvent id="end"/>
            """;

    @Test
    void messageCorrelatesByBusinessKeyAndPassesTheBodyAsVariables() {
        CE.deploy("catch-message", MESSAGE, CATCH_MESSAGE);
        ProcessInstance first = runtime.startProcessInstanceByKey("catch-message", "order-1");
        ProcessInstance second = runtime.startProcessInstanceByKey("catch-message", "order-2");

        template.requestBodyAndHeader("direct:message", Map.of("paid", 42), "CamelOperatonBpmBusinessKey", "order-2");

        assertThat(runtime.createProcessInstanceQuery()
                        .processInstanceId(second.getId())
                        .count())
                .isZero();
        assertThat(runtime.createProcessInstanceQuery()
                        .processInstanceId(first.getId())
                        .count())
                .isEqualTo(1);
        assertThat(CE.engine()
                        .getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(second.getId())
                        .variableName("paid")
                        .singleResult()
                        .getValue())
                .isEqualTo(42);
    }

    @Test
    void messageCorrelatesByCorrelationKeyVariable() {
        CE.deploy("catch-message", MESSAGE, CATCH_MESSAGE);
        ProcessInstance first = runtime.startProcessInstanceByKey("catch-message", Map.of("orderId", "o-1"));
        ProcessInstance second = runtime.startProcessInstanceByKey("catch-message", Map.of("orderId", "o-2"));

        template.requestBodyAndHeader(
                "direct:message-corr", Map.of("paid", 1), "CamelOperatonBpmCorrelationKey", "o-1");

        assertThat(runtime.createProcessInstanceQuery()
                        .processInstanceId(first.getId())
                        .count())
                .isZero();
        assertThat(runtime.createProcessInstanceQuery()
                        .processInstanceId(second.getId())
                        .count())
                .isEqualTo(1);
    }

    @Test
    void messageCorrelatesByProcessInstanceIdAndReportsItBack() {
        CE.deploy("catch-message", MESSAGE, CATCH_MESSAGE);
        ProcessInstance first = runtime.startProcessInstanceByKey("catch-message");
        ProcessInstance second = runtime.startProcessInstanceByKey("catch-message");

        Exchange reply = template.request(
                "direct:message",
                exchange -> exchange.getIn().setHeader("CamelOperatonBpmProcessInstanceId", first.getId()));

        assertThat(reply.getException()).isNull();
        assertThat(reply.getProperty("CamelOperatonBpmProcessInstanceId")).isEqualTo(first.getId());
        assertThat(runtime.createProcessInstanceQuery()
                        .processInstanceId(first.getId())
                        .count())
                .isZero();
        assertThat(runtime.createProcessInstanceQuery()
                        .processInstanceId(second.getId())
                        .count())
                .isEqualTo(1);
    }

    @Test
    void aMessageStartEventStartsAnInstance() {
        CE.deploy("start-by-message", "<message id=\"m\" name=\"order-placed\"/>", """
                <startEvent id="start"><messageEventDefinition id="md" messageRef="m"/></startEvent>
                <sequenceFlow id="f1" sourceRef="start" targetRef="waitTask"/>
                <receiveTask id="waitTask"/>
                """);

        template.requestBody("direct:message-start", Map.of("orderId", "o-9"));

        ProcessInstance instance = runtime.createProcessInstanceQuery().singleResult();
        assertThat(instance.getProcessDefinitionId()).startsWith("start-by-message:");
        assertThat(runtime.getVariables(instance.getId())).isEqualTo(Map.of("orderId", "o-9"));
    }

    @Test
    void aMessageThatMatchesNothingFailsLoudly() {
        CE.deploy("catch-message", MESSAGE, CATCH_MESSAGE);
        runtime.startProcessInstanceByKey("catch-message", "order-1");

        assertThatThrownBy(() -> template.requestBodyAndHeader(
                        "direct:message", Map.of("paid", 1), "CamelOperatonBpmBusinessKey", "order-unknown"))
                .isInstanceOf(CamelExecutionException.class)
                .hasRootCauseInstanceOf(MismatchingMessageCorrelationException.class);
        assertThat(runtime.createProcessInstanceQuery().count()).isEqualTo(1);
    }

    @Test
    void aMissingCorrelationKeyValueFailsLoudly() {
        assertThatThrownBy(() -> template.requestBody("direct:message-corr", Map.of("paid", 1)))
                .hasRootCauseInstanceOf(IllegalArgumentException.class)
                .rootCause()
                .hasMessageContaining("Missing value CamelOperatonBpmCorrelationKey");
    }

    @Test
    void signalContinuesTheReceiveTaskOfTheInstanceFoundByIdOrBusinessKey() {
        CE.deploy("wait", WAIT);
        ProcessInstance byId = runtime.startProcessInstanceByKey("wait");
        ProcessInstance byKey = runtime.startProcessInstanceByKey("wait", "bk-sig");
        ProcessInstance untouched = runtime.startProcessInstanceByKey("wait");

        template.requestBodyAndHeader(
                "direct:signal-activity", Map.of("x", 1), "CamelOperatonBpmProcessInstanceId", byId.getId());
        template.requestBodyAndHeader(
                "direct:signal-activity", Map.of("x", 2), "CamelOperatonBpmBusinessKey", "bk-sig");

        assertThat(runtime.createProcessInstanceQuery().list())
                .extracting(ProcessInstance::getId)
                .containsExactly(untouched.getId());
        assertThat(CE.engine()
                        .getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(byKey.getId())
                        .variableName("x")
                        .singleResult()
                        .getValue())
                .isEqualTo(2);
    }

    @Test
    void signalWithoutATargetOrWithoutAWaitingActivityFailsLoudly() {
        CE.deploy("wait", WAIT);
        ProcessInstance instance = runtime.startProcessInstanceByKey("wait");
        runtime.signal(runtime.createExecutionQuery()
                .processInstanceId(instance.getId())
                .singleResult()
                .getId());
        ProcessInstance other = runtime.startProcessInstanceByKey("wait", "bk-other");

        assertThatThrownBy(() -> template.requestBody("direct:signal-activity", Map.of()))
                .hasRootCauseInstanceOf(IllegalArgumentException.class)
                .rootCause()
                .hasMessageContaining("Could not find the process instance to signal");
        assertThatThrownBy(() -> template.requestBodyAndHeader(
                        "direct:signal-activity", Map.of(), "CamelOperatonBpmProcessInstanceId", "no-such-instance"))
                .hasRootCauseInstanceOf(IllegalStateException.class)
                .rootCause()
                .hasMessageContaining("has no execution waiting in the activity 'waitTask'");
        assertThat(runtime.createProcessInstanceQuery()
                        .processInstanceId(other.getId())
                        .count())
                .isEqualTo(1);
    }

    @Test
    void aBroadcastSignalContinuesEveryInstanceThatCatchesIt() {
        CE.deploy("catch-signal", "<signal id=\"s\" name=\"go\"/>", """
                <startEvent id="start"/>
                <sequenceFlow id="f1" sourceRef="start" targetRef="catch"/>
                <intermediateCatchEvent id="catch"><signalEventDefinition id="sd" signalRef="s"/></intermediateCatchEvent>
                <sequenceFlow id="f2" sourceRef="catch" targetRef="end"/>
                <endEvent id="end"/>
                """);
        runtime.startProcessInstanceByKey("catch-signal");
        runtime.startProcessInstanceByKey("catch-signal");
        CE.deploy("wait", WAIT);
        ProcessInstance notCatching = runtime.startProcessInstanceByKey("wait");

        template.requestBody("direct:signal-broadcast", new HashMap<String, Object>());

        assertThat(runtime.createProcessInstanceQuery().list())
                .extracting(ProcessInstance::getId)
                .containsExactly(notCatching.getId());
    }

    @Test
    void theCorrelationKeyTypeSelectsAnAllowedValueType() {
        CE.deploy("catch-message", MESSAGE, CATCH_MESSAGE);
        ProcessInstance numeric = runtime.startProcessInstanceByKey("catch-message", Map.of("orderId", 42L));
        ProcessInstance text = runtime.startProcessInstanceByKey("catch-message", Map.of("orderId", "42"));

        template.requestBodyAndHeaders(
                "direct:message-corr-typed",
                Map.of("paid", 1),
                Map.of("CamelOperatonBpmCorrelationKey", "42", "keyType", "java.lang.Long"));

        // only the instance whose variable is the Long 42 was correlated
        assertThat(runtime.createProcessInstanceQuery().list())
                .extracting(ProcessInstance::getId)
                .containsExactly(text.getId());
        assertThat(runtime.createProcessInstanceQuery()
                        .processInstanceId(numeric.getId())
                        .count())
                .isZero();
    }

    @Test
    void aCorrelationKeyTypeThatIsNotOnTheAllowlistIsRefusedAndNothingIsCorrelated() {
        CE.deploy("catch-message", MESSAGE, CATCH_MESSAGE);
        runtime.startProcessInstanceByKey("catch-message", Map.of("orderId", "42"));

        assertThatThrownBy(() -> template.requestBodyAndHeaders(
                        "direct:message-corr-typed",
                        Map.of("paid", 1),
                        Map.of("CamelOperatonBpmCorrelationKey", "42", "keyType", "java.lang.Runtime")))
                .isInstanceOf(CamelExecutionException.class)
                .hasRootCauseInstanceOf(IllegalArgumentException.class)
                .rootCause()
                .hasMessageContaining("CamelOperatonBpmCorrelationKeyType 'java.lang.Runtime' is not supported");
        assertThat(runtime.createProcessInstanceQuery().count()).isEqualTo(1);
        assertThat(runtime.createProcessInstanceQuery().active().count()).isEqualTo(1);
        assertThat(runtime.createVariableInstanceQuery().variableName("paid").count())
                .isZero();
    }

    /** Camel's header filter strategies (http, jms, kafka, ...) drop what a peer sends under these names. */
    @Test
    void everyHeaderOfTheComponentIsDroppedByCamelsInboundHeaderFilter() throws Exception {
        DefaultHeaderFilterStrategy strategy = new DefaultHeaderFilterStrategy();
        strategy.setInFilterStartsWith(DefaultHeaderFilterStrategy.CAMEL_FILTER_STARTS_WITH);
        Exchange exchange = new org.apache.camel.support.DefaultExchange(CE.camel);
        int checked = 0;
        for (Field field : OperatonBpmConstants.class.getFields()) {
            if (Modifier.isStatic(field.getModifiers()) && field.getName().startsWith("EXCHANGE_HEADER_")) {
                String name = (String) field.get(null);
                assertThat(strategy.applyFilterToExternalHeaders(name, "from-a-peer", exchange))
                        .as("an inbound header %s must be filtered", name)
                        .isTrue();
                checked++;
            }
        }
        assertThat(checked).isEqualTo(13);
    }

    @Test
    void aHeaderOfAPeerWithTheOldNameDoesNotSelectTheProcessToStart() {
        CE.deploy("wait", WAIT);

        assertThatThrownBy(() -> template.requestBodyAndHeader(
                        "direct:start-no-key", Map.of("a", 1), "OperatonBpmProcessDefinitionKey", "wait"))
                .hasRootCauseInstanceOf(IllegalArgumentException.class)
                .rootCause()
                .hasMessageContaining("No process to start");
        assertThat(runtime.createProcessInstanceQuery().count()).isZero();
    }

    @Test
    void aHeaderOfAPeerWithTheOldNameDoesNotSelectTheInstanceToSignalOrCorrelate() {
        CE.deploy("wait", WAIT);
        ProcessInstance first = runtime.startProcessInstanceByKey("wait", "bk-1");
        runtime.startProcessInstanceByKey("wait", "bk-2");
        CE.deploy("catch-message", MESSAGE, CATCH_MESSAGE);
        runtime.startProcessInstanceByKey("catch-message", "m-1");
        runtime.startProcessInstanceByKey("catch-message", "m-2");

        assertThatThrownBy(() -> template.requestBodyAndHeader(
                        "direct:signal-activity", Map.of(), "OperatonBpmProcessInstanceId", first.getId()))
                .hasRootCauseInstanceOf(IllegalArgumentException.class)
                .rootCause()
                .hasMessageContaining("Could not find the process instance to signal");
        assertThatThrownBy(() -> template.requestBodyAndHeader(
                        "direct:signal-activity", Map.of(), "OperatonBpmBusinessKey", "bk-1"))
                .hasRootCauseInstanceOf(IllegalArgumentException.class);
        // the message is not narrowed to the business key: it matches two instances and so correlates none
        assertThatThrownBy(() ->
                        template.requestBodyAndHeader("direct:message", Map.of(), "OperatonBpmBusinessKey", "m-1"))
                .isInstanceOf(CamelExecutionException.class);
        assertThatThrownBy(() -> template.requestBodyAndHeader(
                        "direct:message-corr", Map.of(), "OperatonBpmCorrelationKey", "o-1"))
                .hasRootCauseInstanceOf(IllegalArgumentException.class)
                .rootCause()
                .hasMessageContaining("Missing value CamelOperatonBpmCorrelationKey");
        assertThat(runtime.createProcessInstanceQuery().count()).isEqualTo(4);
    }

    @Test
    void optionsThatDoNotBelongToAnOperationAreRejected() {
        CE.camel.getRegistry();
        assertThatThrownBy(() -> CE.camel.getEndpoint("operaton-bpm:message").createProducer())
                .hasMessageContaining("needs the option messageName");
        assertThatThrownBy(() -> CE.camel
                        .getEndpoint("operaton-bpm:message?messageName=m&activityId=a")
                        .createProducer())
                .hasMessageContaining("does not support the option activityId");
        assertThatThrownBy(() -> CE.camel.getEndpoint("operaton-bpm:signal").createProducer())
                .hasMessageContaining("exactly one of signalName");
        assertThatThrownBy(() -> CE.camel
                        .getEndpoint("operaton-bpm:poll-externalTasks?topic=t")
                        .createProducer())
                .hasMessageContaining("is a consumer endpoint");
        assertThatThrownBy(() -> CE.camel.getEndpoint("operaton-bpm:start").createConsumer(exchange -> {}))
                .hasMessageContaining("only poll-externalTasks can be consumed");
        assertThatThrownBy(() -> CE.camel.getEndpoint("operaton-bpm:launch"))
                .hasRootCauseInstanceOf(IllegalArgumentException.class)
                .rootCause()
                .hasMessageContaining("Unknown operation 'launch'");
        assertThatThrownBy(() -> CE.camel.getEndpoint("operaton-bpm:start?noSuchOption=1"))
                .hasMessageContaining("noSuchOption");
    }
}
