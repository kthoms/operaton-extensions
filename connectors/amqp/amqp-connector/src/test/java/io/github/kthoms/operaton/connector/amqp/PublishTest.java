/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.amqp.RabbitBroker.Received;
import io.github.kthoms.operaton.connector.amqp.connector.AmqpPublishConnector;
import io.github.kthoms.operaton.connector.amqp.connector.PublishAction;
import io.github.kthoms.operaton.connector.amqp.publisher.AmqpDeliveryException;
import io.github.kthoms.operaton.connector.amqp.publisher.OutboundMessage;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** The outbound side against an embedded engine and a real broker. */
class PublishTest {

    static final AmqpConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private static final String TRACEPARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

    @Test
    @Deployment(resources = "bpmn/publish-connector.bpmn")
    void connectorPublishesAfterCommitWithProcessHeaders() {
        String[] topology = RabbitBroker.exchangeWithQueue("connector");
        RuntimeService runtime = engine.getRuntimeService();

        ProcessInstance instance = runtime.startProcessInstanceByKey(
                "publish-connector",
                "order-4711",
                Variables.putValue("exchange", topology[0])
                        .putValue("routingKey", "order.confirmed")
                        .putValue("payload", Map.of("orderId", "order-4711"))
                        .putValue("traceparent", TRACEPARENT));

        List<Received> messages = RabbitBroker.await(topology[1], 1, Duration.ofSeconds(30));
        assertThat(messages).hasSize(1);
        Received message = messages.get(0);
        assertThat(message.body()).isEqualTo("{\"orderId\":\"order-4711\"}");
        assertThat(message.routingKey()).isEqualTo("order.confirmed");
        assertThat(message.properties().getContentType()).isEqualTo("application/json");
        assertThat(message.properties().getDeliveryMode()).isEqualTo(2);
        assertThat(message.properties().getMessageId()).isEqualTo("order-4711");
        assertThat(message.header(PublishAction.HEADER_PROCESS_INSTANCE_ID)).isEqualTo(instance.getId());
        assertThat(message.header(PublishAction.HEADER_BUSINESS_KEY)).isEqualTo("order-4711");
        assertThat(message.header(PublishAction.HEADER_ACTIVITY_ID)).isEqualTo("send");
        assertThat(message.header(PublishAction.HEADER_PROCESS_DEFINITION_ID)).startsWith("publish-connector:");
        assertThat(message.header(PublishAction.TRACEPARENT)).isEqualTo(TRACEPARENT);
    }

    @Test
    @Deployment(resources = "bpmn/publish-connector.bpmn")
    void invalidTraceparentVariableIsNotPropagated() {
        String[] topology = RabbitBroker.exchangeWithQueue("badtrace");

        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "publish-connector",
                        Variables.putValue("exchange", topology[0])
                                .putValue("routingKey", "x")
                                .putValue("payload", "text")
                                .putValue("traceparent", "not-a-traceparent"));

