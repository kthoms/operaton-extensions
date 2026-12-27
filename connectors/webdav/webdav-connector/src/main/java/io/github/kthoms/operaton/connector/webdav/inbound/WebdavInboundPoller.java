/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav.inbound;

import io.github.kthoms.operaton.connector.webdav.WebdavConnectorException;
import io.github.kthoms.operaton.connector.webdav.WebdavResults.Entry;
import io.github.kthoms.operaton.connector.webdav.WebdavResults.EntryType;
import io.github.kthoms.operaton.connector.webdav.WebdavResults.GetResult;
import io.github.kthoms.operaton.connector.webdav.WebdavResults.ListResult;
import io.github.kthoms.operaton.connector.webdav.WebdavServer;
import io.github.kthoms.operaton.connector.webdav.WebdavServerRegistry;
import io.github.kthoms.operaton.connector.webdav.WebdavSession;
import io.github.kthoms.operaton.connector.webdav.WebdavSession.ListOptions;
import io.github.kthoms.operaton.connector.webdav.internal.LongText;
import io.github.kthoms.operaton.connector.webdav.internal.NameFilters;
import io.github.kthoms.operaton.connector.webdav.internal.WebdavPaths;
import java.net.URLConnection;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.variable.Variables;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Watches a WebDAV collection and, for each new matching file, starts a process instance or
 * correlates a message, according to the {@link WebdavInboundSettings}.
 *
 * <p><b>Delivery is at-least-once.</b> A file is moved, deleted or marked only after the engine
 * call returned, so a crash between the two leads to a second process for the same file after the
 * restart. While the poller runs it remembers files whose engine call succeeded and retries only
 * their completion, never the engine call. Use the variables {@code <prefix>Path}, {@code
 * <prefix>Size}, {@code <prefix>ModifiedTime} and {@code <prefix>ETag} (or the business key) to
 * detect a duplicate.
 *
 * <p><b>Half-written files</b> are not picked up: a file must have the same size, modification
 * time and entity tag in {@link WebdavInboundSettings#stablePolls() stablePolls} consecutive polls,
 * is checked once more right before it is read, and temporary upload names ({@link
 * WebdavInboundSettings#ignoreSuffixes()}) are ignored. A writer that pauses for longer than the
 * poll interval defeats the check; have such writers upload under a temporary name and rename.
 *
 * <p><b>Failures</b>: a file whose engine call or download fails stays where it is and is retried on
 * the next poll. After {@link WebdavInboundSettings#maxAttempts() maxAttempts} failures it is
 * quarantined (moved to {@code failedDirectory} or renamed with {@code failedSuffix}) and logged at
 * ERROR. An unreachable server fails the poll, which is logged at ERROR; polling continues.
 *
 * <p><b>Several nodes</b> must not poll the same collection: there is no claim protocol, so each
 * node would start its own process for the file (the business key and the variables allow the
 * process to detect that). Run the poller on one node.
 *
 * <p>Thread-safe: {@link #pollOnce()} calls are serialized. {@link #start()} runs it periodically on
 * one daemon thread; {@link #close()} stops it. The server is not owned and not closed.
 */
public final class WebdavInboundPoller implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(WebdavInboundPoller.class);

    private final WebdavServerRegistry registry;
    private final WebdavServer server;
    private final WebdavInboundSettings settings;
    private final RuntimeService runtimeService;
    private final Predicate<Entry> nameFilter;
    private final ReentrantLock pollLock = new ReentrantLock();
    private final AtomicBoolean started = new AtomicBoolean(false);
    private final AtomicLong processed = new AtomicLong();
    private final AtomicLong failed = new AtomicLong();

    // state of the stability check and of the failure handling; guarded by pollLock
    private final Map<String, Observation> observed = new HashMap<>();
    private final Map<String, Integer> attempts = new HashMap<>();
    /** Consecutive transient failures (timeout, 5xx) of the download of a file whose listing and stat worked. */
    private final Map<String, Integer> transientFailures = new HashMap<>();
    /**
     * The file of this poll whose transient failure is not yet blamed on it: its count is raised, but only a later
     * file that is answered properly clears the server. Guarded by pollLock; null between polls.
     */
    private Entry unresolvedTransient;
    /** Whether any download was answered in this poll; the only evidence that confirms a held failure. */
    private boolean downloadAnswered;
    /** Polls in a row in which a file failed transiently with no download answered anywhere; never quarantines. */
    private final Map<String, Integer> unconfirmedFailures = new HashMap<>();

    private WebdavConnectorException unresolvedCause;

    private final Map<String, Entry> pending = new HashMap<>();
    private final Set<String> waitingReported = new HashSet<>();
    /** Files no process instance waits for, by path, with the signature they had; guarded by pollLock. */
    private final Map<String, String> parked = new HashMap<>();

    private ScheduledExecutorService executor;

    /** What the last polls saw of a file. */
    private record Observation(String signature, int polls) {}

    /**
     * @param registry the registry of the engine; its {@code string-variable-limit} and engine
     *     configuration are used for the variables
     * @param serverName the server to watch, or {@code null} for the default server
     */
    public WebdavInboundPoller(
            WebdavServerRegistry registry,
            String serverName,
            WebdavInboundSettings settings,
            RuntimeService runtimeService) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.server = registry.server(serverName);
        this.settings = Objects.requireNonNull(settings, "settings");
        this.runtimeService = Objects.requireNonNull(runtimeService, "runtimeService");
        int serverDepth = server.config().getMaxListDepth();
        if (settings.depth() > serverDepth) {
            throw new WebdavConnectorException("Invalid inbound WebDAV settings '" + settings.name()
                    + "': 'depth' must be at most max-list-depth (" + serverDepth + ") of server '" + server.name()
                    + "'");
        }
        this.nameFilter = NameFilters.of(settings.glob(), settings.regex());
    }

    /** Starts polling every {@link WebdavInboundSettings#pollInterval()}, the first poll immediately. */
    public synchronized void start() {
        if (started.get()) {
            return;
        }
        started.set(true);
        executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "operaton-webdav-inbound-" + settings.name());
            thread.setDaemon(true);
            return thread;
        });
        executor.scheduleWithFixedDelay(
                this::pollScheduled, 0, settings.pollInterval().toMillis(), TimeUnit.MILLISECONDS);
        LOG.info(
                "WebDAV inbound poller '{}' started: server '{}', directory '{}', every {}",
                settings.name(),
                server.name(),
                settings.directory(),
                settings.pollInterval());
    }

    public boolean isRunning() {
        return started.get();
    }

    /** Number of files routed successfully and completed since creation. */
    public long processedCount() {
        return processed.get();
    }

    /** Number of failed handling attempts (download, engine call or completion) since creation. */
    public long failedCount() {
        return failed.get();
    }

    /** Stops polling; waits for a running poll to finish. */
    @Override
    public synchronized void close() {
        if (!started.compareAndSet(true, false)) {
            return;
        }
        executor.shutdown();
        try {
            if (!executor.awaitTermination(30, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
        LOG.info("WebDAV inbound poller '{}' stopped", settings.name());
    }

    private void pollScheduled() {
        try {
            pollOnce();
        } catch (Throwable e) {
            // The schedule must survive a server outage and a bad file (a StackOverflowError from a pathological
            // regex is one): a task of a scheduled executor that throws is never run again, and the stop would be
            // silent. The failure is reported at ERROR; only the errors of the JVM itself are rethrown.
            LOG.error(
                    "WebDAV inbound poll '{}' of '{}' on server '{}' failed: {}",
                    settings.name(),
                    settings.directory(),
                    server.name(),
                    e.getMessage(),
                    e);
            if (e instanceof VirtualMachineError && !(e instanceof StackOverflowError)) {
                throw (VirtualMachineError) e;
            }
        }
    }

    /**
     * Polls once: lists the directory, applies the stability check and handles the stable files.
     *
     * @return the number of files routed and completed successfully
     * @throws WebdavConnectorException if the server cannot be reached or the directory cannot be read
     */
    public int pollOnce() {
        pollLock.lock();
        try {
            return poll();
        } finally {
            pollLock.unlock();
        }
    }

    private int poll() {
        int routed = completePending();
        // the candidate test belongs into the listing filter: the server's max-list-entries counts what passes it,
        // so marked or processed files cannot crowd new files out of the listing
        Predicate<Entry> names = nameFilter.and(this::isCandidate);
        Predicate<Entry> descend = entry -> !isBelowOrSame(entry.path(), settings.processedDirectory())
                && !isBelowOrSame(entry.path(), settings.failedDirectory());
        ListResult listing = server.open()
                .list(
                        settings.directory(),
                        new ListOptions(
                                names, descend, settings.depth(), EnumSet.of(EntryType.FILE), Integer.MAX_VALUE));
        if (listing.truncated()) {
            LOG.warn(
                    "WebDAV inbound '{}': {} has more entries than max-list-entries of server '{}'; the rest is seen "
                            + "once the earlier files are handled",
                    settings.name(),
                    settings.directory(),
                    server.name());
        }
        if (listing.skipped() > 0) {
            LOG.warn(
                    "WebDAV inbound '{}': {} entries of {} were left out because their names have control characters, "
                            + "backslashes or an encoded slash; rename them on the server",
                    settings.name(),
                    listing.skipped(),
                    settings.directory());
        }
        Set<String> present = new HashSet<>();
        List<Entry> candidates = new ArrayList<>();
        for (Entry entry : listing.entries()) {
            if (pending.containsKey(entry.path())) {
                // the engine call for this file succeeded already; only its completion is retried (completePending)
                continue;
            }
            candidates.add(entry);
            present.add(entry.path());
            observe(entry);
        }
        observed.keySet().retainAll(present);
        attempts.keySet().retainAll(present);
        transientFailures.keySet().retainAll(present);
        unconfirmedFailures.keySet().retainAll(present);
        waitingReported.retainAll(present);
        parked.keySet().retainAll(present);

        List<Entry> stable = candidates.stream()
                .filter(entry -> observed.get(entry.path()).polls() >= settings.stablePolls())
                .sorted(Comparator.comparing(
                                (Entry entry) -> entry.modifiedTime() == null ? Instant.EPOCH : entry.modifiedTime())
                        .thenComparing(Entry::path))
                .toList();
        // Files that no process instance waits for are parked: they cost one query per poll (no request to the
        // server, no download) and do not use up the batch, so newer files are not starved behind them.
        List<Entry> ready = new ArrayList<>();
        for (Entry entry : stable) {
            String parkedAs = parked.get(entry.path());
            if (parkedAs != null && parkedAs.equals(signature(entry)) && stillWaitingFor(entry)) {
                continue;
            }
            parked.remove(entry.path());
            ready.add(entry);
        }
        unresolvedTransient = null;
        unresolvedCause = null;
        downloadAnswered = false;
        try {
            routed += handleBatch(ready.stream().limit(settings.batchSize()).toList());
            if (unresolvedTransient != null) {
                if (downloadAnswered) {
                    // a download was answered earlier in this poll: the server serves files, the failure is the file's
                    resolveTransient();
                } else {
                    // no download was answered in this poll (a lone file, the first failing file with nothing after
                    // it): there is no evidence that the file is at fault, so the failure is taken back and nothing is
                    // quarantined
                    reportUnconfirmed();
                }
            }
        } finally {
            // an aborted poll leaves no raised count behind
            undoUnresolvedTransient();
        }
        return routed;
    }

    private int handleBatch(List<Entry> batch) {
        int routed = 0;
        for (Entry entry : batch) {
            Entry before = unresolvedTransient;
            try {
                if (handle(entry)) {
                    routed++;
                }
                if (before != null && unresolvedTransient == before && downloadAnswered) {
                    // a download was answered after the failure: the server is up, the earlier failure is the file's
                    resolveTransient();
                }
            } catch (ServerTrouble trouble) {
                undoUnresolvedTransient();
                LOG.warn(
                        "WebDAV inbound '{}': the server did not answer properly while {} was handled ({}); no attempt "
                                + "is counted, this poll ends and the file is tried again on the next poll",
                        settings.name(),
                        entry.path(),
                        trouble.getCause().getMessage());
                break;
            }
        }
        return routed;
    }

    /** The held failure had no confirming download: take its count back, but keep saying so at ERROR. */
    private void reportUnconfirmed() {
        Entry entry = unresolvedTransient;
        WebdavConnectorException cause = unresolvedCause;
        undoUnresolvedTransient();
        int count = unconfirmedFailures.merge(entry.path(), 1, Integer::sum);
        if (count >= settings.maxAttempts()) {
            LOG.error(
                    "WebDAV inbound '{}': {} failed with a server error or timeout on {} polls in a row and no other "
                            + "download succeeded; it is not quarantined because the server may be at fault ({})",
                    settings.name(),
                    entry.path(),
                    count,
                    cause.getMessage());
        }
    }

    private boolean isCandidate(Entry entry) {
        String name = entry.name();
        for (String suffix : settings.ignoreSuffixes()) {
            if (name.endsWith(suffix)) {
                return false;
            }
        }
        if (name.endsWith(settings.markSuffix()) || name.endsWith(settings.failedSuffix())) {
            return false;
        }
        return !isBelowOrSame(entry.path(), settings.processedDirectory())
                && !isBelowOrSame(entry.path(), settings.failedDirectory());
    }

    private static boolean isBelowOrSame(String path, String directory) {
        if (directory == null) {
            return false;
        }
        return path.equals(directory) || path.startsWith(directory.endsWith("/") ? directory : directory + "/");
    }

    private void observe(Entry entry) {
        String signature = signature(entry);
        Observation previous = observed.get(entry.path());
        int polls = previous != null && previous.signature().equals(signature) ? previous.polls() + 1 : 1;
        observed.put(entry.path(), new Observation(signature, polls));
        if (previous != null && !previous.signature().equals(signature)) {
            // the file changed: it is not the one that failed before
            attempts.remove(entry.path());
            clearTransient(entry.path());
        }
    }

    private void clearTransient(String path) {
        transientFailures.remove(path);
        unconfirmedFailures.remove(path);
    }

    private static String signature(Entry entry) {
        // Weak comparison of entity tags (RFC 7232 2.3.2): Apache sends a weak tag (W/"x") while a file is younger than
        // a second and the same tag without W/ afterwards; that is the same file, not a replaced one.
        String etag = entry.etag() != null && entry.etag().startsWith("W/")
                ? entry.etag().substring(2)
                : entry.etag();
        return entry.size() + "@" + entry.modifiedTime() + "@" + etag;
    }

    /** Handles one stable file; returns whether it was routed and completed. */
    private boolean handle(Entry entry) {
        String path = entry.path();
        boolean fileReached = false;
        try {
            WebdavSession session = server.open();
            Entry current = session.stat(path);
            fileReached = true;
            if (current == null) {
                LOG.debug("WebDAV inbound '{}': {} is gone", settings.name(), path);
                observed.remove(path);
                return false;
            }
            if (!signature(current).equals(signature(entry))) {
                LOG.debug("WebDAV inbound '{}': {} changed since it was listed, waiting", settings.name(), path);
                observed.put(path, new Observation(signature(current), 1));
                return false;
            }
            dispatch(session, entry);
        } catch (EngineCallFailed failure) {
            // the engine's failure, whatever its type: the file's attempt, never the server's trouble
            return fileFailed(entry, failure.getCause());
        } catch (WebdavConnectorException e) {
            if (e.isTransient()) {
                if (!fileReached) {
                    // the server itself does not answer (listing worked, the stat of the file did not): no attempt
                    // is counted, the poll ends, the file is retried
                    throw new ServerTrouble(e);
                }
                return transientFileFailure(entry, e);
            }
            return fileFailed(entry, e);
        } catch (RuntimeException | StackOverflowError e) {
            return fileFailed(entry, e);
        }
        pending.put(path, entry);
        observed.remove(path);
        attempts.remove(path);
        clearTransient(path);
        return completeOne(entry);
    }

    /** Retries the completion of the files whose engine call succeeded earlier; returns how many are now done. */
    private int completePending() {
        int done = 0;
        for (Entry entry : List.copyOf(pending.values())) {
            if (completeOne(entry)) {
                done++;
            }
        }
        return done;
    }

    private boolean completeOne(Entry entry) {
        String path = entry.path();
        try {
            complete(server.open(), entry);
        } catch (RuntimeException e) {
            failed.incrementAndGet();
            LOG.error(
                    "WebDAV inbound '{}': the engine call for {} succeeded but the file could not be {}: {}. Only its "
                            + "completion is retried while the poller runs; after a restart it is processed again "
                            + "(at-least-once delivery)",
                    settings.name(),
                    path,
                    settings.completion() == WebdavInboundSettings.Completion.DELETE
                            ? "deleted"
                            : settings.completion() == WebdavInboundSettings.Completion.MOVE ? "moved" : "marked",
                    e.getMessage(),
                    e);
            return false;
        }
        pending.remove(path);
        processed.incrementAndGet();
        LOG.debug("WebDAV inbound '{}': handled {}", settings.name(), path);
        return true;
    }

    /**
     * A timeout or a 5xx while the file was read, after its stat worked: the server is up, so the poll goes on with
     * the next file. No attempt is counted until the same file has failed this way {@code maxAttempts} polls in a
     * row: a file that always hangs the server is then counted and quarantined like any failing file, instead of
     * blocking its folder forever.
     */
    private boolean transientFileFailure(Entry entry, WebdavConnectorException e) {
        if (unresolvedTransient != null) {
            // two files in a row fail transiently in one poll: the server is in trouble, not the files
            throw new ServerTrouble(e);
        }
        int count = transientFailures.merge(entry.path(), 1, Integer::sum);
        unresolvedTransient = entry;
        unresolvedCause = e;
        LOG.warn(
                "WebDAV inbound '{}': the server did not answer properly while {} was read ({}); no attempt is "
                        + "counted yet ({} of {} in a row), the file is tried again on the next poll",
                settings.name(),
                entry.path(),
                e.getMessage(),
                count,
                settings.maxAttempts());
        return false;
    }

    /** The transient failure of the earlier file stands: at max-attempts in a row it is failed and quarantined. */
    private void resolveTransient() {
        Entry entry = unresolvedTransient;
        WebdavConnectorException cause = unresolvedCause;
        unresolvedTransient = null;
        unresolvedCause = null;
        int count = transientFailures.getOrDefault(entry.path(), 0);
        if (count < settings.maxAttempts()) {
            return;
        }
        LOG.error(
                "WebDAV inbound '{}': {} failed transiently on {} polls in a row ({}); it is counted as failed and "
                        + "quarantined",
                settings.name(),
                entry.path(),
                count,
                cause.getMessage());
        failed.incrementAndGet();
        // the count stays until the quarantine worked: a failed move is tried again on the next poll
        quarantine(entry);
    }

    /** The server is in trouble: the failure raised for the earlier file of this poll is taken back. */
    private void undoUnresolvedTransient() {
        Entry entry = unresolvedTransient;
        if (entry == null) {
            return;
        }
        unresolvedTransient = null;
        unresolvedCause = null;
        transientFailures.computeIfPresent(entry.path(), (path, count) -> count <= 1 ? null : count - 1);
    }

    /** An exception of the engine call (start or correlate) of a file. */
    private static final class EngineCallFailed extends RuntimeException {

        private static final long serialVersionUID = 1L;

        EngineCallFailed(Throwable cause) {
            super("engine call failed", cause, false, false);
        }
    }

    /** The server or the network failed while one file was handled; ends the poll, counts no attempt. */
    private static final class ServerTrouble extends RuntimeException {

        private static final long serialVersionUID = 1L;

        ServerTrouble(WebdavConnectorException cause) {
            super("server trouble", cause, false, false);
        }
    }

    private boolean fileFailed(Entry entry, Throwable e) {
        if (e instanceof NoWaitingInstanceException) {
            parked.put(entry.path(), signature(entry));
            // not the file's fault: it stays, is offered again on every poll and never reaches maxAttempts
            if (waitingReported.add(entry.path())) {
                LOG.warn(
                        "WebDAV inbound '{}': no process instance waits for the message of {} yet; the file stays and "
                                + "is offered again on every poll (not counted towards max-attempts)",
                        settings.name(),
                        entry.path());
            }
            return false;
        }
        failed.incrementAndGet();
        int count = attempts.merge(entry.path(), 1, Integer::sum);
        LOG.error(
                "WebDAV inbound '{}': handling {} failed (attempt {} of {}): {}",
                settings.name(),
                entry.path(),
                count,
                settings.maxAttempts(),
                e.getMessage(),
                e);
        if (count >= settings.maxAttempts()) {
            quarantine(entry);
        }
        return false;
    }

    private void quarantine(Entry entry) {
        try {
            WebdavSession session = server.open();
            String target;
            if (settings.failedDirectory() != null) {
                target = moveToDirectory(session, entry, settings.failedDirectory());
            } else {
                target = uniqueName(session, entry.path(), settings.failedSuffix());
                session.move(entry.path(), target, false, false);
            }
            LOG.error(
                    "WebDAV inbound '{}': giving up on {} after {} failed attempts, quarantined as {}; fix the cause "
                            + "and move the file back to retry",
                    settings.name(),
                    entry.path(),
                    settings.maxAttempts(),
                    target);
            observed.remove(entry.path());
            attempts.remove(entry.path());
            clearTransient(entry.path());
        } catch (RuntimeException e) {
            LOG.error(
                    "WebDAV inbound '{}': cannot quarantine {}, it stays where it is: {}",
                    settings.name(),
                    entry.path(),
                    e.getMessage(),
                    e);
        }
    }

    /** Whether the file is still one for which no instance waits; any other outcome is left to its handling. */
    private boolean stillWaitingFor(Entry entry) {
        try {
            correlationTarget(businessKey(entry));
            return false;
        } catch (NoWaitingInstanceException e) {
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private void dispatch(WebdavSession session, Entry entry) {
        String businessKey = businessKey(entry);
        // decided before the file is downloaded: a file nobody waits for costs no transfer
        String target = correlationTarget(businessKey);
        Map<String, Object> variables = variables(session, entry);
        if (target != null) {
            engineCall(() -> runtimeService
                    .createMessageCorrelation(settings.messageName())
                    .processInstanceId(target)
                    .setVariables(variables)
                    .correlate());
        } else {
            engineCall(() ->
                    runtimeService.startProcessInstanceByKey(settings.processDefinitionKey(), businessKey, variables));
        }
    }

    /** Runs the engine call; whatever it throws is the file's failure (see {@link EngineCallFailed}). */
    private static void engineCall(Runnable call) {
        try {
            call.run();
        } catch (Throwable e) {
            if (e instanceof VirtualMachineError && !(e instanceof StackOverflowError)) {
                throw (VirtualMachineError) e;
            }
            throw new EngineCallFailed(e);
        }
    }

    /**
     * The instance a file is correlated to, or {@code null} when the file starts a process.
     *
     * @throws NoWaitingInstanceException when the file is for a message and no instance waits for it
     */
    private String correlationTarget(String businessKey) {
        String message = settings.messageName();
        String definition = settings.processDefinitionKey();
        boolean correlate = message != null;
        if (message != null && definition != null) {
            // both: a file with the business key of a running instance continues it, any other starts one
            correlate = runtimeService
                            .createProcessInstanceQuery()
                            .processDefinitionKey(definition)
                            .processInstanceBusinessKey(businessKey)
                            .active()
                            .count()
                    > 0;
        }
        if (correlate) {
            // A correlation must only ever reach a waiting instance: without a target the engine falls back to a
            // message START event of the same name, and a file meant for a waiting instance would start a process.
            // The waiting execution is looked up first and the message is correlated to its instance only.
            List<String> waiting = runtimeService
                    .createExecutionQuery()
                    .messageEventSubscriptionName(message)
                    .processInstanceBusinessKey(businessKey)
                    .list()
                    .stream()
                    .map(execution -> execution.getProcessInstanceId())
                    .distinct()
                    .toList();
            if (waiting.size() != 1) {
                if (waiting.isEmpty()) {
                    throw new NoWaitingInstanceException();
                }
                throw new WebdavConnectorException(
                        "More than one process instance with the file's business key waits for the message");
            }
            return waiting.get(0);
        }
        return null;
    }

    private String businessKey(Entry entry) {
        if (settings.businessKeyPattern() == null) {
            return entry.name();
        }
        Matcher matcher = settings.businessKeyPattern().matcher(entry.name());
        if (!matcher.find()) {
            throw new WebdavConnectorException("The file name does not match the businessKeyPattern");
        }
        return matcher.group(1);
    }

    private Map<String, Object> variables(WebdavSession session, Entry entry) {
        String prefix = settings.variablePrefix();
        Map<String, Object> variables = new HashMap<>();
        variables.put(prefix + "Server", text(server.name()));
        variables.put(prefix + "FileName", text(entry.name()));
        variables.put(prefix + "Path", text(entry.path()));
        variables.put(prefix + "Directory", text(WebdavPaths.parent(entry.path())));
        variables.put(prefix + "Size", entry.size());
        // written even without a value: a correlated instance must not keep the variable of an earlier file
        variables.put(
                prefix + "ModifiedTime",
                entry.modifiedTime() == null ? null : text(entry.modifiedTime().toString()));
        variables.put(prefix + "ETag", entry.etag() != null ? text(entry.etag()) : null);
        if (settings.content() == WebdavInboundSettings.Content.FILE) {
            long limit = settings.maxFileSize() == null ? Long.MAX_VALUE : settings.maxFileSize();
            GetResult download = session.get(entry.path(), limit, false);
            // the server served a download: the evidence that confirms a held failure of another file, and the end
            // of a run of failures of this one
            downloadAnswered = true;
            clearTransient(entry.path());
            String mimeType = URLConnection.guessContentTypeFromName(entry.name());
            variables.put(
                    prefix + "File",
                    Variables.fileValue(entry.name())
                            .file(download.content())
                            .mimeType(mimeType == null ? "application/octet-stream" : mimeType)
                            .create());
        }
        return variables;
    }

    /** A text as a variable value: a string up to the string-variable-limit, a JSON object value above it. */
    private Object text(String text) {
        int limit = registry.stringVariableLimit();
        if (text == null || text.length() <= limit) {
            return text;
        }
        return LongText.textValue(text, limit, registry.engineConfiguration());
    }

    /**
     * Completes a handled file, but only the file that was handled: a file that was replaced since (another
     * size, time or entity tag) is a new file, it is left in place and the next poll treats it as such; a file
     * that vanished is logged, not failed.
     */
    private void complete(WebdavSession session, Entry entry) {
        Entry current = session.stat(entry.path());
        if (current == null) {
            LOG.warn(
                    "WebDAV inbound '{}': {} was handled but is gone before it could be completed; nothing left to do",
                    settings.name(),
                    entry.path());
            return;
        }
        if (!signature(current).equals(signature(entry))) {
            leftBecauseChanged(entry);
            return;
        }
        switch (settings.completion()) {
            case DELETE -> {
                String etag = entry.etag();
                try {
                    session.delete(entry.path(), false, true, etag != null && !etag.startsWith("W/") ? etag : null);
                } catch (WebdavConnectorException e) {
                    if (e.getStatusCode() != 412) {
                        throw e;
                    }
                    leftBecauseChanged(entry);
                }
            }
            case MARK ->
                session.move(entry.path(), uniqueName(session, entry.path(), settings.markSuffix()), false, false);
            case MOVE -> moveToDirectory(session, entry, settings.processedDirectory());
        }
    }

    private void leftBecauseChanged(Entry entry) {
        LOG.warn(
                "WebDAV inbound '{}': {} was replaced after it was handled; the new file is left in place and handled "
                        + "on a later poll",
                settings.name(),
                entry.path());
    }

    private String moveToDirectory(WebdavSession session, Entry entry, String directory) {
        session.mkcol(directory, true);
        String target = uniqueName(session, WebdavPaths.join(directory, entry.name()), "");
        session.move(entry.path(), target, false, false);
        return target;
    }

    /**
     * {@code path + suffix}, or {@code path + "." + now + suffix} when that is taken, so nothing is
     * overwritten and a marked file still ends with its suffix.
     */
    private static String uniqueName(WebdavSession session, String path, String suffix) {
        String candidate = path + suffix;
        return session.exists(candidate) ? path + "." + System.currentTimeMillis() + suffix : candidate;
    }
}
