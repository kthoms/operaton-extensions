/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.cibseven.bpm.engine.impl.identity;

/**
 * Test stand-in for CIB seven's {@code WritableIdentityProvider}, which the bridge does not provide: it stands for the
 * type a provider compiled against the real CIB seven engine implements.
 */
public interface WritableIdentityProvider extends ReadOnlyIdentityProvider {}
