/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git.internal;

import io.github.kthoms.operaton.connector.git.GitLimitExceededException;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import org.eclipse.jgit.lib.ProgressMonitor;

/**
 * A progress monitor that cancels a fetch or push when it runs longer than its deadline or when the
 * workspace grows beyond {@code max-clone-bytes}: JGit has no size limit of its own, but it asks the
 * monitor whether to continue before every object. The size is measured at most every 200
 * milliseconds, and at most about a tenth of the time (a workspace with many files is measured less often).
 * The check runs between objects, so one object that is larger than the rest of the allowance is written in
 * full before the bound is seen: {@code max-clone-bytes} can be exceeded by the size of one object, and the
 * operation timeout bounds it further. Not API; one instance per call, used by one thread.
 */
public final class BoundedProgress implements ProgressMonitor {

    private static final long CHECK_INTERVAL_NANOS = Duration.ofMillis(200).toNanos();

    private final Path directory;
    private final long maxBytes;
    private final Duration operationTimeout;
    private final long deadline;
    private long lastCheck;
    private long interval = CHECK_INTERVAL_NANOS;
    private GitLimitExceededException violation;

    /**
     * Creates a monitor.
     *
     * @param directory the workspace directory whose size is bounded, or {@code null} for no size bound
     * @param maxBytes the size bound
     * @param operationTimeout the deadline, counted from now
     */
    public BoundedProgress(Path directory, long maxBytes, Duration operationTimeout) {
        this(directory, maxBytes, operationTimeout, System.nanoTime());
    }

    /**
     * Creates a monitor whose deadline is counted from {@code startNanos}, so that time already spent (waiting for
     * the workspace's lock, an earlier step of the same call) is part of the same operation timeout.
     *
     * @param startNanos a {@link System#nanoTime()} reading taken when the call started
     */
    public BoundedProgress(Path directory, long maxBytes, Duration operationTimeout, long startNanos) {
        this.directory = directory;
        this.maxBytes = maxBytes;
        this.operationTimeout = operationTimeout;
        this.deadline = startNanos + operationTimeout.toNanos();
        this.lastCheck = System.nanoTime();
    }

    /** The time left until the deadline; zero or negative when it has passed. */
    public Duration remaining() {
        return Duration.ofNanos(deadline - System.nanoTime());
    }

    /** The bound that cancelled the operation, or {@code null} when none did. */
    public GitLimitExceededException violation() {
        return violation;
    }

    @Override
    public void start(int totalTasks) {
        // nothing to prepare: the bounds are checked in isCancelled
    }

    @Override
    public void beginTask(String title, int totalWork) {
        // the task titles are the remote's progress text and are not used
    }

    @Override
    public void update(int completed) {
        // the amount of work is not used; the size is measured on the disk
    }

    @Override
    public void endTask() {
        // nothing to release
    }

    @Override
    public boolean isCancelled() {
        if (violation != null) {
            return true;
        }
        long now = System.nanoTime();
        if (now - deadline > 0) {
            violation = new GitLimitExceededException(
                    "the operation exceeded its deadline of " + operationTimeout + " (property operation-timeout)");
            return true;
        }
        if (directory != null && now - lastCheck > interval) {
            lastCheck = now;
            try {
                long total = size(directory);
                // the walk costs time in proportion to the number of files: wait ten times as long as it took, so
                // that the measurement never takes more than about a tenth of the operation
                interval = Math.max(CHECK_INTERVAL_NANOS, 10 * (System.nanoTime() - now));
                if (total > maxBytes) {
                    violation = new GitLimitExceededException(
                            "the repository data exceeded " + maxBytes + " bytes (property max-clone-bytes)");
                    return true;
                }
            } catch (IOException e) {
                violation = new GitLimitExceededException(
                        "the size of the workspace cannot be measured ("
                                + e.getClass().getSimpleName() + "), so max-clone-bytes cannot be enforced",
                        SanitisedCause.of(e));
                return true;
            }
        }
        return false;
    }

    @Override
    public void showDuration(boolean enabled) {
        // durations are not reported
    }

    /**
     * The sum of the sizes of the regular files below {@code directory}; links are not followed, a
     * file that vanishes during the walk is not counted.
     */
    public static long size(Path directory) throws IOException {
        long[] total = {0};
        Files.walkFileTree(directory, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                if (attrs.isRegularFile()) {
                    total[0] += attrs.size();
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException exc) {
                return FileVisitResult.CONTINUE;
            }
        });
        return total[0];
    }
}
