/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.auditexport;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.operaton.bpm.engine.impl.context.Context;

/** A sink that records batches, can fail a number of sends, and notes on which thread and inside which command it ran. */
final class RecordingSink implements AuditSink {

    final List<List<AuditEvent>> batches = new CopyOnWriteArrayList<>();
    final List<String> threads = new CopyOnWriteArrayList<>();
    final List<Boolean> insideCommand = new CopyOnWriteArrayList<>();
    final AtomicInteger sendAttempts = new AtomicInteger();
    private final AtomicInteger failuresLeft = new AtomicInteger();
    volatile boolean closed;

    void failNext(int count) {
        failuresLeft.set(count);
    }

    @Override
    public String describe() {
        return "recording";
    }

    @Override
    public void send(List<AuditEvent> batch) {
        sendAttempts.incrementAndGet();
        threads.add(Thread.currentThread().getName());
        insideCommand.add(insideCommand());
        if (failuresLeft.getAndUpdate(n -> n > 0 ? n - 1 : 0) > 0) {
            throw new AuditExportException("the recording sink was told to fail");
        }
        batches.add(List.copyOf(batch));
    }

    /**
     * {@code Context.getCommandContext()} returns null (2.0, 2.1) or throws (2.2) when no command runs on this thread;
     * both mean "outside a command".
     */
    private static boolean insideCommand() {
        try {
            return Context.getCommandContext() != null;
        } catch (IllegalStateException e) {
            return false;
        }
    }

    List<AuditEvent> events() {
        List<AuditEvent> all = new ArrayList<>();
        batches.forEach(all::addAll);
        return all;
    }

    List<String> ids() {
        return events().stream().map(AuditEvent::id).toList();
    }

    @Override
    public void close() {
        closed = true;
    }
}
