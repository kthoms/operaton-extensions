/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.templateengines.example;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.Variables;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Starts one order at boot, so that "Review confirmation" is waiting in Tasklist; switch off with
 * {@code example.start-demo-order=false}. With {@code example.omit-shipping-country=true} the order has no
 * {@code shippingCountry}, so that completing the review fails in the Velocity packing slip.
 */
@Component
@ConditionalOnProperty(name = "example.start-demo-order", havingValue = "true", matchIfMissing = true)
class DemoOrderStarter implements ApplicationRunner {

    private static final Logger LOG = LoggerFactory.getLogger(DemoOrderStarter.class);

    private final RuntimeService runtimeService;
    private final boolean omitShippingCountry;

    DemoOrderStarter(
            RuntimeService runtimeService,
            @Value("${example.omit-shipping-country:false}") boolean omitShippingCountry) {
        this.runtimeService = runtimeService;
        this.omitShippingCountry = omitShippingCountry;
    }

    @Override
    public void run(ApplicationArguments args) {
        Map<String, Object> variables = orderVariables("Anne O'Brien & Sons");
        if (omitShippingCountry) {
            variables.remove("shippingCountry");
        }
        ProcessInstance instance =
                runtimeService.startProcessInstanceByKey("order-confirmation", "demo-order-4711", variables);
        // the process waits at "Review confirmation": its input parameter confirmationHtml is visible in Cockpit
        LOG.info("Started order confirmation {}", instance.getId());
    }

    /** The variables of an order as a shop front end would hand them over. */
    static Map<String, Object> orderVariables(String customer) {
        List<OrderLine> items = new ArrayList<>();
        items.add(new OrderLine("Mechanical keyboard", 1, "89.90"));
        items.add(new OrderLine("Wireless mouse", 2, "24.50"));
        Map<String, Object> variables = new HashMap<>();
        variables.put("orderId", 4711L);
        variables.put("customer", customer);
        variables.put("shippingCountry", "Germany");
        variables.put("total", new BigDecimal("138.90").toPlainString());
        variables.put(
                "items",
                Variables.objectValue(items)
                        .serializationDataFormat(Variables.SerializationDataFormats.JSON)
                        .create());
        return variables;
    }
}
