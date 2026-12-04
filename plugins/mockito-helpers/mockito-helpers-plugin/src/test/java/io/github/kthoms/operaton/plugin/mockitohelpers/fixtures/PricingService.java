/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.mockitohelpers.fixtures;

/** A bean that processes call from an expression. */
public interface PricingService {
    int priceFor(String item);
}
