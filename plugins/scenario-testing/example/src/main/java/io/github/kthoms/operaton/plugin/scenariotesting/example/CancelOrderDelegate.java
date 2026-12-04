/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.scenariotesting.example;

import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.springframework.stereotype.Component;

/** Service task "Cancel order and release stock": gives the reserved units back to the warehouse. */
@Component("cancelOrderDelegate")
public class CancelOrderDelegate implements JavaDelegate {

    private final StockService stock;

    public CancelOrderDelegate(StockService stock) {
        this.stock = stock;
    }

    @Override
    public void execute(DelegateExecution execution) {
        stock.release((String) execution.getVariable("sku"), ((Number) execution.getVariable("quantity")).intValue());
    }
}
