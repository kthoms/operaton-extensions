/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package reference;

import java.util.ArrayList;
import java.util.List;

/** What the reference extension observed, in order; tests clear it before each run. */
public final class Recorder {

    private static final List<String> EVENTS = new ArrayList<>();
    private static final List<Object> OBJECTS = new ArrayList<>();

    private Recorder() {}

    public static synchronized void record(String event) {
        EVENTS.add(event);
    }

    public static synchronized void recordObject(Object object) {
        OBJECTS.add(object);
    }

    public static synchronized List<String> events() {
        return List.copyOf(EVENTS);
    }

    public static synchronized List<Object> objects() {
        return List.copyOf(OBJECTS);
    }

    public static synchronized void clear() {
        EVENTS.clear();
        OBJECTS.clear();
    }
}
