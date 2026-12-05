/*
 * Copyright the camunda-platform-scenario authors (Martin Schimak, plexiti GmbH)
 * Licensed under the Apache License, Version 2.0
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-platform-scenario (Apache-2.0),
 * adapted to Operaton and reworked (no static mutable state, no reflection).
 */
package io.github.kthoms.operaton.plugin.scenariotesting.internal.waitstate;

import io.github.kthoms.operaton.plugin.scenariotesting.ProcessScenario;
import io.github.kthoms.operaton.plugin.scenariotesting.act.Action;
import io.github.kthoms.operaton.plugin.scenariotesting.internal.ProcessRunnerImpl;
import io.github.kthoms.operaton.plugin.scenariotesting.internal.WaitstateExecutable;
import java.util.Date;
import org.operaton.bpm.engine.history.HistoricActivityInstance;

/**
 * @author Martin Schimak
 */
public class IgnoredExecutable extends WaitstateExecutable<Object> {

    public IgnoredExecutable(ProcessRunnerImpl runner, HistoricActivityInstance instance) {
        super(runner, instance);
    }

    @Override
    @SuppressWarnings("unchecked")
    public void execute() {
        runner.setExecuted(this);
    }

    @Override
    protected Action<IgnoredExecutable> action(ProcessScenario scenario) {
        return null;
    }

    @Override
    protected Object getDelegate() {
        return null;
    }

    @Override
    public Date isExecutableAt() {
        return new Date(Long.MAX_VALUE);
    }
}
