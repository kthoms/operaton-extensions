/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.scenariotesting.example;

import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.springframework.stereotype.Component;

/** Service task "Reserve stock": sets {@code stockReserved} from the article and quantity of the order. */
@Component("reserveStockDelegate")
public class ReserveStockDelegate implements JavaDelegate {

    private final StockService stock;

    public ReserveStockDelegate(StockService stock) {
        this.stock = stock;
    }

    @Override
    public void execute(DelegateExecution execution) {
        String sku = (String) execution.getVariable("sku");
        Number quantity = (Number) execution.getVariable("quantity");
        if (sku == null || quantity == null) {
            throw new IllegalStateException("order needs the variables 'sku' and 'quantity'");
        }
        execution.setVariable("stockReserved", stock.reserve(sku, quantity.intValue()));
    }
}
