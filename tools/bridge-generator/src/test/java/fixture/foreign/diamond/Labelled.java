/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package fixture.foreign.diamond;

public interface Labelled extends Named {
    @Override
    default String name() {
        return "label";
    }
}
