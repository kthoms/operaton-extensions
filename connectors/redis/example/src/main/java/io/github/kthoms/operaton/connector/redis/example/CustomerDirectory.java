/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis.example;

import java.util.concurrent.atomic.AtomicInteger;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.springframework.stereotype.Component;

/**
 * The slow system of record the cache protects: tells the tier of a customer. Stands in for a call to a CRM. The
 * process only calls it on a cache miss. Thread-safe.
 */
@Component("customerDirectory")
public class CustomerDirectory implements JavaDelegate {

    private final AtomicInteger lookups = new AtomicInteger();

    @Override
    public void execute(DelegateExecution execution) {
        lookups.incrementAndGet();
        String customer = execution.getVariable("customer").toString();
        execution.setVariable("customerTier", customer.startsWith("vip-") ? "gold" : "standard");
    }

    /** How often the directory was asked since the application started. */
    public int lookups() {
        return lookups.get();
    }
}
