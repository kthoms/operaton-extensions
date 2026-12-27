/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j;

import java.io.Serializable;
import java.util.concurrent.atomic.AtomicInteger;

/** A process variable whose method has a side effect, to show that an expression is not evaluated unchecked. */
public class Marker implements Serializable {

    private static final long serialVersionUID = 1L;
    static final AtomicInteger TOUCHED = new AtomicInteger();

    public String touch() {
        TOUCHED.incrementAndGet();
        return "MATCH (n) RETURN n";
    }
}
