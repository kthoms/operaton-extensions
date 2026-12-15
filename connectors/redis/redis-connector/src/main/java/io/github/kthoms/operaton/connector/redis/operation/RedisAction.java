/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis.operation;

import io.github.kthoms.operaton.connector.redis.connection.RedisConnection;
import io.github.kthoms.operaton.connector.redis.connection.RedisConnections;
import io.github.kthoms.operaton.connector.redis.connection.RedisOperationException;
import io.github.kthoms.operaton.connector.redis.delivery.AfterCommitBatch;
import io.github.kthoms.operaton.connector.redis.delivery.AfterCommitDispatcher;
import io.github.kthoms.operaton.connector.redis.delivery.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.redis.delivery.DeliveryMode;
import io.github.kthoms.operaton.connector.redis.internal.Values;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.SetArgs;
import io.lettuce.core.XAddArgs;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Turns the parameters of a {@code redis} call (connector input parameters, or the input parameters of the service
 * task for the delegate) into a Redis command and runs it. Stateless and thread-safe. Values are UTF-8 text: a map,
 * list or bean is written as JSON.
 *
 * <table>
 *   <caption>Parameters</caption>
 *   <tr><td>{@code operation}</td><td>required, a {@link RedisOperation}</td></tr>
 *   <tr><td>{@code connection}</td><td>name of the connection; optional when there is a default</td></tr>
 *   <tr><td>{@code key}</td><td>the key (the list, hash, stream or lock); for {@code PUBLISH} use {@code channel}</td></tr>
 *   <tr><td>{@code value}</td><td>the value to write</td></tr>
 *   <tr><td>{@code values}</td><td>{@code LPUSH}/{@code RPUSH}: several values (instead of {@code value})</td></tr>
 *   <tr><td>{@code field}, {@code fields}</td><td>hash field, or a map of fields for {@code HSET} and {@code XADD}</td></tr>
 *   <tr><td>{@code ttlSeconds}</td><td>{@code SET}, {@code HSET}, {@code INCREMENT}: expiry in seconds</td></tr>
 *   <tr><td>{@code onlyIfAbsent}, {@code onlyIfPresent}</td><td>{@code SET}: condition</td></tr>
 *   <tr><td>{@code by}</td><td>{@code INCREMENT}: the amount, default 1</td></tr>
 *   <tr><td>{@code channel}</td><td>{@code PUBLISH}: the channel</td></tr>
 *   <tr><td>{@code maxLength}</td><td>{@code XADD}: trim the stream to about this many entries</td></tr>
 *   <tr><td>{@code processFields}</td><td>{@code XADD}: add the {@code operaton-*} fields, default false</td></tr>
 *   <tr><td>{@code deliveryMode}</td><td>{@code PUBLISH}, {@code XADD}, {@code UNLOCK}: {@code AFTER_COMMIT}
 *       (default) or {@code IMMEDIATE}</td></tr>
 *   <tr><td>{@code leaseSeconds}</td><td>{@code LOCK}: required, the lock expires after this</td></tr>
 *   <tr><td>{@code waitSeconds}</td><td>{@code LOCK}: how long to retry while it is held, default 0, at most
 *       {@value #MAX_WAIT_SECONDS}</td></tr>
 *   <tr><td>{@code token}</td><td>{@code LOCK}: the owner token (default: the process instance id, random outside a
 *       process); {@code UNLOCK}: required</td></tr>
 *   <tr><td>{@code failIfNotAcquired}</td><td>{@code LOCK}: default true; false returns {@code acquired=false}</td></tr>
 *   <tr><td>{@code failIfNotHeld}</td><td>{@code UNLOCK}: default true; false returns {@code released=false}
 *       ({@code IMMEDIATE} only, after commit a failure goes to the failure handler)</td></tr>
 * </table>
 */
public final class RedisAction {

    private static final Logger LOG = LoggerFactory.getLogger(RedisAction.class);

    public static final String OPERATION = "operation";
    public static final String CONNECTION = "connection";
    public static final String KEY = "key";
    public static final String VALUE = "value";
    public static final String VALUES = "values";
    public static final String FIELD = "field";
    public static final String FIELDS = "fields";
    public static final String TTL_SECONDS = "ttlSeconds";
    public static final String ONLY_IF_ABSENT = "onlyIfAbsent";
    public static final String ONLY_IF_PRESENT = "onlyIfPresent";
    public static final String BY = "by";
    public static final String CHANNEL = "channel";
    public static final String MAX_LENGTH = "maxLength";
    public static final String PROCESS_FIELDS = "processFields";
    public static final String DELIVERY_MODE = "deliveryMode";
    public static final String LEASE_SECONDS = "leaseSeconds";
    public static final String WAIT_SECONDS = "waitSeconds";
    public static final String TOKEN = "token";
    public static final String FAIL_IF_NOT_ACQUIRED = "failIfNotAcquired";
    public static final String FAIL_IF_NOT_HELD = "failIfNotHeld";

    /** All parameter names, in documentation order. */
    public static final List<String> PARAMETERS = List.of(
            OPERATION,
            CONNECTION,
            KEY,
            VALUE,
            VALUES,
            FIELD,
            FIELDS,
            TTL_SECONDS,
            ONLY_IF_ABSENT,
            ONLY_IF_PRESENT,
            BY,
            CHANNEL,
            MAX_LENGTH,
            PROCESS_FIELDS,
            DELIVERY_MODE,
            LEASE_SECONDS,
            WAIT_SECONDS,
            TOKEN,
            FAIL_IF_NOT_ACQUIRED,
            FAIL_IF_NOT_HELD);

    public static final String FIELD_PROCESS_INSTANCE_ID = "operaton-process-instance-id";
    public static final String FIELD_PROCESS_DEFINITION_ID = "operaton-process-definition-id";
    public static final String FIELD_BUSINESS_KEY = "operaton-business-key";
    public static final String FIELD_ACTIVITY_ID = "operaton-activity-id";

    /** The field {@code XADD} writes a single {@code value} to. */
    public static final String PAYLOAD_FIELD = "payload";

    /** The longest {@code waitSeconds} of a {@code LOCK}: the wait blocks a job thread inside the engine transaction. */
    public static final long MAX_WAIT_SECONDS = 60;

    /** How long a {@code LOCK} that has to wait sleeps between attempts. */
    static final Duration LOCK_RETRY_INTERVAL = Duration.ofMillis(50);

    // ARGV[1] amount, ARGV[2] ttl in ms (0 = none): the expiry is set when the key has none, atomically
    private static final String INCREMENT_SCRIPT = "local v = redis.call('INCRBY', KEYS[1], ARGV[1]) "
            + "if tonumber(ARGV[2]) > 0 and redis.call('PTTL', KEYS[1]) == -1 then "
            + "redis.call('PEXPIRE', KEYS[1], ARGV[2]) end return v";

    // ARGV[1] token, ARGV[2] lease in ms: takes a free lock, or renews the lease when the token already owns it
    // (re-entrant: the retry of a job whose transaction rolled back after the LOCK gets the lock it already holds)
    private static final String LOCK_SCRIPT = "local cur = redis.call('GET', KEYS[1]) "
            + "if not cur then redis.call('SET', KEYS[1], ARGV[1], 'PX', ARGV[2]) return 1 "
            + "elseif cur == ARGV[1] then redis.call('PEXPIRE', KEYS[1], ARGV[2]) return 1 "
            + "else return 0 end";

    // ARGV[1] ttl in seconds, then field/value pairs: the hash and its expiry in one atomic step
    private static final String HSET_EXPIRE_SCRIPT = "local n = 0 "
            + "for i = 2, #ARGV, 2 do n = n + redis.call('HSET', KEYS[1], ARGV[i], ARGV[i + 1]) end "
            + "redis.call('EXPIRE', KEYS[1], ARGV[1]) return n";

    // only the owner (the token) deletes the lock
    private static final String UNLOCK_SCRIPT =
            "if redis.call('GET', KEYS[1]) == ARGV[1] then " + "return redis.call('DEL', KEYS[1]) else return 0 end";

    private RedisAction() {}

    /**
     * Runs the operation.
     *
     * @param connections the configured connections
     * @param parameters the parameters, see the class documentation
     * @param execution the current execution for the process fields; {@code null} outside a process
     * @return the outputs (always {@code operation} and {@code connection}, plus those of the operation)
     * @throws IllegalArgumentException for a missing or malformed parameter or an unknown connection
     * @throws io.github.kthoms.operaton.connector.redis.connection.RedisOperationException when Redis fails
     * @throws LockNotAcquiredException when a {@code LOCK} could not be acquired and {@code failIfNotAcquired} is true
     */
    public static Map<String, Object> execute(
            RedisConnections connections, Map<String, Object> parameters, DelegateExecution execution) {
        Objects.requireNonNull(connections, "connections");
        RedisOperation operation = operation(parameters.get(OPERATION));
        RedisConnection connection = connections.get(Values.toText(parameters.get(CONNECTION)));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("operation", operation.name());
        result.put("connection", connection.name());
        switch (operation) {
            case GET -> {
                String key = required(parameters, KEY, operation);
                putValue(result, connection.execute(c -> c.get(key)));
            }
            case SET -> set(connection, parameters, result);
            case DELETE -> {
                String key = required(parameters, KEY, operation);
                result.put("deleted", connection.execute(c -> c.del(key)));
            }
            case INCREMENT -> increment(connection, parameters, result);
            case HGET -> {
                String key = required(parameters, KEY, operation);
                String field = required(parameters, FIELD, operation);
                putValue(result, connection.execute(c -> c.hget(key, field)));
            }
            case HGETALL -> {
                String key = required(parameters, KEY, operation);
                Map<String, String> hash = connection.execute(c -> c.hgetall(key));
                result.put("value", new LinkedHashMap<>(hash));
                result.put("found", !hash.isEmpty());
            }
            case HSET -> hset(connection, parameters, result);
            case LPUSH, RPUSH -> push(connection, operation, parameters, result);
            case LPOP -> {
                String key = required(parameters, KEY, operation);
                putValue(result, connection.execute(c -> c.lpop(key)));
            }
            case RPOP -> {
                String key = required(parameters, KEY, operation);
                putValue(result, connection.execute(c -> c.rpop(key)));
            }
            case PUBLISH -> publish(connection, parameters, execution, result);
            case XADD -> xadd(connection, parameters, execution, result);
            case LOCK -> lock(connection, parameters, execution, result);
            case UNLOCK -> unlock(connection, parameters, result);
        }
        return result;
    }

    /**
     * The length of the longest text a change returns, {@code 0} for a read (a read is never refused for it): the
     * connection name, the operation name, the delivery mode name, a stream entry id of an {@code IMMEDIATE} {@code XADD} ({@code <time>-<sequence>};
     * the sequence number is 64 bits wide, https://redis.io/docs/latest/develop/data-types/streams/, and the time part
     * is assumed to be as well: at most 20 digits each, 41 characters) and
     * the owner token of {@code LOCK}, which echoes the caller's text. {@code LPOP} and {@code RPOP} return the popped
     * element, which Redis has removed by then: it is bounded by what a list holds, not by the call, so they count as
     * unbounded ({@link Integer#MAX_VALUE}). The text values the call does not echo (a {@code value} that is written,
     * not returned) do not count.
     *
     * @throws IllegalArgumentException for a missing or unknown operation or an unknown connection
     */
    public static int longestChangeResult(
            RedisConnections connections, Map<String, Object> parameters, DelegateExecution execution) {
        Objects.requireNonNull(connections, "connections");
        RedisOperation operation = operation(parameters.get(OPERATION));
        if (!operation.changesRedis()) {
            return 0;
        }
        int longest = Math.max(
                connections
                        .get(Values.toText(parameters.get(CONNECTION)))
                        .name()
                        .length(),
                12);
        switch (operation) {
            case XADD -> {
                // only an IMMEDIATE XADD returns the entry id: after the commit nothing is returned
                if (deliveryMode(parameters.get(DELIVERY_MODE)) == DeliveryMode.IMMEDIATE) {
                    longest = Math.max(longest, 41);
                }
            }
            case LOCK -> {
                String token = Values.toText(parameters.get(TOKEN));
                longest = Math.max(
                        longest, (token == null || token.isBlank() ? defaultToken(execution) : token).length());
            }
            case LPOP, RPOP -> longest = Integer.MAX_VALUE;
            default -> {
                // the other changes return numbers and booleans
            }
        }
        return longest;
    }

    private static void putValue(Map<String, Object> result, String value) {
        result.put("value", value);
        result.put("found", value != null);
    }

    private static void set(RedisConnection connection, Map<String, Object> parameters, Map<String, Object> result) {
        String key = required(parameters, KEY, RedisOperation.SET);
        String value = requiredValue(parameters, RedisOperation.SET);
        long ttl = nonNegative(TTL_SECONDS, optionalLong(parameters, TTL_SECONDS, 0));
        boolean nx = bool(ONLY_IF_ABSENT, parameters.get(ONLY_IF_ABSENT), false);
        boolean xx = bool(ONLY_IF_PRESENT, parameters.get(ONLY_IF_PRESENT), false);
        if (nx && xx) {
            throw new IllegalArgumentException(
                    "Redis SET: '%s' and '%s' exclude each other".formatted(ONLY_IF_ABSENT, ONLY_IF_PRESENT));
        }
        SetArgs args = new SetArgs();
        if (ttl > 0) {
            args.ex(ttl);
        }
        if (nx) {
            args.nx();
        }
        if (xx) {
            args.xx();
        }
        String reply = connection.execute(c -> c.set(key, value, args));
        // SET with NX/XX replies null when the condition was not met
        result.put("applied", "OK".equals(reply));
    }

    private static void increment(
            RedisConnection connection, Map<String, Object> parameters, Map<String, Object> result) {
        String key = required(parameters, KEY, RedisOperation.INCREMENT);
        long by = optionalLong(parameters, BY, 1);
        long ttlMillis = millis(TTL_SECONDS, nonNegative(TTL_SECONDS, optionalLong(parameters, TTL_SECONDS, 0)));
        Long value = connection.execute(c -> c.eval(
                INCREMENT_SCRIPT,
                ScriptOutputType.INTEGER,
                new String[] {key},
                Long.toString(by),
                Long.toString(ttlMillis)));
        result.put("value", value);
    }

    private static void hset(RedisConnection connection, Map<String, Object> parameters, Map<String, Object> result) {
        String key = required(parameters, KEY, RedisOperation.HSET);
        Map<String, String> fields = fieldMap(parameters, RedisOperation.HSET, null);
        long ttl = nonNegative(TTL_SECONDS, optionalLong(parameters, TTL_SECONDS, 0));
        Long created;
        if (ttl > 0) {
            // one script: a failure between HSET and EXPIRE must not leave a hash that never expires
            List<String> args = new ArrayList<>();
            args.add(Long.toString(ttl));
            fields.forEach((field, value) -> {
                args.add(field);
                args.add(value);
            });
            String[] argv = args.toArray(String[]::new);
            created = connection.execute(
                    c -> c.eval(HSET_EXPIRE_SCRIPT, ScriptOutputType.INTEGER, new String[] {key}, argv));
        } else {
            created = connection.execute(c -> c.hset(key, fields));
        }
        result.put("created", created);
    }

    private static void push(
            RedisConnection connection,
            RedisOperation operation,
            Map<String, Object> parameters,
            Map<String, Object> result) {
        String key = required(parameters, KEY, operation);
        List<String> values = new ArrayList<>();
        Object many = parameters.get(VALUES);
        if (many != null) {
            if (!(many instanceof Iterable<?> iterable)) {
                throw new IllegalArgumentException(
                        "Redis %s: parameter '%s' must be a list".formatted(operation, VALUES));
            }
            iterable.forEach(v -> values.add(Objects.requireNonNull(
                    Values.toText(v), () -> "Redis %s: '%s' contains a null".formatted(operation, VALUES))));
        } else {
            values.add(requiredValue(parameters, operation));
        }
        String[] array = values.toArray(String[]::new);
        Long length =
                connection.execute(c -> operation == RedisOperation.LPUSH ? c.lpush(key, array) : c.rpush(key, array));
        result.put("length", length);
    }

    private static void publish(
            RedisConnection connection,
            Map<String, Object> parameters,
            DelegateExecution execution,
            Map<String, Object> result) {
        String channel = required(parameters, CHANNEL, RedisOperation.PUBLISH);
        String message = requiredValue(parameters, RedisOperation.PUBLISH);
        DeliveryMode mode = deliveryMode(parameters.get(DELIVERY_MODE));
        result.put("deliveryMode", mode.name());
        if (mode == DeliveryMode.IMMEDIATE) {
            result.put("receivers", connection.execute(c -> c.publish(channel, message)));
        } else {
            afterCommit(
                    connection,
                    "PUBLISH to channel '%s' on connection %s"
                            .formatted(channel, connection.config().describe()),
                    () -> connection.execute(c -> c.publish(channel, message)));
        }
    }

    private static void xadd(
            RedisConnection connection,
            Map<String, Object> parameters,
            DelegateExecution execution,
            Map<String, Object> result) {
        String key = required(parameters, KEY, RedisOperation.XADD);
        Map<String, String> fields = new LinkedHashMap<>();
        if (bool(PROCESS_FIELDS, parameters.get(PROCESS_FIELDS), false) && execution != null) {
            addIfPresent(fields, FIELD_PROCESS_INSTANCE_ID, execution.getProcessInstanceId());
            addIfPresent(fields, FIELD_PROCESS_DEFINITION_ID, execution.getProcessDefinitionId());
            addIfPresent(fields, FIELD_BUSINESS_KEY, execution.getProcessBusinessKey());
            addIfPresent(fields, FIELD_ACTIVITY_ID, execution.getCurrentActivityId());
        }
        fields.putAll(fieldMap(parameters, RedisOperation.XADD, PAYLOAD_FIELD));
        long maxLength = nonNegative(MAX_LENGTH, optionalLong(parameters, MAX_LENGTH, 0));
        XAddArgs args = maxLength > 0 ? new XAddArgs().maxlen(maxLength).approximateTrimming() : new XAddArgs();
        DeliveryMode mode = deliveryMode(parameters.get(DELIVERY_MODE));
        result.put("deliveryMode", mode.name());
        if (mode == DeliveryMode.IMMEDIATE) {
            result.put("id", connection.execute(c -> c.xadd(key, args, fields)));
        } else {
            afterCommit(
                    connection,
                    "XADD to stream '%s' on connection %s"
                            .formatted(key, connection.config().describe()),
                    () -> connection.execute(c -> c.xadd(key, args, fields)));
        }
    }

    private static void lock(
            RedisConnection connection,
            Map<String, Object> parameters,
            DelegateExecution execution,
            Map<String, Object> result) {
        String key = required(parameters, KEY, RedisOperation.LOCK);
        long lease = optionalLong(parameters, LEASE_SECONDS, 0);
        if (lease <= 0) {
            throw new IllegalArgumentException(
                    "Redis LOCK: parameter '%s' is required and must be positive: a lock without a lease is never released when its holder dies"
                            .formatted(LEASE_SECONDS));
        }
        long wait = optionalLong(parameters, WAIT_SECONDS, 0);
        if (wait < 0 || wait > MAX_WAIT_SECONDS) {
            throw new IllegalArgumentException(
                    "Redis LOCK: parameter '%s' must be between 0 and %d, got %d: the wait blocks a job thread inside the engine transaction"
                            .formatted(WAIT_SECONDS, MAX_WAIT_SECONDS, wait));
        }
        String token = Values.toText(parameters.get(TOKEN));
        if (token == null || token.isBlank()) {
            token = defaultToken(execution);
        }
        boolean fail = bool(FAIL_IF_NOT_ACQUIRED, parameters.get(FAIL_IF_NOT_ACQUIRED), true);
        String leaseMillis = Long.toString(millis(LEASE_SECONDS, lease));
        String owner = token;
        long deadline = System.nanoTime() + Duration.ofSeconds(wait).toNanos();
        boolean acquired;
        while (true) {
            Long reply = connection.execute(
                    c -> c.eval(LOCK_SCRIPT, ScriptOutputType.INTEGER, new String[] {key}, owner, leaseMillis));
            acquired = reply != null && reply == 1L;
            long remaining = deadline - System.nanoTime();
            if (acquired || remaining <= 0) {
                break;
            }
            try {
                Thread.sleep(Math.min(LOCK_RETRY_INTERVAL.toMillis(), Math.max(1, remaining / 1_000_000)));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new LockNotAcquiredException(
                        "Interrupted while waiting for the Redis lock '%s'".formatted(key), e);
            }
        }
        if (!acquired && fail) {
            throw new LockNotAcquiredException(
                    "The Redis lock '%s' on connection %s is held by someone else (waited %d s)"
                            .formatted(key, connection.config().describe(), wait),
                    null);
        }
        result.put("acquired", acquired);
        result.put("token", acquired ? owner : null);
    }

    private static void unlock(RedisConnection connection, Map<String, Object> parameters, Map<String, Object> result) {
        String key = required(parameters, KEY, RedisOperation.UNLOCK);
        String token = required(parameters, TOKEN, RedisOperation.UNLOCK);
        boolean fail = bool(FAIL_IF_NOT_HELD, parameters.get(FAIL_IF_NOT_HELD), true);
        DeliveryMode mode = deliveryMode(parameters.get(DELIVERY_MODE));
        result.put("deliveryMode", mode.name());
        if (mode == DeliveryMode.IMMEDIATE) {
            result.put("released", releaseLock(connection, key, token, fail));
        } else {
            // Released only once the state the lock protected is committed; a rollback keeps the lock for the retry.
            // Unlike
            // PUBLISH and XADD this runs inline in the COMMITTED listener, not on the sender threads: a release handed
            // to another thread could run after the next step of the same process instance re-acquired the lock (the
            // token is the instance id, so LOCK is re-entrant) and would delete that new lease.
            afterCommitInline(
                    connection,
                    "UNLOCK of '%s' on connection %s"
                            .formatted(key, connection.config().describe()),
                    () -> releaseLock(connection, key, token, fail));
        }
    }

    private static boolean releaseLock(RedisConnection connection, String key, String token, boolean fail) {
        Long deleted =
                connection.execute(c -> c.eval(UNLOCK_SCRIPT, ScriptOutputType.INTEGER, new String[] {key}, token));
        boolean released = deleted != null && deleted == 1L;
        if (!released && fail) {
            throw new LockNotHeldException(
                    "The Redis lock '%s' on connection %s is not held with this token: its lease expired or another owner holds it; the section it protected ran longer than the lease"
                            .formatted(key, connection.config().describe()));
        }
        return released;
    }

    /** The owner of a lock without an explicit token: stable across the retries of one process instance. */
    private static String defaultToken(DelegateExecution execution) {
        String instance = execution == null ? null : execution.getProcessInstanceId();
        return instance == null || instance.isBlank() ? UUID.randomUUID().toString() : instance;
    }

    private static long nonNegative(String name, long value) {
        if (value < 0) {
            throw new IllegalArgumentException(
                    "Redis: parameter '%s' must not be negative, got %d".formatted(name, value));
        }
        return value;
    }

    private static long millis(String name, long seconds) {
        try {
            return Math.multiplyExact(seconds, 1000L);
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException(
                    "Redis: parameter '%s' is too large, got %d seconds".formatted(name, seconds), e);
        }
    }

    /**
     * Queues the command for the sender threads of the connection's {@link AfterCommitDispatcher} when the current
     * engine transaction committed. The engine fires {@code COMMITTED} before it closes the command's database
     * connection: a command that waits for Redis in here would hold that connection (and the job thread) for as long
     * as Redis does not answer. A failed command goes to the failure handler's {@code onFailure} (on a sender thread),
     * a command that cannot be queued to its {@code onRejected} (on the committing thread). All the deliveries of a
     * transaction share one {@code COMMITTED} listener ({@link AfterCommitBatch}).
     */
    private static void afterCommit(RedisConnection connection, String description, Runnable command) {
        CommandContext commandContext = commandContext(description);
        DeliveryFailureHandler failureHandler = connection.failureHandler();
        AfterCommitBatch.add(
                commandContext,
                description,
                () -> {
                    try {
                        connection.dispatcher().submit(new AfterCommitSend(description, command, failureHandler));
                    } catch (RejectedExecutionException e) {
                        failureHandler.onRejected(
                                description,
                                new RedisOperationException(
                                        "%s was not queued for sending: the after-commit queue is full or closed"
                                                .formatted(description),
                                        e));
                    }
                },
                reason -> failureHandler.onRejected(
                        description, new RedisOperationException(reason.getMessage(), reason)));
    }

    /**
     * Runs the command in the {@code COMMITTED} listener itself, on the committing thread, which holds the engine's
     * database connection meanwhile (up to the connection's connect and command timeouts). Only for a command whose
     * order relative to the next step of the process matters ({@code UNLOCK}). It runs in order with the other
     * deliveries of the transaction ({@link AfterCommitBatch}), and a failure goes to the failure handler's
     * {@code onRejected} (the committing thread, where a {@code THROW} handler throws to the caller of the command;
     * the other deliveries of the transaction are still made first).
     */
    private static void afterCommitInline(RedisConnection connection, String description, Runnable command) {
        CommandContext commandContext = commandContext(description);
        AfterCommitBatch.add(
                commandContext,
                description,
                () -> {
                    try {
                        command.run();
                    } catch (RuntimeException e) {
                        connection.failureHandler().onRejected(description, e);
                    }
                },
                reason -> connection
                        .failureHandler()
                        .onRejected(description, new RedisOperationException(reason.getMessage(), reason)));
    }

    private static CommandContext commandContext(String description) {
        CommandContext commandContext;
        try {
            commandContext = Context.getCommandContext();
        } catch (IllegalStateException e) {
            throw noCommand(description, e);
        }
        if (commandContext == null) {
            throw noCommand(description, null);
        }
        return commandContext;
    }

    /** One queued after-commit command; carries what is needed to report it when it cannot be sent. */
    private record AfterCommitSend(String description, Runnable command, DeliveryFailureHandler failureHandler)
            implements AfterCommitDispatcher.Task {

        @Override
        public void run() {
            try {
                command.run();
            } catch (RuntimeException e) {
                report(e);
            }
        }

        @Override
        public void onAbandoned(RuntimeException reason) {
            report(reason);
        }

        private void report(RuntimeException failure) {
            try {
                failureHandler.onFailure(description, failure);
            } catch (RuntimeException | Error handlerFailure) {
                if (handlerFailure instanceof VirtualMachineError vme) {
                    // rethrown, not swallowed: on the abandon path the dispatcher logs it and close() rethrows it
                    // after the last abandoned message; on a sender thread the uncaught-exception handler prints it
                    throw vme;
                }
                // nobody is waiting on a sender thread: the failure of the handler itself must still be visible
                handlerFailure.addSuppressed(failure);
                LOG.error("The Redis failure handler failed for {}", description, handlerFailure);
            }
        }
    }

    private static IllegalStateException noCommand(String description, Throwable cause) {
        return new IllegalStateException(
                "Cannot run %s after commit: no engine command is active".formatted(description), cause);
    }

    private static Map<String, String> fieldMap(
            Map<String, Object> parameters, RedisOperation operation, String valueField) {
        Map<String, String> fields = new LinkedHashMap<>();
        Object explicit = parameters.get(FIELDS);
        if (explicit != null) {
            if (!(explicit instanceof Map<?, ?> map)) {
                throw new IllegalArgumentException("Redis %s: parameter '%s' must be a map, got %s"
                        .formatted(operation, FIELDS, explicit.getClass().getName()));
            }
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String name = Values.toText(entry.getKey());
                if (name == null || name.isBlank()) {
                    throw new IllegalArgumentException("Redis %s: field names must not be blank".formatted(operation));
                }
                String value = Values.toText(entry.getValue());
                if (value == null) {
                    throw new IllegalArgumentException("Redis %s: field '%s' has no value".formatted(operation, name));
                }
                fields.put(name, value);
            }
        } else if (valueField != null) {
            fields.put(valueField, requiredValue(parameters, operation));
        } else {
            fields.put(required(parameters, FIELD, operation), requiredValue(parameters, operation));
        }
        if (fields.isEmpty()) {
            throw new IllegalArgumentException("Redis %s: no fields given".formatted(operation));
        }
        return fields;
    }

    private static RedisOperation operation(Object raw) {
        String text = Values.toText(raw);
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("Redis: parameter '%s' is required; one of %s"
                    .formatted(OPERATION, List.of(RedisOperation.values())));
        }
        try {
            return RedisOperation.valueOf(text.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    "Redis: unknown operation '%s'; one of %s".formatted(text, List.of(RedisOperation.values())), e);
        }
    }

    private static DeliveryMode deliveryMode(Object raw) {
        String text = Values.toText(raw);
        if (text == null || text.isBlank()) {
            return DeliveryMode.AFTER_COMMIT;
        }
        try {
            return DeliveryMode.valueOf(text.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    "Redis: parameter '%s' must be AFTER_COMMIT or IMMEDIATE, got '%s'".formatted(DELIVERY_MODE, text),
                    e);
        }
    }

    private static String required(Map<String, Object> parameters, String name, RedisOperation operation) {
        String text = Values.toText(parameters.get(name));
        if (text == null || text.isEmpty()) {
            throw new IllegalArgumentException("Redis %s: parameter '%s' is required".formatted(operation, name));
        }
        return text;
    }

    private static String requiredValue(Map<String, Object> parameters, RedisOperation operation) {
        String text = Values.toText(parameters.get(VALUE));
        if (text == null) {
            throw new IllegalArgumentException(
                    "Redis %s: parameter '%s' is required (a null value is not stored)".formatted(operation, VALUE));
        }
        return text;
    }

    private static void addIfPresent(Map<String, String> fields, String name, String value) {
        if (value != null && !value.isEmpty()) {
            fields.put(name, value);
        }
    }

    private static long optionalLong(Map<String, Object> parameters, String name, long fallback) {
        Object raw = parameters.get(name);
        if (raw == null) {
            return fallback;
        }
        if (raw instanceof Number number) {
            try {
                return new BigDecimal(number.toString()).longValueExact();
            } catch (ArithmeticException | NumberFormatException e) {
                throw new IllegalArgumentException(
                        "Redis: parameter '%s' must be a whole number, got '%s'".formatted(name, raw), e);
            }
        }
        try {
            return Long.parseLong(raw.toString().trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(
                    "Redis: parameter '%s' must be a whole number, got '%s'".formatted(name, raw), e);
        }
    }

    private static boolean bool(String name, Object raw, boolean fallback) {
        if (raw == null) {
            return fallback;
        }
        if (raw instanceof Boolean b) {
            return b;
        }
        String text = raw.toString().trim();
        if (text.equalsIgnoreCase("true") || text.equalsIgnoreCase("false")) {
            return Boolean.parseBoolean(text);
        }
        throw new IllegalArgumentException(
                "Redis: parameter '%s' must be true or false, got '%s'".formatted(name, raw));
    }
}
