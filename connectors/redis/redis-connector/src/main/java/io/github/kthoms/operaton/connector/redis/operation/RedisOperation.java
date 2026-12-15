/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis.operation;

/** The operations of the {@code redis} connector; the value of the {@code operation} parameter (any case). */
public enum RedisOperation {
    /** Reads a string key. Outputs {@code value} and {@code found}. */
    GET,
    /** Writes a string key, optionally with a TTL and only if absent/present. Output {@code applied}. */
    SET,
    /** Deletes a key. Output {@code deleted} (0 or 1). */
    DELETE,
    /** Adds {@code by} (default 1) to a counter; {@code ttlSeconds} starts a window on a key without expiry. Output {@code value}. */
    INCREMENT,
    /** Reads one hash field. Outputs {@code value} and {@code found}. */
    HGET,
    /** Reads a whole hash. Outputs {@code value} (a map) and {@code found}. */
    HGETALL,
    /** Writes hash fields. Output {@code created} (fields that did not exist). */
    HSET,
    /** Pushes to the head of a list. Output {@code length}. */
    LPUSH,
    /** Pushes to the tail of a list. Output {@code length}. */
    RPUSH,
    /** Pops from the head of a list. Outputs {@code value} and {@code found}. */
    LPOP,
    /** Pops from the tail of a list. Outputs {@code value} and {@code found}. */
    RPOP,
    /** Publishes to a pub/sub channel. After commit by default; {@code IMMEDIATE} outputs {@code receivers}. */
    PUBLISH,
    /** Appends an entry to a stream. After commit by default; {@code IMMEDIATE} outputs {@code id}. */
    XADD,
    /** Acquires a distributed lock with a lease. Outputs {@code acquired} and {@code token}. */
    LOCK,
    /**
     * Releases a lock held with the token. After commit by default (the lock is released only once the state it
     * protected is committed; a failure goes to the failure handler); {@code IMMEDIATE} outputs {@code released}.
     */
    UNLOCK;

    /**
     * Whether the operation changes something in Redis. A delegate refuses such an operation before the call when its
     * result might not fit a string variable and the engine cannot store a JSON object value, because a failure to
     * store the result after Redis applied the change would make every job retry repeat it (an increment or a push
     * twice). Reads are never refused.
     */
    public boolean changesRedis() {
        return switch (this) {
            case GET, HGET, HGETALL -> false;
            case SET, DELETE, INCREMENT, HSET, LPUSH, RPUSH, LPOP, RPOP, PUBLISH, XADD, LOCK, UNLOCK -> true;
        };
    }
}
