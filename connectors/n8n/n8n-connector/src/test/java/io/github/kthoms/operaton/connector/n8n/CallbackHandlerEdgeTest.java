/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.n8n;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.slf4j.LoggerFactory;

/** Round 3 edges of the callback handler: ambiguous correlation and the bounded replay memory. */
class CallbackHandlerEdgeTest {

    static final String SECRET = "callback-secret-0123456789abcdef0123";
    static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    @BeforeEach
    void deploy() {
        engine.manageDeployment(engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/callback.bpmn")
                .deploy());
    }

    private static N8nCallbackHandler handler(int remembered) {
        CallbackConfig config = new CallbackConfig();
        config.setSecret(SECRET);
        config.setAllowedMessages(Set.of("n8n-result"));
        config.setAllowedProcessDefinitions(Set.of("n8n-started-by-callback"));
        config.setRememberedSignatures(remembered);
        return new N8nCallbackHandler(engine.getRuntimeService(), config, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static N8nCallbackHandler.Response send(N8nCallbackHandler handler, String json) {
        String ts = Long.toString(NOW.getEpochSecond());
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        return handler.handle(ts, N8nCallbackHandler.signature(SECRET, ts, body), body);
    }

    @Test
    void twoWaitingInstancesWithTheSameBusinessKeyAreAnsweredAmbiguousAndNothingChanges() {
        engine.getRuntimeService().startProcessInstanceByKey("n8n-wait-for-result", "dup");
        engine.getRuntimeService().startProcessInstanceByKey("n8n-wait-for-result", "dup");

        var response = send(handler(10), "{\"messageName\":\"n8n-result\",\"businessKey\":\"dup\"}");

        assertThat(response.status()).isEqualTo(409);
        assertThat(response.body()).isEqualTo("{\"result\":\"ambiguous\"}");
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processDefinitionKey("n8n-wait-for-result")
                        .count())
                .isEqualTo(2);
    }

    @Test
    void noWaitingInstanceIsStillAnswered404() {
        var response = send(handler(10), "{\"messageName\":\"n8n-result\",\"businessKey\":\"nobody\"}");

        assertThat(response.status()).isEqualTo(404);
        assertThat(response.body()).isEqualTo("{\"result\":\"no_match\"}");
    }

    @Test
    void aFullMemoryOfInWindowSignaturesRefusesNewCallbacksAndNeverEvictsOne() {
        var handler = handler(1);
        String first = "{\"processDefinitionKey\":\"n8n-started-by-callback\",\"businessKey\":\"a\"}";
        String second = "{\"processDefinitionKey\":\"n8n-started-by-callback\",\"businessKey\":\"b\"}";

        assertThat(send(handler, first).body()).contains("started");
        var refused = send(handler, second);
        var replay = send(handler, first);

        assertThat(refused.status()).isEqualTo(503);
        assertThat(refused.body()).isEqualTo("{\"result\":\"busy\"}");
        assertThat(replay.status()).isEqualTo(200);
        assertThat(replay.body()).isEqualTo("{\"result\":\"duplicate\"}");
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceBusinessKey("a")
                        .count())
                .isEqualTo(1);
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceBusinessKey("b")
                        .count())
                .isZero();
    }

    @Test
    void anEntryIsReleasedForANewCallbackOnceItsTimestampLeftTheTolerance() {
        CallbackConfig config = new CallbackConfig();
        config.setSecret(SECRET);
        config.setAllowedProcessDefinitions(Set.of("n8n-started-by-callback"));
        config.setRememberedSignatures(1);
        config.setTimestampTolerance(java.time.Duration.ofMinutes(5));
        var clock = new MutableClock(NOW);
        var handler = new N8nCallbackHandler(engine.getRuntimeService(), config, clock);
        String first = "{\"processDefinitionKey\":\"n8n-started-by-callback\",\"businessKey\":\"a\"}";
        String second = "{\"processDefinitionKey\":\"n8n-started-by-callback\",\"businessKey\":\"b\"}";

        assertThat(send(handler, first).body()).contains("started");
        clock.now = NOW.plusSeconds(301);
        String ts = Long.toString(clock.now.getEpochSecond());
        byte[] body = second.getBytes(StandardCharsets.UTF_8);
        var accepted = handler.handle(ts, N8nCallbackHandler.signature(SECRET, ts, body), body);

        assertThat(accepted.body()).contains("started");
    }

    @Test
    void aConcurrentDuplicateOfARunningCallbackIsToldToRetryAndAFailedFirstAttemptIsReleased() throws Exception {
        engine.manageDeployment(engine.getRepositoryService()
                .createDeployment()
                .addModelInstance(
                        "blocking.bpmn",
                        Bpmn.createExecutableProcess("n8n-blocking")
                                .operatonHistoryTimeToLive(1)
                                .startEvent()
                                .serviceTask()
                                .operatonClass(BlockingDelegate.class.getName())
                                .endEvent()
                                .done())
                .deploy());
        CallbackConfig config = new CallbackConfig();
        config.setSecret(SECRET);
        config.setAllowedProcessDefinitions(Set.of("n8n-blocking"));
        var handler = new N8nCallbackHandler(engine.getRuntimeService(), config, Clock.fixed(NOW, ZoneOffset.UTC));
        String json = "{\"processDefinitionKey\":\"n8n-blocking\",\"businessKey\":\"k\"}";
        BlockingDelegate.entered = new CountDownLatch(1);
        BlockingDelegate.release = new CountDownLatch(1);
        BlockingDelegate.fail = true;

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Object> first = pool.submit(() -> {
                try {
                    return send(handler, json);
                } catch (RuntimeException e) {
                    return e;
                }
            });
            assertThat(BlockingDelegate.entered.await(10, TimeUnit.SECONDS)).isTrue();

            var concurrent = send(handler, json);
            assertThat(concurrent.status()).isEqualTo(503);
            assertThat(concurrent.body()).isEqualTo("{\"result\":\"in_progress\"}");

            BlockingDelegate.release.countDown();
            assertThat(first.get(10, TimeUnit.SECONDS)).isInstanceOf(RuntimeException.class);

            // the first attempt failed and released its signature: the retry runs and takes effect
            BlockingDelegate.fail = false;
            var retry = send(handler, json);
            assertThat(retry.status()).isEqualTo(200);
            assertThat(retry.body()).contains("started");
            assertThat(send(handler, json).body()).isEqualTo("{\"result\":\"duplicate\"}");
        } finally {
            BlockingDelegate.release.countDown();
            pool.shutdownNow();
        }
    }

    /** Blocks the first attempt until released, then fails or passes as told. */
    public static class BlockingDelegate implements JavaDelegate {
        static volatile CountDownLatch entered;
        static volatile CountDownLatch release;
        static volatile boolean fail;

        @Override
        public void execute(DelegateExecution execution) throws Exception {
            if (fail) {
                entered.countDown();
                if (!release.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("not released");
                }
                throw new IllegalStateException("the first attempt fails on purpose");
            }
        }
    }

    private static final class MutableClock extends Clock {
        volatile Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            throw new UnsupportedOperationException("not implemented: a fixed UTC test clock");
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @Test
    void aFieldNameWithCrAndLfNeverReachesTheLogAsARawLineBreak() {
        Logger logger = (Logger) LoggerFactory.getLogger(N8nCallbackHandler.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            N8nCallbackHandler.Response response =
                    send(handler(10), "{\"messageName\":\"n8n-result\",\"bad\\r\\nINJECTED\":1}");
            assertThat(response.status()).isEqualTo(400);
        } finally {
            logger.detachAppender(appender);
        }
        assertThat(appender.list).hasSize(1);
        String line = appender.list.get(0).getFormattedMessage();
        assertThat(line).contains("INJECTED").doesNotContain("\r").doesNotContain("\n");
    }
}
