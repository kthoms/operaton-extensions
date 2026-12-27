/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.core;

/**
 * Marks the constructor a hand-written foreign class offers its bridge facade: a foreign engine class (such as
 * {@code ProcessEngineConfigurationImpl}) whose own constructors throw {@link NotImplemented} gets one protected
 * constructor taking this marker, so the facade subclass can be built. The class's fields stay unset; the facade
 * overrides every member it backs and delegates to the Operaton object.
 */
public final class FacadeConstruction {

    /** The only instance. */
    public static final FacadeConstruction INSTANCE = new FacadeConstruction();

    private FacadeConstruction() {}
}
