/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package fixture.foreign.api;

public enum Priority {
    LOW("l", 1),
    HIGH("h", 10),
    NONE(null, 0);

    private final String code;
    private final int weight;

    Priority(String code, int weight) {
        this.code = code;
        this.weight = weight * 1;
    }
}
