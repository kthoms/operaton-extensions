/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis.operation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The split between reading and changing Redis decides which delegate call is refused before it is made when the
 * engine cannot store a JSON object value. Every operation is classified here, so a new one fails this test until
 * someone decides which side it is on.
 */
class RedisOperationClassificationTest {

    private static final Map<RedisOperation, Boolean> CHANGES = new EnumMap<>(RedisOperation.class);

    static {
        CHANGES.put(RedisOperation.GET, false);
        CHANGES.put(RedisOperation.SET, true);
        CHANGES.put(RedisOperation.DELETE, true);
        CHANGES.put(RedisOperation.INCREMENT, true);
        CHANGES.put(RedisOperation.HGET, false);
        CHANGES.put(RedisOperation.HGETALL, false);
        CHANGES.put(RedisOperation.HSET, true);
        CHANGES.put(RedisOperation.LPUSH, true);
        CHANGES.put(RedisOperation.RPUSH, true);
        // a pop removes the element it returns: a failure to store it afterwards loses it
        CHANGES.put(RedisOperation.LPOP, true);
        CHANGES.put(RedisOperation.RPOP, true);
        CHANGES.put(RedisOperation.PUBLISH, true);
        CHANGES.put(RedisOperation.XADD, true);
        CHANGES.put(RedisOperation.LOCK, true);
        CHANGES.put(RedisOperation.UNLOCK, true);
    }

    @Test
    void everyOperationIsClassified() {
        assertThat(CHANGES.keySet()).containsExactlyInAnyOrder(RedisOperation.values());
    }

    @ParameterizedTest
    @EnumSource(RedisOperation.class)
    void anOperationChangesExactlyWhenTheTableSaysSo(RedisOperation operation) {
        assertThat(operation.changesRedis()).as(operation.name()).isEqualTo(CHANGES.get(operation));
    }
}
