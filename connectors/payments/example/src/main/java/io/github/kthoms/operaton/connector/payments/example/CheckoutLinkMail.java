/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments.example;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Hands the checkout link of the created payment to the customer. The example only logs the hand-over and remembers
 * the last link per order, so that the demo and the test can show it; a real shop sends a mail or shows the link on
 * its confirmation page here. The task runs in the job that follows {@code Create payment}, so a failed mail is
 * retried without creating the payment again.
 */
@Component("checkoutLinkMail")
public class CheckoutLinkMail implements JavaDelegate {

    private static final Logger LOG = LoggerFactory.getLogger(CheckoutLinkMail.class);

    private final Map<String, String> sent = new ConcurrentHashMap<>();

    @Override
    public void execute(DelegateExecution execution) {
        String orderId = (String) execution.getVariable("orderId");
        String link = (String) execution.getVariable("paymentCheckoutUrl");
        if (link == null || link.isBlank()) {
            throw new IllegalStateException(
                    "The payment has no checkout URL to send to the customer of order " + orderId);
        }
        sent.put(orderId, link);
        LOG.info("Mail to the customer of order {}: pay at {}", orderId, link);
    }

    /** The checkout link last handed to the customer of an order, or {@code null} when none was. */
    public String linkSentFor(String orderId) {
        return sent.get(orderId);
    }
}
