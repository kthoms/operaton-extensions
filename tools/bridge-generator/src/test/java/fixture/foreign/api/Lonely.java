/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package fixture.foreign.api;

/** No Operaton counterpart: declared, but no facade. Its supertype {@code Marker} is not API: a full skeleton. */
public interface Lonely extends fixture.foreign.api.impl.Marker {
    void alone();
}
