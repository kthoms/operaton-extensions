/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package fixture.foreign.api;

import java.util.List;

/** An abstract class: hand-written, so the generator writes its skeleton. */
public abstract class ProcessEngineConfiguration {
    public static final String DB_SCHEMA_UPDATE_TRUE = "true";
    public static final List<String> DEFAULT_NAMES = List.of("default");

    protected String processEngineName;

    protected ProcessEngineConfiguration() {}

    protected ProcessEngineConfiguration(String processEngineName) {
        this.processEngineName = processEngineName;
    }

    public String getProcessEngineName() {
        return processEngineName;
    }

    public ProcessEngineConfiguration setProcessEngineName(String processEngineName) {
        this.processEngineName = processEngineName;
        return this;
    }

    public abstract TaskService getTaskService();

    protected void init() {}

    public static ProcessEngineConfiguration createDefault() {
        throw new UnsupportedOperationException("fixture");
    }

    private void hidden() {}

    /** Names a type no closure edge reaches: omitted from the skeleton, recorded as OMITTED. */
    public fixture.foreign.api.impl.Internal internal() {
        return null;
    }

    /** A protected member names a package-private nested type: the skeleton must declare it too. */
    protected void apply(Mode mode) {}

    /** Package-private nested type. */
    enum Mode {
        STRICT,
        LENIENT
    }

    /** A protected nested interface: a facade in another package could not implement it. */
    protected interface Hook {
        void run();
    }

    /** A nested public type of a hand-written class. */
    public interface Listener {
        void configured(ProcessEngineConfiguration configuration);
    }
}
