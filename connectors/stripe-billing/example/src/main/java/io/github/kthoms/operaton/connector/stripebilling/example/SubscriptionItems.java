/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripebilling.example;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

/**
 * Reads the id of the first subscription item from the connector's {@code responseJson}. Nested objects are not
 * connector results, and Stripe changes an item (its quantity) by the item's id, so the process keeps that one id.
 * Used in an output mapping, so the long JSON text never becomes a process variable.
 */
@Component("subscriptionItems")
public class SubscriptionItems {

    private final ObjectMapper mapper = new ObjectMapper();

    /**
     * The id of the first item of the subscription.
     *
     * @param responseJson the subscription as Stripe answered it
     * @return the item id, {@code si_...}
     * @throws IllegalStateException when the answer has no item
     */
    public String firstItemId(String responseJson) {
        try {
            JsonNode id = mapper.readTree(responseJson)
                    .path("items")
                    .path("data")
                    .path(0)
                    .path("id");
            if (!id.isTextual()) {
                throw new IllegalStateException("The subscription answer has no items.data[0].id");
            }
            return id.asText();
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("The subscription answer is not JSON", e);
        }
    }
}
