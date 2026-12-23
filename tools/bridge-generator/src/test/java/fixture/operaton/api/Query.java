/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package fixture.operaton.api;

import java.util.List;

public interface Query<T extends Query<?, U>, U> {
    T asc();

    List<U> list();

    long count();

    U singleResult();
}
