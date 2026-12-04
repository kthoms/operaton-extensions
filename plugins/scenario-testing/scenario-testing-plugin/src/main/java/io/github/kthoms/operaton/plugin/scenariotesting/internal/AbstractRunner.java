/*
 * Copyright the camunda-platform-scenario authors (Martin Schimak, plexiti GmbH)
 * Licensed under the Apache License, Version 2.0
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-platform-scenario (Apache-2.0),
 * adapted to Operaton and reworked (no static mutable state, no reflection).
 */
package io.github.kthoms.operaton.plugin.scenariotesting.internal;

import io.github.kthoms.operaton.plugin.scenariotesting.run.Runner;
import java.util.List;

/**
 * @author Martin Schimak
 */
public abstract class AbstractRunner implements Runner {

    public abstract List<Executable> next();
}
