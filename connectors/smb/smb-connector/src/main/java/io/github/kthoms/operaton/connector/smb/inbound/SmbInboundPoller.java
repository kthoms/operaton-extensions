/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.smb.inbound;

import io.github.kthoms.operaton.connector.smb.SmbConnectorException;
import io.github.kthoms.operaton.connector.smb.SmbPaths;
import io.github.kthoms.operaton.connector.smb.SmbResults.Entry;
import io.github.kthoms.operaton.connector.smb.SmbResults.EntryType;
import io.github.kthoms.operaton.connector.smb.SmbResults.GetResult;
import io.github.kthoms.operaton.connector.smb.SmbResults.ListResult;
import io.github.kthoms.operaton.connector.smb.SmbServer;
import io.github.kthoms.operaton.connector.smb.SmbSession;
import io.github.kthoms.operaton.connector.smb.SmbSession.ListOptions;
import io.github.kthoms.operaton.connector.smb.internal.LongText;
import io.github.kthoms.operaton.connector.smb.internal.NameFilters;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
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
import org.operaton.bpm.engine.impl.MessageCorrelationBuilderImpl;
import org.operaton.bpm.engine.impl.ServiceImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.runtime.MessageCorrelationBuilder;
import org.operaton.bpm.engine.variable.Variables;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Watches a remote directory and, for each new matching file, starts a process instance or
 * correlates a message, according to the {@link SmbInboundSettings}.
 *
 * <p><b>Delivery is at-least-once.</b> A file is moved, deleted or marked only after the engine
 * call returned, so a crash between the two leads to a second process for the same file after the
 * restart. While the poller runs it remembers files whose engine call succeeded and retries only
 * their completion, never the engine call. Use the variables {@code <prefix>Path}, {@code
 * <prefix>Size} and {@code <prefix>ModifiedTime} (or the business key) to detect a duplicate.
 *
 * <p><b>Several nodes</b> may poll the same directory: before a file is dispatched the node creates {@code
 * <file>.claim} (an atomic create on the share) and skips files claimed by another node, so a file starts one
 * process. The claim is removed after completion or a failed dispatch; one left by a crashed node expires after
 * {@link SmbInboundSettings#claimTimeout() claimTimeout}. Delivery stays at-least-once: a takeover, or a crash
 * between the engine call and the completion, can lead to a second dispatch.
 *
 * <p><b>Half-written files</b> are not picked up: a file must have the same size and modification
 * time in {@link SmbInboundSettings#stablePolls() stablePolls} consecutive polls, is checked once
 * more right before it is read, and temporary upload names ({@link
 * SmbInboundSettings#ignoreSuffixes()}) are ignored. A writer that pauses for longer than the poll
 * interval defeats the check; have such writers upload under a temporary name and rename.
 *
 * <p><b>Failures</b>: a file whose engine call or download fails stays where it is and is retried
 * on the next poll. After {@link SmbInboundSettings#maxAttempts() maxAttempts} failures it is
 * quarantined (moved to {@code failedDirectory} or renamed with {@code failedSuffix}) and logged at
 * ERROR. An unreachable server fails the poll, which is logged at ERROR; polling continues.
 *
 * <p>Thread-safe: {@link #pollOnce()} calls are serialized. {@link #start()} runs it periodically
 * on one daemon thread; {@link #close()} stops it. The server is not owned and not closed.
 */
public final class SmbInboundPoller implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(SmbInboundPoller.class);

    /** Suffix of the claim file next to a file that a node is dispatching. */
    public static final String CLAIM_SUFFIX = ".claim";

    private final SmbServer server;
    private final SmbInboundSettings settings;
    private final RuntimeService runtimeService;
    private final int stringVariableLimit;
    private final String nodeId = java.util.UUID.randomUUID().toString();
    private final ReentrantLock pollLock = new ReentrantLock();
    private final AtomicBoolean started = new AtomicBoolean(false);
    private final AtomicLong processed = new AtomicLong();
    private final AtomicLong failed = new AtomicLong();

    // state of the stability check and of the failure handling; guarded by pollLock
    private final Map<String, Observation> observed = new HashMap<>();
    private final Map<String, Integer> attempts = new HashMap<>();
    private final Map<String, String> dispatched = new HashMap<>();

    private ScheduledExecutorService executor;

    /** What the last polls saw of a file. */
    private record Observation(String signature, int polls) {}

    /** A poller with the default {@code string-variable-limit} of 2000 characters. */
    public SmbInboundPoller(SmbServer server, SmbInboundSettings settings, RuntimeService runtimeService) {
        this(server, settings, runtimeService, LongText.DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param stringVariableLimit the longest text stored as a string variable, 1 to 4000 (2000 is the width of
     *     the engine's text column on Oracle, 4000 on the other databases); a longer file name or path is stored
     *     as a JSON object value (needs Spin JSON) and never refuses the file
     */
    public SmbInboundPoller(
            SmbServer server, SmbInboundSettings settings, RuntimeService runtimeService, int stringVariableLimit) {
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
        this.server = Objects.requireNonNull(server, "server");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.runtimeService = Objects.requireNonNull(runtimeService, "runtimeService");
    }

    /** Starts polling every {@link SmbInboundSettings#pollInterval()}, the first poll immediately. */
    public synchronized void start() {
        if (started.get()) {
            return;
        }
        verifyEngine();
        started.set(true);
        executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "operaton-smb-inbound-" + settings.name());
            thread.setDaemon(true);
            return thread;
        });
        executor.scheduleWithFixedDelay(
                this::pollScheduled, 0, settings.pollInterval().toMillis(), TimeUnit.MILLISECONDS);
        LOG.info(
                "SMB inbound poller '{}' started: server '{}', directory '{}', every {}",
                settings.name(),
                server.name(),
                settings.directory(),
                settings.pollInterval());
    }

    /**
     * Fails loudly, when the poller starts, if the engine's correlation builder cannot be restricted to waiting
     * executions: otherwise every correlated file would fail with a reason that hides the cause. Builds a correlation
     * builder without executing it.
     *
     * @throws IllegalStateException when the engine's builder is not the expected class
     */
    private void verifyEngine() {
        if (settings.messageName() != null) {
            executionsOnly(runtimeService.createMessageCorrelation(settings.messageName()));
        }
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
        LOG.info("SMB inbound poller '{}' stopped", settings.name());
    }

    private void pollScheduled() {
        try {
            pollOnce();
        } catch (RuntimeException e) {
            // the schedule must survive a server outage; the failure is reported at ERROR
            LOG.error(
                    "SMB inbound poll '{}' of '{}' on server '{}' failed: {}",
                    settings.name(),
                    settings.directory(),
                    server.name(),
                    e.getMessage(),
                    e);
        }
    }

    /**
     * Polls once: lists the directory, applies the stability check and handles the stable files.
     *
     * @return the number of files routed and completed successfully
     * @throws SmbConnectorException if the server cannot be reached or the directory cannot be read
     */
    public int pollOnce() {
        pollLock.lock();
        try (SmbSession session = server.open()) {
            return poll(session);
        } finally {
            pollLock.unlock();
        }
    }

    private int poll(SmbSession session) {
        Predicate<Entry> nameFilter = NameFilters.of(settings.glob(), settings.regex());
        // files the poller would discard anyway (marked, failed, temporary, claims, below the processed or failed
        // directory) must not use up the listing cap, or new files that sort after them are never seen
        ListResult listing = session.list(
                settings.directory(),
                new ListOptions(
                        entry -> nameFilter.test(entry) && isCandidate(entry),
                        entry -> !isWithin(entry.path(), settings.processedDirectory())
                                && !isWithin(entry.path(), settings.failedDirectory()),
                        settings.depth(),
                        EnumSet.of(EntryType.FILE),
                        Integer.MAX_VALUE));
        if (listing.truncated()) {
            LOG.warn(
                    "SMB inbound '{}': {} has more files than max-list-entries of server '{}'; the rest is not seen",
                    settings.name(),
                    settings.directory(),
                    server.name());
        }
        List<Entry> candidates = new ArrayList<>();
        Set<String> present = new HashSet<>();
        for (Entry entry : listing.entries()) {
            if (isCandidate(entry)) {
                candidates.add(entry);
                present.add(entry.path());
                observe(entry);
            }
        }
        observed.keySet().retainAll(present);
        attempts.keySet().retainAll(present);
        dispatched.keySet().retainAll(present);

        List<Entry> ready = candidates.stream()
                .filter(entry -> observed.get(entry.path()).polls() >= settings.stablePolls())
                .sorted(Comparator.comparing(
                                (Entry entry) -> entry.modifiedTime() == null ? Instant.EPOCH : entry.modifiedTime())
                        .thenComparing(Entry::path))
                .limit(settings.batchSize())
                .toList();
        int routed = 0;
        for (Entry entry : ready) {
            if (handle(session, entry)) {
                routed++;
            }
        }
        return routed;
    }

    private boolean isCandidate(Entry entry) {
        String name = entry.name();
        for (String suffix : settings.ignoreSuffixes()) {
            if (name.endsWith(suffix)) {
                return false;
            }
        }
        if (name.endsWith(settings.markSuffix())
                || name.endsWith(settings.failedSuffix())
                || name.endsWith(CLAIM_SUFFIX)) {
            return false;
        }
        return !isWithin(entry.path(), settings.processedDirectory())
                && !isWithin(entry.path(), settings.failedDirectory());
    }

    /** Whether {@code path} is {@code directory} or lies below it. */
    private static boolean isWithin(String path, String directory) {
        return directory != null && (path.equals(directory) || path.startsWith(directory + "/"));
    }

    private void observe(Entry entry) {
        String signature = signature(entry);
        Observation previous = observed.get(entry.path());
        int polls = previous != null && previous.signature().equals(signature) ? previous.polls() + 1 : 1;
        observed.put(entry.path(), new Observation(signature, polls));
        if (previous != null && !previous.signature().equals(signature)) {
            // the file changed: it is not the one that failed or was dispatched before
            attempts.remove(entry.path());
            dispatched.remove(entry.path());
        }
    }

    private static String signature(Entry entry) {
        return entry.size() + "@" + entry.modifiedTime();
    }

    /** Handles one stable file; returns whether it was routed and completed. */
    private boolean handle(SmbSession session, Entry entry) {
        String path = entry.path();
        String signature = signature(entry);
        try {
            if (signature.equals(dispatched.get(path))) {
                // dispatched by this node earlier and only the completion is retried: keep the claim alive
                if (!renewClaim(session, path)) {
                    return abandon(path);
                }
            } else {
                Entry current = session.stat(path);
                if (!signature(current).equals(signature)) {
                    LOG.debug("SMB inbound '{}': {} changed since it was listed, waiting", settings.name(), path);
                    observed.put(path, new Observation(signature(current), 1));
                    return false;
                }
                if (!claim(session, entry)) {
                    return false;
                }
                try {
                    dispatch(session, entry);
                } catch (RuntimeException e) {
                    release(session, path);
                    throw e;
                }
                dispatched.put(path, signature);
                if (!renewClaim(session, path)) {
                    return abandon(path);
                }
            }
        } catch (RuntimeException e) {
            return fileFailed(session, entry, e);
        }
        try {
            complete(session, entry);
        } catch (RuntimeException e) {
            failed.incrementAndGet();
            LOG.error(
                    "SMB inbound '{}': the engine call for {} succeeded but the file could not be {}: {}. It stays "
                            + "where it is and only its completion is retried while the poller runs; after a "
                            + "restart it would be processed again (at-least-once delivery)",
                    settings.name(),
                    path,
                    settings.completion() == SmbInboundSettings.Completion.DELETE
                            ? "deleted"
                            : settings.completion() == SmbInboundSettings.Completion.MOVE ? "moved" : "marked",
                    e.getMessage(),
                    e);
            return false;
        }
        observed.remove(path);
        attempts.remove(path);
        dispatched.remove(path);
        release(session, path);
        processed.incrementAndGet();
        LOG.debug("SMB inbound '{}': handled {}", settings.name(), path);
        return true;
    }

    private boolean fileFailed(SmbSession session, Entry entry, RuntimeException e) {
        failed.incrementAndGet();
        int count = attempts.merge(entry.path(), 1, Integer::sum);
        LOG.error(
                "SMB inbound '{}': handling {} failed (attempt {} of {}): {}",
                settings.name(),
                entry.path(),
                count,
                settings.maxAttempts(),
                e.getMessage(),
                e);
        if (count >= settings.maxAttempts()) {
            quarantine(session, entry);
        }
        return false;
    }

    private void quarantine(SmbSession session, Entry entry) {
        try {
            String target;
            if (settings.failedDirectory() != null) {
                target = moveToDirectory(session, entry, settings.failedDirectory());
            } else {
                target = uniqueName(session, entry.path(), settings.failedSuffix());
                session.move(entry.path(), target, false, false);
            }
            LOG.error(
                    "SMB inbound '{}': giving up on {} after {} failed attempts, quarantined as {}; fix the cause and "
                            + "move the file back to retry",
                    settings.name(),
                    entry.path(),
                    settings.maxAttempts(),
                    target);
            observed.remove(entry.path());
            attempts.remove(entry.path());
            release(session, entry.path());
        } catch (RuntimeException e) {
            LOG.error(
                    "SMB inbound '{}': cannot quarantine {}, it stays where it is: {}",
                    settings.name(),
                    entry.path(),
                    e.getMessage(),
                    e);
        }
    }

    /**
     * Claims a file before it is dispatched: the node that creates {@code <file>.claim} owns the file, so of several
     * nodes polling the same directory only one starts the process. A claim older than {@code claimTimeout} was left
     * by a node that died and is taken over.
     */
    private boolean claim(SmbSession session, Entry entry) {
        String claimPath = entry.path() + CLAIM_SUFFIX;
        byte[] owner = nodeId.getBytes(StandardCharsets.UTF_8);
        if (session.createIfAbsent(claimPath, owner)) {
            return true;
        }
        try {
            Instant created = session.stat(claimPath).modifiedTime();
            if (created != null && created.isBefore(Instant.now().minus(settings.claimTimeout()))) {
                LOG.warn(
                        "SMB inbound '{}': the claim on {} is older than {}, its node is gone; taking the file over",
                        settings.name(),
                        entry.path(),
                        settings.claimTimeout());
                session.delete(claimPath, false, true);
                return session.createIfAbsent(claimPath, owner);
            }
        } catch (SmbConnectorException e) {
            // the claim vanished between the two calls (its node finished the file) or cannot be read: not ours
            LOG.debug(
                    "SMB inbound '{}': cannot inspect the claim on {}: {}",
                    settings.name(),
                    entry.path(),
                    e.getMessage());
        }
        LOG.debug("SMB inbound '{}': {} is claimed by another node", settings.name(), entry.path());
        return false;
    }

    /**
     * Refreshes this node's claim on {@code path} so that it does not expire while the node still works on the file.
     *
     * @return {@code false} if the claim is gone or belongs to another node: the file was taken over
     */
    private boolean renewClaim(SmbSession session, String path) {
        String claimPath = path + CLAIM_SUFFIX;
        try {
            String owner = new String(session.get(claimPath, 1024, false).content(), StandardCharsets.UTF_8);
            if (!nodeId.equals(owner)) {
                return false;
            }
            session.put(claimPath, nodeId.getBytes(StandardCharsets.UTF_8), false, false, true);
            return true;
        } catch (SmbConnectorException e) {
            LOG.debug("SMB inbound '{}': claim on {} not renewable: {}", settings.name(), path, e.getMessage());
            return false;
        }
    }

    /** This node lost its claim: another node owns the file now. Forget it, so nothing is retried or logged forever. */
    private boolean abandon(String path) {
        LOG.warn(
                "SMB inbound '{}': the claim on {} was taken over by another node (this node was slower than "
                        + "claim-timeout {}); this node drops the file, which may therefore be processed twice "
                        + "(at-least-once delivery)",
                settings.name(),
                path,
                settings.claimTimeout());
        observed.remove(path);
        attempts.remove(path);
        dispatched.remove(path);
        return false;
    }

    private void release(SmbSession session, String path) {
        try {
            session.delete(path + CLAIM_SUFFIX, false, true);
        } catch (SmbConnectorException e) {
            LOG.warn(
                    "SMB inbound '{}': cannot remove the claim on {}, it expires after {}: {}",
                    settings.name(),
                    path,
                    settings.claimTimeout(),
                    e.getMessage());
        }
    }

    private void dispatch(SmbSession session, Entry entry) {
        String businessKey = businessKey(entry);
        Map<String, Object> variables = variables(session, entry);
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
            MessageCorrelationBuilder builder =
                    runtimeService.createMessageCorrelation(message).processInstanceBusinessKey(businessKey);
            // A correlation must only ever reach a waiting instance. Without this the engine falls back to a message
            // START event of the same name when no execution matches, and a file meant for a waiting instance would
            // start a process.
            executionsOnly(builder);
            builder.setVariables(variables).correlateWithResult();
        } else {
            runtimeService.startProcessInstanceByKey(definition, businessKey, variables);
        }
    }

    /**
     * Restricts the correlation to waiting executions. The public builder interface has no such switch; the
     * implementation class has it on every supported minor (2.0, 2.1, 2.2, covered by the tests of each).
     */
    private static void executionsOnly(MessageCorrelationBuilder builder) {
        if (!(builder instanceof MessageCorrelationBuilderImpl impl)) {
            throw new IllegalStateException(
                    "the engine's message correlation builder is a %s: only %s can be restricted to waiting executions, which correlating inbound settings need"
                            .formatted(builder.getClass().getName(), MessageCorrelationBuilderImpl.class.getName()));
        }
        impl.executionsOnly();
    }

    private String businessKey(Entry entry) {
        if (settings.businessKeyPattern() == null) {
            return entry.name();
        }
        Matcher matcher = settings.businessKeyPattern().matcher(entry.name());
        if (!matcher.find()) {
            throw new SmbConnectorException(
                    "The file name '" + entry.name() + "' does not match the businessKeyPattern '"
                            + settings.businessKeyPattern().pattern() + "'");
        }
        return matcher.group(1);
    }

    private Map<String, Object> variables(SmbSession session, Entry entry) {
        String prefix = settings.variablePrefix();
        Map<String, Object> variables = new HashMap<>();
        variables.put(prefix + "Server", text(server.name()));
        variables.put(prefix + "FileName", text(entry.name()));
        variables.put(prefix + "Path", text(entry.path()));
        variables.put(prefix + "Directory", text(SmbPaths.parentOf(entry.path())));
        variables.put(prefix + "Size", entry.size());
        if (entry.modifiedTime() != null) {
            variables.put(prefix + "ModifiedTime", text(entry.modifiedTime().toString()));
        }
        if (settings.content() == SmbInboundSettings.Content.FILE) {
            long limit = settings.maxFileSize() == null ? Long.MAX_VALUE : settings.maxFileSize();
            GetResult download = session.get(entry.path(), limit, false);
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
        if (text == null || text.length() <= stringVariableLimit) {
            return text;
        }
        return LongText.textValue(text, stringVariableLimit, engineConfiguration());
    }

    /**
     * The configuration of the engine behind the runtime service. The poller runs on its own thread, outside any
     * engine command, so the configuration is read by a command, and only for a text over the limit; it is needed to tell whether the engine can store
     * a JSON object value.
     */
    private ProcessEngineConfigurationImpl engineConfiguration() {
        if (!(runtimeService instanceof ServiceImpl service)) {
            throw new SmbConnectorException("SMB inbound '" + settings.name() + "': the runtime service is a "
                    + runtimeService.getClass().getName() + ", not an engine service: cannot find the engine's "
                    + "configuration to store a long file name or path as a JSON object value");
        }
        return service.getCommandExecutor().execute(commandContext -> Context.getProcessEngineConfiguration());
    }

    private void complete(SmbSession session, Entry entry) {
        switch (settings.completion()) {
            case DELETE -> session.delete(entry.path(), false, false);
            case MARK ->
                session.move(entry.path(), uniqueName(session, entry.path(), settings.markSuffix()), false, false);
            case MOVE -> moveToDirectory(session, entry, settings.processedDirectory());
        }
    }

    private String moveToDirectory(SmbSession session, Entry entry, String directory) {
        session.mkdir(directory, true);
        String target = uniqueName(session, SmbPaths.join(directory, entry.name()), "");
        session.move(entry.path(), target, false, false);
        return target;
    }

    /**
     * {@code path + suffix}, or {@code path + "." + now + suffix} when that is taken, so nothing is
     * overwritten and a marked file still ends with its suffix.
     */
    private static String uniqueName(SmbSession session, String path, String suffix) {
        String candidate = path + suffix;
        return session.exists(candidate) ? path + "." + System.currentTimeMillis() + suffix : candidate;
    }
}
