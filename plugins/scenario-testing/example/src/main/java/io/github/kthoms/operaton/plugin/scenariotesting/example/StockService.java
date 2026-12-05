/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.scenariotesting.example;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;

/** A minimal in-memory warehouse: how many units of each article can still be promised. */
@Service
public class StockService {

    private final Map<String, Integer> available = new ConcurrentHashMap<>(Map.of("laptop", 5, "monitor", 20));

    /** Reserves the quantity if the full amount is available; returns whether it was reserved. */
    public boolean reserve(String sku, int quantity) {
        if (!available.containsKey(sku)) {
            throw new IllegalArgumentException("unknown article '" + sku + "'");
        }
        boolean[] reserved = {false};
        available.computeIfPresent(sku, (key, units) -> {
            if (units >= quantity) {
                reserved[0] = true;
                return units - quantity;
            }
            return units;
        });
        return reserved[0];
    }

    public void release(String sku, int quantity) {
        if (available.computeIfPresent(sku, (key, units) -> units + quantity) == null) {
            throw new IllegalArgumentException("unknown article '" + sku + "', cannot release stock");
        }
    }

    public int available(String sku) {
        Integer units = available.get(sku);
        if (units == null) {
            throw new IllegalArgumentException("unknown article '" + sku + "'");
        }
        return units;
    }

    /** Sets the stock of an article; used to bring the warehouse into a known state. */
    public void setAvailable(String sku, int units) {
        available.put(sku, units);
    }
}
