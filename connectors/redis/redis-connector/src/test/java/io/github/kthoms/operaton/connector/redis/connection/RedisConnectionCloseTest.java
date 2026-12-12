/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis.connection;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.redis.delivery.AfterCommitDispatcher;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.Test;

/** A connection that owns its dispatcher still closes its client when an Error of a failure handler ends the drain. */
class RedisConnectionCloseTest {

    @Test
    void theConnectionIsClosedAlthoughTheDrainThrewAnError() throws Exception {
        RedisConnection connection = new RedisConnection(
                RedisConnectionConfig.builder("main").host("localhost").port(1).build(), (description, failure) -> {});
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch never = new CountDownLatch(1);
        connection.dispatcher().submit(new AfterCommitDispatcher.Task() {
            @Override
            public void run() {
                running.countDown();
                try {
                    never.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }

            @Override
            public String description() {
                return "running";
            }

            @Override
            public void onAbandoned(RuntimeException reason) {}
        });
        running.await();
        connection.dispatcher().submit(new AfterCommitDispatcher.Task() {
            @Override
            public void run() {}

            @Override
            public String description() {
                return "queued";
            }

            @Override
            public void onAbandoned(RuntimeException reason) {
                throw new InternalError("handler broke");
            }
        });

        // the default dispatcher waits its default shutdown timeout (10 s) before it abandons the queued command
        assertThatThrownBy(connection::close).isInstanceOf(InternalError.class).hasMessage("handler broke");

        assertThatThrownBy(() -> connection.execute(commands -> commands.ping()))
                .hasMessageContaining("is closed");
    }
}
