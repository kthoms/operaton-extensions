// spotless:off
// Ported from https://github.com/finos/fluxnova-bpm-platform (Apache-2.0), tag v3.1.1, API signatures only.
// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Copyright FINOS and Fluxnova contributors, derived from Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.
// spotless:on
package org.finos.fluxnova.bpm.engine.test.mock;

import java.util.Map;

/**
 * The registry of mock objects a process refers to by name ({@code ${name}}), as Fluxnova 7's test API declares it. It
 * is Operaton's registry: the engine's mock-aware expression manager resolves names from it, so an object registered
 * here (a Fluxnova 7 delegate mock, say) is what the expressions of a process on an Operaton engine find. Like the
 * original it is per thread.
 */
public class Mocks {

    public Mocks() {
        super();
    }

    /** The mocks of the current thread, by name; changes to the map are changes to the registry. */
    public static Map<String, Object> getMocks() {
        return org.operaton.bpm.engine.impl.mock.Mocks.getMocks();
    }

    public static void register(String key, Object value) {
        org.operaton.bpm.engine.impl.mock.Mocks.register(key, value);
    }

    public static Object get(Object key) {
        return org.operaton.bpm.engine.impl.mock.Mocks.get(key);
    }

    /** Removes every mock of the current thread. */
    public static void reset() {
        org.operaton.bpm.engine.impl.mock.Mocks.reset();
    }
}