        Received message =
                RabbitBroker.await(topology[1], 1, Duration.ofSeconds(30)).get(0);
        assertThat(message.header(PublishAction.TRACEPARENT)).isNull();
        assertThat(message.properties().getContentType()).isEqualTo("text/plain");
    }

    @Test
    @Deployment(resources = "bpmn/publish-then-fail.bpmn")
    void nothingIsPublishedWhenTheTransactionRollsBack() {
        String[] topology = RabbitBroker.exchangeWithQueue("rollback");
        RuntimeService runtime = engine.getRuntimeService();

        assertThatThrownBy(() -> runtime.startProcessInstanceByKey(
                        "publish-then-fail",
                        Variables.putValue("exchange", topology[0])
                                .putValue("routingKey", "never")
                                .putValue("payload", "never")))
                .hasMessageContaining("boom");

        assertThat(runtime.createProcessInstanceQuery().count()).isZero();
        assertThat(RabbitBroker.read(topology[1], Duration.ofSeconds(1))).isEmpty();
    }

    @Test
    @Deployment(resources = "bpmn/publish-delegate.bpmn")
    void delegatePublishesWithExplicitHeadersContentTypeAndNonPersistentMode() {
        String[] topology = RabbitBroker.exchangeWithQueue("delegate");

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "publish-delegate",
                        "bk-1",
                        Variables.putValue("exchange", topology[0])
                                .putValue("routingKey", "d")
                                .putValue("payload", "hello"));

        Received message =
                RabbitBroker.await(topology[1], 1, Duration.ofSeconds(30)).get(0);
        assertThat(message.body()).isEqualTo("hello");
        assertThat(message.properties().getContentType()).isEqualTo("text/x-test");
        assertThat(message.properties().getDeliveryMode()).isEqualTo(1);
        assertThat(message.header("x-custom")).isEqualTo("yes");
        assertThat(message.properties().getHeaders().get("x-number")).isEqualTo(7L);
        assertThat(message.header(PublishAction.HEADER_PROCESS_INSTANCE_ID)).isEqualTo(instance.getId());
    }

    @Test
    @Deployment(resources = "bpmn/publish-immediate.bpmn")
    void immediateModePublishesInsideTheTransactionAndReportsTheConfirm() {
        String[] topology = RabbitBroker.exchangeWithQueue("immediate");

        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "publish-immediate",
                        Variables.putValue("exchange", topology[0])
                                .putValue("routingKey", "now")
                                .putValue("payload", "now"));

        assertThat(RabbitBroker.read(topology[1], Duration.ofSeconds(1))).hasSize(1);
    }

    @Test
    @Deployment(resources = "bpmn/publish-immediate.bpmn")
    void unroutableMessageFailsAnImmediatePublishAndRollsTheProcessBack() {
        // an exchange without a bound queue: the mandatory message is returned by the broker
        String exchange = RabbitBroker.unique("unbound");
        try (var connection = RabbitBroker.connect();
                var channel = connection.createChannel()) {
            channel.exchangeDeclare(exchange, "direct", false, true, null);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        RuntimeService runtime = engine.getRuntimeService();

        assertThatThrownBy(() -> runtime.startProcessInstanceByKey(
                        "publish-immediate",
                        Variables.putValue("exchange", exchange)
                                .putValue("routingKey", "nowhere")
                                .putValue("payload", "x")))
                .isInstanceOf(AmqpDeliveryException.class)
                .hasStackTraceContaining("returned as unroutable");
        assertThat(runtime.createProcessInstanceQuery().count()).isZero();
    }

    @Test
    void mandatoryFalseDropsAnUnroutableMessageSilentlyByDesign() {
        PLUGIN.getBrokers()
                .get("main")
                .publisher()
                .sendNow(OutboundMessage.builder()
                        .exchange("")
                        .routingKey(RabbitBroker.unique("no-such-queue"))
                        .mandatory(false)
                        .build());
    }

    @Test
    void connectorRejectsUnknownParametersBrokersAndMissingBrokers() {
        AmqpPublishConnector connector = new AmqpPublishConnector();

        assertThatThrownBy(() -> connector.createRequest().with("exchang", "t").execute())
                .hasMessageContaining("Unknown parameter 'exchang'");
        assertThatThrownBy(() -> connector.createRequest().routingKey("q").execute())
                .hasMessageContaining("No AMQP broker configured");
        connector.setBrokers(PLUGIN.getBrokers());
        assertThatThrownBy(() -> connector
                        .createRequest()
                        .with("broker", "other")
                        .routingKey("q")
                        .execute())
                .hasMessageContaining("unknown broker 'other'");
    }

    @Test
    void connectorPublishesWithExplicitBrokerOutsideAProcess() {
        String queue = RabbitBroker.queue("direct");
        AmqpPublishConnector connector = new AmqpPublishConnector();
        connector.setBrokers(PLUGIN.getBrokers());

        var response = connector
                .createRequest()
                .with("broker", "main")
                .with("deliveryMode", "IMMEDIATE")
                .routingKey(queue)
                .body(new byte[] {1, 2, 3})
                .headers(Map.of("x-flag", true))
                .execute();

        Object confirmed = response.getResponseParameter("confirmed");
        assertThat(confirmed).isEqualTo(true);
        Received message = RabbitBroker.read(queue, Duration.ofSeconds(1)).get(0);
        assertThat(message.properties().getContentType()).isEqualTo("application/octet-stream");
        assertThat(message.properties().getHeaders().get("x-flag")).isEqualTo(true);
    }

    @Test
    void afterCommitOutsideAnEngineCommandFails() {
        assertThatThrownBy(() -> PLUGIN.getBrokers()
                        .get("main")
                        .publisher()
                        .sendAfterCommit(OutboundMessage.builder().build()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no engine command is active");
    }

    @Test
    void publishSurvivesTheLossOfTheConnection() {
        String queue = RabbitBroker.queue("recovery");
        var publisher = PLUGIN.getBrokers().get("main").publisher();
        publisher.sendNow(OutboundMessage.builder().routingKey(queue).build());

        RabbitBroker.closeAllConnections();

        org.awaitility.Awaitility.await()
                .atMost(Duration.ofSeconds(30))
                .ignoreExceptions()
                .untilAsserted(() -> {
                    publisher.sendNow(
                            OutboundMessage.builder().routingKey(queue).build());
                });
        assertThat(RabbitBroker.read(queue, Duration.ofSeconds(1))).hasSizeGreaterThanOrEqualTo(2);
    }
}
