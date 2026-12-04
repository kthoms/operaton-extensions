/*
 * Copyright the camunda-platform-scenario authors (Martin Schimak, plexiti GmbH)
 * Licensed under the Apache License, Version 2.0
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-platform-scenario (Apache-2.0),
 * adapted to Operaton and reworked (no static mutable state, no reflection).
 */
package io.github.kthoms.operaton.plugin.scenariotesting.internal;

import io.github.kthoms.operaton.plugin.scenariotesting.internal.delegate.AbstractProcessEngineServicesDelegate;
import io.github.kthoms.operaton.plugin.scenariotesting.internal.util.IdComparator;
import java.util.Date;

/**
 * @author Martin Schimak
 */
public abstract class AbstractExecutable<I> extends AbstractProcessEngineServicesDelegate
        implements Executable<AbstractExecutable> {

    protected static final IdComparator ID_COMPARATOR = new IdComparator();

    protected ProcessRunnerImpl runner;
    protected I delegate;

    protected AbstractExecutable(ProcessRunnerImpl runner) {
        super(runner.scenarioExecutor.processEngine);
        this.runner = runner;
    }

    public abstract String getExecutionId();

    protected abstract I getDelegate();

    protected abstract Date isExecutableAt();

    @Override
    public int compareTo(AbstractExecutable other) {
        assert other != null;
        int compared = isExecutableAt().compareTo(other.isExecutableAt());
        if (compared == 0) {
            if (this.getClass().equals(other.getClass())) {
                return 0;
            } else if (other instanceof JobExecutable) {
                return -1;
            } else {
                return other instanceof WaitstateExecutable ? -1 : 1;
            }
        } else {
            return compared;
        }
    }
}
