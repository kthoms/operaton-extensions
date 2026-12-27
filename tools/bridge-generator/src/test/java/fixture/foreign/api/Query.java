/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package fixture.foreign.api;

import java.util.List;

/** Generic query with a self-bounded type parameter. */
public interface Query<T extends Query<?, U>, U> {
    T asc();

    List<U> list();

    long count();

    U singleResult();
}
