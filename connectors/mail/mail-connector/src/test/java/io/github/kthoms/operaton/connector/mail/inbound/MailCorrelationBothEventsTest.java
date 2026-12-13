/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mail.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.mail.MailServerSupport;
import io.github.kthoms.operaton.connector.mail.config.MailSettings;
import io.github.kthoms.operaton.connector.mail.service.MailService;
import java.lang.reflect.Proxy;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.MessageCorrelationBuilder;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * The message name {@code both-events} is used by a message start event (process {@code both-by-message}) and by an
 * intermediate catch event (process {@code both-waiting}). A correlating route must reach only the catch event; the
 * engine would otherwise fall back to the start event when no instance waits.
 */
@Deployment(resources = "processes/mail-both-events.bpmn")
class MailCorrelationBothEventsTest {

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    private MailServerSupport server;
    private MailService mailService;
    private RuntimeService runtime;

    @BeforeEach
    void setUp() {
        server = new MailServerSupport();
        mailService = new MailService(MailSettings.load("classpath:mail-config.properties"));
        runtime = engine.getProcessEngine().getRuntimeService();
    }

    @AfterEach
    void tearDown() {
        server.close();
    }

    private static InboundSettings correlating() {
        return InboundSettings.builder()
                .pollInterval(Duration.ofMillis(200))
                .route(MailRoute.builder("replies")
                        .businessKeyPattern("\\[(K-\\d+)]")
                        .messageName("both-events")
                        .build())
                .build();
    }

    @Test
    void aReplyToAWaitingInstanceCorrelatesToTheCatchEvent() throws Exception {
        ProcessInstance waiting = runtime.startProcessInstanceByKey("both-waiting", "K-1");
        server.deliver("alice@example.org", "Re: [K-1] hello", "text");
        MailInboundPoller poller = new MailInboundPoller(mailService, correlating(), runtime);

        assertThat(poller.pollOnce()).isEqualTo(1);

        assertThat(runtime.createProcessInstanceQuery()
                        .processInstanceId(waiting.getId())
                        .count())
                .isZero();
        assertThat(runtime.createProcessInstanceQuery()
                        .processDefinitionKey("both-by-message")
                        .count())
                .isZero();
    }

    @Test
    void aReplyWithoutAWaitingInstanceFailsAndDoesNotStartAProcessThroughTheStartEvent() throws Exception {
        server.deliver("alice@example.org", "Re: [K-2] nobody waits", "text");
        MailInboundPoller poller = new MailInboundPoller(mailService, correlating(), runtime);

        assertThat(poller.pollOnce()).isZero();

        assertThat(poller.failedCount()).isEqualTo(1);
        assertThat(runtime.createProcessInstanceQuery().count()).isZero();
    }

    @Test
    void thePollerRefusesToStartOnAnEngineWithAnotherCorrelationBuilder() {
        // an engine with another builder class cannot be built from the supported versions, so the runtime service
        // is a stand-in that returns a foreign builder; nothing else of the engine is called
        MessageCorrelationBuilder foreign = (MessageCorrelationBuilder) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[] {MessageCorrelationBuilder.class},
                (proxy, method, args) -> {
                    throw new UnsupportedOperationException("not part of this test: " + method.getName());
                });
        RuntimeService foreignRuntime = (RuntimeService) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] {RuntimeService.class}, (proxy, method, args) -> {
                    if (method.getName().equals("createMessageCorrelation")) {
                        return foreign;
                    }
                    throw new UnsupportedOperationException("not part of this test: " + method.getName());
                });
        MailInboundPoller poller = new MailInboundPoller(mailService, correlating(), foreignRuntime);

        assertThatThrownBy(poller::start)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("can be restricted to waiting executions");
        assertThat(poller.isRunning()).isFalse();
    }
}
