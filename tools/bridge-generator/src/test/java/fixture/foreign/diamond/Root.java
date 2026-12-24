/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package fixture.foreign.diamond;

/** Reaches {@code name()} through {@link Named} first and through {@link Labelled}, which overrides it. */
public interface Root extends Named, Labelled {}
