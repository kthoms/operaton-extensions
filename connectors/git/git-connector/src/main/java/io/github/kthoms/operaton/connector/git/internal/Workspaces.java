/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git.internal;

import io.github.kthoms.operaton.connector.git.GitConnectorException;
import io.github.kthoms.operaton.connector.git.GitLimitExceededException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The directory that holds the workspaces: one sub-directory per clone, named by an unguessable id
 * ({@code ws-} and 32 hex digits) that the process carries in a variable. A workspace holds the
 * working tree ({@code work/}), the name of the configured repository it belongs to ({@code
 * repository}) and the place hooks would be looked up ({@code no-hooks}, never created). Operations on
 * one workspace are serialised; a workspace nobody used for {@code maxAge} is removed when the next
 * one is created; at most {@code maxWorkspaces} exist. Thread-safe. Not API.
 */
public final class Workspaces implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(Workspaces.class);

    private static final Pattern ID = Pattern.compile("ws-[0-9a-f]{32}");
    /** A workspace that is being made; only a crash leaves one behind. */
    private static final String NEW_PREFIX = ".new-";

    private static final Pattern BUILDING = Pattern.compile("\\.new-ws-[0-9a-f]{32}");
    private static final String MARKER = "repository";

    /** One workspace of a configured repository. */
    public record Workspace(String id, Path dir, String repository) {

        /** The working tree. */
        public Path work() {
            return dir.resolve("work");
        }

        /** The directory the repository's {@code core.hooksPath} points to; it is never created, so no hook runs. */
        public Path noHooks() {
            return dir.resolve("no-hooks");
        }
    }

    private final Path root;
    private final boolean ownsRoot;
    private final int maxWorkspaces;
    private final Duration maxAge;
    /** The lock of one workspace id and the number of threads that hold or await it; the entry lives while that is above zero. */
    private static final class LockEntry {
        final ReentrantLock lock = new ReentrantLock();
        int users;
    }

    private final Map<String, LockEntry> locks = new HashMap<>();
    private boolean closed;
    /** Whether the workspace directory's file system has POSIX permissions: decided once at startup. */
    private final boolean posix;

    /**
     * Opens the workspace directory.
     *
     * @param root the directory, absolute, or {@code null} for a private temporary directory that is
     *     removed on {@link #close()}
     * @param maxWorkspaces at most this many workspaces exist at the same time
     * @param maxAge a workspace not used for this long is removed when a new one is created
     */
    public Workspaces(Path root, int maxWorkspaces, Duration maxAge) {
        this.maxWorkspaces = maxWorkspaces;
        this.maxAge = maxAge;
        try {
            if (root == null) {
                this.root = Files.createTempDirectory("operaton-git-").toRealPath();
                this.ownsRoot = true;
            } else {
                if (!root.isAbsolute()) {
                    throw new IllegalArgumentException("workspace-directory must be an absolute path");
                }
                Files.createDirectories(root);
                this.root = root.toRealPath();
                this.ownsRoot = false;
            }
        } catch (IOException e) {
            throw new IllegalArgumentException(
                    "workspace-directory cannot be created or used ("
                            + e.getClass().getSimpleName() + ")",
                    e);
        }
        this.posix = this.root.getFileSystem().supportedFileAttributeViews().contains("posix");
        if (!posix) {
            LOG.warn("the file system of the workspace directory has no POSIX permissions: the workspaces cannot be"
                    + " restricted to the engine's user, so put workspace-directory where only that user can"
                    + " read it");
        } else {
            try {
                restrict(this.root);
            } catch (IOException e) {
                throw new IllegalArgumentException(
                        "workspace-directory cannot be restricted to the engine's user ("
                                + e.getClass().getSimpleName() + ")",
                        e);
            }
        }
        sweep();
    }

    /** The real path of the workspace directory. */
    public Path root() {
        return root;
    }

    /** Creates a workspace for {@code repository}, after removing the expired ones. */
    public synchronized Workspace create(String repository) {
        requireOpen();
        sweep();
        if (count() >= maxWorkspaces) {
            throw new GitLimitExceededException("workspace limit reached: " + maxWorkspaces
                    + " workspaces exist (property max-workspaces); run git-cleanup for finished ones or wait for"
                    + " workspace-max-age");
        }
        String id = "ws-" + UUID.randomUUID().toString().replace("-", "");
        Path dir = root.resolve(id);
        // built under a name the workspace id pattern does not match and moved into place in one step, so that a
        // directory with an id is never seen half made (a sweep would take it for a partly removed one)
        Path building = root.resolve(NEW_PREFIX + id);
        try {
            Files.createDirectory(building);
            if (posix) {
                restrict(building);
            }
            Files.writeString(building.resolve(MARKER), repository, StandardCharsets.UTF_8);
            Files.createDirectory(building.resolve("work"));
            Files.move(building, dir, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            deleteQuietly(building);
            throw new GitConnectorException(
                    "the workspace could not be created (" + e.getClass().getSimpleName() + ")", SanitisedCause.of(e));
        }
        return new Workspace(id, dir, repository);
    }

    /**
     * Finds an existing workspace and marks it as used.
     *
     * @throws GitConnectorException when {@code id} is not a workspace id or the workspace is gone
     */
    public Workspace open(String id) {
        requireOpen();
        if (id == null || !ID.matcher(id).matches()) {
            throw new GitConnectorException(
                    "parameter 'workspace' is not a workspace id as returned by git-clone (ws- and 32 hex digits)");
        }
        Path dir = root.resolve(id);
        Path marker = dir.resolve(MARKER);
        try {
            String repository = Files.readString(marker, StandardCharsets.UTF_8);
            Files.setLastModifiedTime(marker, FileTime.from(Instant.now()));
            return new Workspace(id, dir, repository);
        } catch (java.nio.file.NoSuchFileException e) {
            throw new GitConnectorException(
                    "the workspace does not exist: it was cleaned up, expired (property"
                            + " workspace-max-age), or belongs to another engine node or restart; run git-clone again",
                    SanitisedCause.of(e));
        } catch (IOException e) {
            throw new GitConnectorException(
                    "the workspace cannot be read (" + e.getClass().getSimpleName() + ")", SanitisedCause.of(e));
        }
    }

    /**
     * Finds a workspace like {@link #open(String)}, but answers an empty result for a workspace that does not
     * exist (a cleanup of something already cleaned up is not an error).
     *
     * @throws GitConnectorException when {@code id} is not a workspace id
     */
    public Optional<Workspace> openIfExists(String id) {
        if (id == null || !ID.matcher(id).matches()) {
            throw new GitConnectorException(
                    "parameter 'workspace' is not a workspace id as returned by git-clone (ws- and 32 hex digits)");
        }
        Path dir = root.resolve(id);
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
            return Optional.empty();
        }
        if (!Files.exists(dir.resolve(MARKER), LinkOption.NOFOLLOW_LINKS)) {
            // a removal that was interrupted: the marker is removed last, so what is left can be removed again
            return Optional.of(new Workspace(id, dir, ""));
        }
        return Optional.of(open(id));
    }

    /**
     * Runs {@code action} while holding the workspace's lock. There is one lock per id, kept while any thread
     * holds or awaits it, so two threads never hold "the" lock of one workspace. A caller that has opened the
     * workspace before the lock must open it again inside {@code action}: another operation (a cleanup) may
     * have removed it while this one waited.
     *
     * @param timeout how long to wait for another operation on the same workspace
     */
    public <T> T locked(Workspace workspace, Duration timeout, Supplier<T> action) {
        LockEntry entry = acquire(workspace.id());
        try {
            try {
                if (!entry.lock.tryLock(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                    throw new GitLimitExceededException("another operation on this workspace did not finish within "
                            + timeout + " (property operation-timeout)");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new GitConnectorException("interrupted while waiting for the workspace", SanitisedCause.of(e));
            }
            try {
                return action.get();
            } finally {
                entry.lock.unlock();
            }
        } finally {
            release(workspace.id());
        }
    }

    private LockEntry acquire(String id) {
        synchronized (locks) {
            LockEntry entry = locks.computeIfAbsent(id, key -> new LockEntry());
            entry.users++;
            return entry;
        }
    }

    private void release(String id) {
        synchronized (locks) {
            LockEntry entry = locks.get(id);
            if (entry != null && --entry.users == 0) {
                locks.remove(id);
            }
        }
    }

    /** The number of workspace ids with a lock entry, for tests: zero when nothing holds or awaits a lock. */
    int lockEntries() {
        synchronized (locks) {
            return locks.size();
        }
    }

    /** Removes a workspace; {@code false} when it does not exist. */
    public boolean delete(Workspace workspace) {
        boolean existed = Files.exists(workspace.dir(), LinkOption.NOFOLLOW_LINKS);
        deleteTree(workspace.dir());
        return existed;
    }

    /**
     * Removes the expired workspaces that no operation is using. A workspace that is in use is skipped; one that
     * cannot be removed fails the call after the others were tried, so a workspace directory that cannot be
     * cleaned is not silently filled up.
     *
     * @throws GitConnectorException when the directory cannot be listed or an expired workspace cannot be removed
     */
    public synchronized void sweep() {
        Instant limit = Instant.now().minus(maxAge);
        List<GitConnectorException> failures = new ArrayList<>();
        try (Stream<Path> children = Files.list(root)) {
            children.filter(path -> ID.matcher(path.getFileName().toString()).matches()
                            || BUILDING.matcher(path.getFileName().toString()).matches())
                    .forEach(path -> {
                        try {
                            sweepOne(path, limit);
                        } catch (GitConnectorException e) {
                            failures.add(e);
                        }
                    });
        } catch (IOException e) {
            throw new GitConnectorException(
                    "the workspace directory cannot be listed for the cleanup ("
                            + e.getClass().getSimpleName() + ")",
                    SanitisedCause.of(e));
        }
        if (!failures.isEmpty()) {
            throw failures.get(0);
        }
    }

    private void sweepOne(Path dir, Instant limit) {
        String id = dir.getFileName().toString();
        if (BUILDING.matcher(id).matches()) {
            sweepBuilding(dir, id, limit);
            return;
        }
        LockEntry entry = acquire(id);
        if (!entry.lock.tryLock()) {
            release(id);
            return;
        }
        try {
            Path marker = dir.resolve(MARKER);
            // a directory without marker is a partly removed workspace (create and sweep are synchronized, and the
            // marker is removed last): it is expired whatever its age
            boolean expired = !Files.exists(marker, LinkOption.NOFOLLOW_LINKS)
                    || Files.getLastModifiedTime(marker).toInstant().isBefore(limit);
            if (expired) {
                try {
                    deleteTree(dir);
                } catch (GitConnectorException e) {
                    throw new GitConnectorException(
                            "the expired workspace " + id + " (property workspace-max-age) could not be removed",
                            e.getCause());
                }
                LOG.info("removed the expired workspace {}", id);
            }
        } catch (NoSuchFileException e) {
            // removed by another thread between the listing and the check: nothing left to sweep
            LOG.debug("the workspace {} was removed while it was swept", id);
        } catch (IOException e) {
            throw new GitConnectorException(
                    "the age of the workspace " + id + " (property workspace-max-age) could not be checked ("
                            + e.getClass().getSimpleName() + ")",
                    SanitisedCause.of(e));
        } finally {
            entry.lock.unlock();
            release(id);
        }
    }

    /** A {@code .new-*} directory is a crash leftover (creation and sweep are synchronized): removed by its age. */
    private void sweepBuilding(Path dir, String id, Instant limit) {
        try {
            if (Files.getLastModifiedTime(dir).toInstant().isBefore(limit)) {
                deleteTree(dir);
                LOG.info("removed the unfinished workspace {}", id);
            }
        } catch (NoSuchFileException e) {
            LOG.debug("the unfinished workspace {} was removed while it was swept", id);
        } catch (IOException e) {
            throw new GitConnectorException(
                    "the unfinished workspace " + id + " (property workspace-max-age) could not be checked ("
                            + e.getClass().getSimpleName() + ")",
                    SanitisedCause.of(e));
        }
    }

    private long count() {
        try (Stream<Path> children = Files.list(root)) {
            return children.filter(
                            path -> ID.matcher(path.getFileName().toString()).matches())
                    .count();
        } catch (IOException e) {
            throw new GitConnectorException(
                    "the workspace directory cannot be listed (" + e.getClass().getSimpleName() + ")",
                    SanitisedCause.of(e));
        }
    }

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        if (ownsRoot) {
            deleteTree(root);
        }
    }

    private void requireOpen() {
        if (closed) {
            throw new GitConnectorException("the Git connector was closed");
        }
    }

    /** Deletes a tree without following symbolic links; failures are logged, the next sweep retries. */
    static void deleteTree(Path dir) {
        if (!Files.exists(dir, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try {
            Path marker = dir.resolve(MARKER);
            Files.walkFileTree(dir, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    // the marker goes last: a directory that is left behind without it is known to be partly removed
                    if (!file.equals(marker)) {
                        Files.deleteIfExists(file);
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc) throws IOException {
                    // another thread removed it first: that is the end state wanted
                    if (exc instanceof NoSuchFileException) {
                        return FileVisitResult.CONTINUE;
                    }
                    throw exc;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path directory, IOException exc) throws IOException {
                    if (exc != null && !(exc instanceof NoSuchFileException)) {
                        throw exc;
                    }
                    if (directory.equals(dir)) {
                        Files.deleteIfExists(marker);
                    }
                    Files.deleteIfExists(directory);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            throw new GitConnectorException(
                    "a workspace could not be removed (" + e.getClass().getSimpleName() + ")", SanitisedCause.of(e));
        }
    }

    private static void deleteQuietly(Path dir) {
        try {
            deleteTree(dir);
        } catch (GitConnectorException e) {
            LOG.warn("a partly created workspace could not be removed: {}", e.getMessage());
        }
    }

    private static void restrict(Path dir) throws IOException {
        Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwx------"));
    }
}
