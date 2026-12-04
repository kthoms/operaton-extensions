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
package io.github.kthoms.operaton.plugin.correlationinbox.example;

import io.github.kthoms.operaton.plugin.correlationinbox.CorrelationInbox;
import io.github.kthoms.operaton.plugin.correlationinbox.CorrelationRequest;
import io.github.kthoms.operaton.plugin.correlationinbox.InboxEntry;
import io.github.kthoms.operaton.plugin.correlationinbox.SubmitResult;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * The endpoint the payment provider calls when a payment is confirmed. It does not correlate: it stores
 * the confirmation in the inbox and answers 202. The payment id is the idempotency id, so the provider
 * may repeat the call as often as it wants.
 */
@RestController
public class PaymentWebhook {

    /** A payment confirmation as the provider sends it. */
    public record PaymentConfirmation(String paymentId, String orderId, double amount) {}

    private final CorrelationInbox inbox;

    public PaymentWebhook(CorrelationInbox inbox) {
        this.inbox = inbox;
    }

    @PostMapping("/payments")
    public ResponseEntity<Map<String, Object>> confirmed(@RequestBody PaymentConfirmation payment) {
        SubmitResult result = inbox.submit(CorrelationRequest.message(OrderService.PAYMENT_MESSAGE)
                .messageId(payment.paymentId())
                .correlationKey("orderId", payment.orderId())
                .variable("paymentId", payment.paymentId())
                .variable("amount", payment.amount())
                .ttl(Duration.ofDays(2))
                .build());
        InboxEntry entry = result.entry();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("entryId", entry.id());
        body.put("state", entry.state().name());
        body.put("duplicate", result.duplicate());
        return ResponseEntity.accepted().body(body);
    }

    /**
     * The operator's endpoint for a dead entry (for example an ambiguous payment after the duplicate order
     * was cancelled): gives it a fresh start. Answers 202 with the entry after the change; a missing or
     * not dead entry is a {@code CorrelationInboxException}, answered with 500 by Spring Boot's default.
     */
    @PostMapping("/payments/inbox/{entryId}/retry")
    public ResponseEntity<Map<String, Object>> retry(@PathVariable String entryId) {
        InboxEntry entry = inbox.retry(entryId);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("entryId", entry.id());
        body.put("state", entry.state().name());
        body.put("attempts", entry.attempts());
        return ResponseEntity.accepted().body(body);
    }
}
