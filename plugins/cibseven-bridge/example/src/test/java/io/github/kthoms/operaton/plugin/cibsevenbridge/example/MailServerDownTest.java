/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.cibseven.community.mail.MailConnectorException;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * The error path: no mail server listens on the configured SMTP port, the {@code mail-send} connector fails, the start
 * of the order is rolled back (no process instance, running or historic) and the caller gets the mail extension's own
 * {@code MailConnectorException}, unchanged.
 */
@SpringBootTest(properties = {"camunda.bpm.plugin.mail.smtp.host=127.0.0.1", "camunda.bpm.plugin.mail.smtp.port=1"})
class MailServerDownTest {

    @Autowired
    OrderController orders;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    HistoryService historyService;

    @Test
    void orderIsRolledBackWhenTheMailCannotBeSent() {
        assertThatThrownBy(() -> orders.placeOrder("43", "ada@example.org"))
                .isInstanceOf(MailConnectorException.class)
                .hasMessageContaining("Failed to send mail: Couldn't connect to host, port: 127.0.0.1, 1");

        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processInstanceBusinessKey("43")
                        .count())
                .isZero();
        assertThat(historyService
                        .createHistoricProcessInstanceQuery()
                        .processInstanceBusinessKey("43")
                        .count())
                .isZero();
    }
}
