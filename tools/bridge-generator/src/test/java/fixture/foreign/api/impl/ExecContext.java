/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package fixture.foreign.api.impl;

/** Referenced by the extensions; extends {@link CoreContext} with {@link ExecEntity}, which must stay within the bound. */
public class ExecContext extends CoreContext<ExecEntity> {
    public ExecContext(ExecEntity execution) {
        super(execution);
    }
}
