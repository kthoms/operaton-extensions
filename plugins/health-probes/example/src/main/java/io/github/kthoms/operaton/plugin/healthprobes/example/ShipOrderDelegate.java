/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.healthprobes.example;

import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Hands the order to the carrier (here: records the shipment in a process variable). */
@Component("shipOrderDelegate")
public class ShipOrderDelegate implements JavaDelegate {

    private static final Logger LOG = LoggerFactory.getLogger(ShipOrderDelegate.class);

    @Override
    public void execute(DelegateExecution execution) {
        String sku = (String) execution.getVariable("sku");
        execution.setVariable("shipped", true);
        LOG.info("Shipped order {} ({})", execution.getProcessBusinessKey(), sku);
    }
}
