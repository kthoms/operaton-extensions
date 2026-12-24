/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package fixture.foreign.bad.overload;

/** Declares accept(OperatonThing); the inherited accept(CamundaThing) maps to the same Operaton signature. */
public interface InheritedClash extends ClashBase {
    void accept(OperatonThing thing);
}
