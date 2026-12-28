/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.camunda.bpm.engine.impl.identity;

/**
 * Test stand-in for Camunda 7's {@code WritableIdentityProvider}, which the bridge does not provide: it stands for the
 * type a provider compiled against the real Camunda 7 engine implements.
 */
public interface WritableIdentityProvider extends ReadOnlyIdentityProvider {}
