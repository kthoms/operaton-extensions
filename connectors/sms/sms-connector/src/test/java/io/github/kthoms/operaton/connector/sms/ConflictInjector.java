/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms;

import java.util.concurrent.atomic.AtomicInteger;
import org.operaton.bpm.engine.OptimisticLockingException;
import org.operaton.bpm.engine.impl.cmd.CorrelateMessageCmd;
import org.operaton.bpm.engine.impl.interceptor.Command;
import org.operaton.bpm.engine.impl.interceptor.CommandInterceptor;

/**
 * A command interceptor of the test engine (see {@code operaton.cfg.xml}) that lets the next message correlations fail
 * with a concurrent update, as another callback or a job would, before they run. The real engine does the rest.
 */
public class ConflictInjector extends CommandInterceptor {

    private static final AtomicInteger REMAINING = new AtomicInteger();

    /** The next {@code count} message correlations fail with an {@link OptimisticLockingException}. */
    static void conflicts(int count) {
        REMAINING.set(count);
    }

    @Override
    public <T> T execute(Command<T> command) {
        if (command instanceof CorrelateMessageCmd && REMAINING.getAndDecrement() > 0) {
            throw new OptimisticLockingException("simulated concurrent update");
        }
        return next.execute(command);
    }
}
