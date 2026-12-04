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
package io.github.kthoms.operaton.connector.camel.example;

import static io.github.kthoms.operaton.connector.camel.OperatonBpmConstants.EXCHANGE_HEADER_BUSINESS_KEY;
import static io.github.kthoms.operaton.connector.camel.OperatonBpmConstants.EXCHANGE_HEADER_ERROR_CODE;
import static io.github.kthoms.operaton.connector.camel.OperatonBpmConstants.EXCHANGE_HEADER_ERROR_MESSAGE;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import org.apache.camel.Exchange;
import org.apache.camel.builder.RouteBuilder;
import org.operaton.bpm.engine.delegate.BpmnError;
import org.springframework.stereotype.Component;

/**
 * The three Camel routes of the order process.
 *
 * <ul>
 *   <li>{@code order-inbox}: a JSON file in the inbox folder starts the process ({@code operaton-bpm:start});
 *       a file that is not a valid order is moved to {@code .failed} and no process is started;
 *   <li>{@code credit-check}: answers the service task "Check credit" ({@code ${camelSend}});
 *   <li>{@code ship-order}: works the external task topic {@code ship-order} ({@code operaton-bpm:poll-externalTasks})
 *       and writes the shipping label to the outbox folder.
 * </ul>
 */
@Component
public class OrderRoutes extends RouteBuilder {

    /** Orders above this total need an approval. */
    static final double APPROVAL_LIMIT = 1000;

    /** Customers that may not order. */
    static final Set<String> BLOCKED_CUSTOMERS = Set.of("blocked-corp");

    private static final ObjectMapper JSON = new ObjectMapper();

    @Override
    public void configure() {
        from("file:{{order.inbox}}?include=.*\\.json&move=.done&moveFailed=.failed&delay=500")
                .routeId("order-inbox")
                .process(OrderRoutes::readOrder)
                .to("operaton-bpm:start?processDefinitionKey=order-fulfilment");

        from("direct:check-credit").routeId("credit-check").process(OrderRoutes::checkCredit);

        from("operaton-bpm:poll-externalTasks?topic=ship-order&delay=500&lockDuration=60s&retries=2&retryTimeout=5s")
                .routeId("ship-order")
                .process(OrderRoutes::prepareLabel)
                .to("file:{{order.outbox}}?fileExist=Override")
                // the Map body completes the task and sets these variables
                .process(exchange -> exchange.getMessage()
                        .setBody(Map.of("trackingNumber", exchange.getProperty("trackingNumber"))));
    }

    /** The file body is JSON data only (no type information is read); the order id becomes the business key. */
    @SuppressWarnings("unchecked")
    static void readOrder(Exchange exchange) throws IOException {
        Map<String, Object> order = JSON.readValue(exchange.getMessage().getBody(byte[].class), Map.class);
        for (String field : new String[] {"orderId", "customer", "total", "address"}) {
            if (order.get(field) == null) {
                throw new IllegalArgumentException("The order file has no '" + field + "'");
            }
        }
        if (!(order.get("total") instanceof Number)) {
            throw new IllegalArgumentException("The order total is not a number");
        }
        exchange.getMessage()
                .setHeader(EXCHANGE_HEADER_BUSINESS_KEY, order.get("orderId").toString());
        exchange.getMessage().setBody(order);
    }

    /** A blocked customer is refused with a BPMN error; any other order needs an approval above the limit. */
    @SuppressWarnings("unchecked")
    static void checkCredit(Exchange exchange) {
        Map<String, Object> order = exchange.getMessage().getBody(Map.class);
        if (BLOCKED_CUSTOMERS.contains(order.get("customer"))) {
            exchange.getMessage().setHeader(EXCHANGE_HEADER_ERROR_CODE, "CUSTOMER_BLOCKED");
            exchange.getMessage().setHeader(EXCHANGE_HEADER_ERROR_MESSAGE, "The customer may not order");
            return;
        }
        double total = ((Number) order.get("total")).doubleValue();
        exchange.getMessage().setBody(Map.of("approvalNeeded", total > APPROVAL_LIMIT));
    }

    /**
     * Turns the task's variables into the label file. The tracking number derives from the order id, so a task that
     * is worked twice overwrites the same label instead of creating a second one.
     */
    @SuppressWarnings("unchecked")
    static void prepareLabel(Exchange exchange) {
        Map<String, Object> order = exchange.getMessage().getBody(Map.class);
        Object address = order.get("address");
        if (address == null || address.toString().isBlank()) {
            throw new BpmnError("INVALID_ADDRESS", "The order has no shipping address");
        }
        String orderId = order.get("orderId").toString();
        String trackingNumber = "TRK-" + orderId.toUpperCase();
        exchange.setProperty("trackingNumber", trackingNumber);
        exchange.getMessage().setHeader(Exchange.FILE_NAME, orderId + ".label");
        exchange.getMessage()
                .setBody("Order: " + orderId + "\nTracking: " + trackingNumber + "\nShip to: " + address + "\n");
    }
}
