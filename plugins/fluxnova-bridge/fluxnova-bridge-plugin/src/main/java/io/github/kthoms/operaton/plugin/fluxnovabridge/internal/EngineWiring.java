/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.internal;

import java.util.Collections;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * What the bridge installed on one engine configuration: its swap listeners and which Fluxnova 7 plugins already ran
 * in which lifecycle phase. One per configuration, however many bridge plugin instances the engine lists, so the swap
 * runs once per element (a second pass would rebuild delegate expressions from the field-less objects of the first)
 * and a Fluxnova 7 plugin listed by two bridge instances runs once. Held weakly by configuration.
 */
public final class EngineWiring {

    /** The engine lifecycle phases a Fluxnova 7 plugin takes part in. */
    public enum Phase {
        PRE_INIT,
        POST_INIT,
        POST_PROCESS_ENGINE_BUILD
    }

    private static final Map<ProcessEngineConfigurationImpl, EngineWiring> BY_CONFIGURATION =
            Collections.synchronizedMap(new WeakHashMap<>());

    private final DelegateSwapParseListener parseListener;
    private final DelegateSwapTransformListener transformListener;
    private final Map<Phase, Set<Object>> ran = new EnumMap<>(Phase.class);

    private EngineWiring(ProcessEngineConfigurationImpl configuration) {
        this.parseListener = new DelegateSwapParseListener(configuration);
        this.transformListener = new DelegateSwapTransformListener(configuration);
        for (Phase phase : Phase.values()) {
            ran.put(phase, Collections.newSetFromMap(new IdentityHashMap<>()));
        }
    }

    /** The wiring of this configuration, created on first use; {@code created[0]} tells whether it was created now. */
    public static EngineWiring forConfiguration(ProcessEngineConfigurationImpl configuration, boolean[] created) {
        Objects.requireNonNull(configuration, "configuration");
        synchronized (BY_CONFIGURATION) {
            EngineWiring wiring = BY_CONFIGURATION.get(configuration);
            created[0] = wiring == null;
            if (wiring == null) {
                wiring = new EngineWiring(configuration);
                BY_CONFIGURATION.put(configuration, wiring);
            }
            return wiring;
        }
    }

    /** The wiring installed on this configuration at {@code preInit}; fails if the bridge never ran there. */
    public static EngineWiring installedOn(ProcessEngineConfigurationImpl configuration) {
        EngineWiring wiring = BY_CONFIGURATION.get(configuration);
        if (wiring == null) {
            throw new IllegalStateException("Fluxnova 7 bridge: preInit did not run on the configuration of engine "
                    + configuration.getProcessEngineName());
        }
        return wiring;
    }

    public DelegateSwapParseListener parseListener() {
        return parseListener;
    }

    public DelegateSwapTransformListener transformListener() {
        return transformListener;
    }

    /** Records that {@code plugin} runs {@code phase} now; {@code false} if it already did on this configuration. */
    public synchronized boolean firstRun(Phase phase, Object plugin) {
        return ran.get(phase).add(plugin);
    }
}
