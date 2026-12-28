/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package fixture.foreign.bad.overload;

/** Both overloads map to handle(fixture.operaton.bad.overload.OperatonThing). */
public interface Clash {
    void handle(CamundaThing thing);

    void handle(OperatonThing thing);
}
