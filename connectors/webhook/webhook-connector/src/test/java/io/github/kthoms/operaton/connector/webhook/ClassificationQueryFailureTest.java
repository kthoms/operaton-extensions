/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webhook;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import io.github.kthoms.operaton.connector.webhook.idempotency.InMemoryIdempotencyStore;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.RepositoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.slf4j.LoggerFactory;

/**
 * A failing classification query (the engine's database drops out while the handler asks what is deployed or what
 * waits) must not lose the original failure nor make {@code handle} throw: the sender still gets a response with an
 * errorId, and the log has the original failure with the query failure attached. Real engine; only the services are
 * wrapped so that their queries throw.
 */
class ClassificationQueryFailureTest {

    @RegisterExtension
    static ProcessEngineExtension engine =
            ProcessEngineExtension.builder().closeEngineAfterAllTests().build();

    private final ListAppender<ILoggingEvent> log = new ListAppender<>();
    private Logger handlerLogger;

    @BeforeEach
    void captureLog() {
        handlerLogger = (Logger) LoggerFactory.getLogger(WebhookHandler.class);
        log.start();
        handlerLogger.addAppender(log);
    }

    @AfterEach
    void releaseLog() {
        handlerLogger.detachAppender(log);
    }

    private static <T> T failing(Class<T> type, T real, String method, Supplier<RuntimeException> failure) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (p, m, a) -> {
            if (m.getName().equals(method)) {
                throw failure.get();
            }
            try {
                return m.invoke(real, a);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }));
    }

    private WebhookHandler handler(RuntimeService runtime, RepositoryService repository, WebhookRoute route) {
        return new WebhookHandler(
                runtime,
                repository,
                List.of(route),
                new InMemoryIdempotencyStore(),
                Duration.ofMinutes(5),
                Clock.systemUTC());
    }

    private static WebhookRoute startRoute() {
        return WebhookRoute.builder("ghost")
                .processDefinitionKey("does-not-exist")
                .allowUnauthenticated(true)
                .build();
    }

    private static WebhookRoute correlatingRoute() {
        return WebhookRoute.builder("corr")
                .messageName("nobody_waits_for_this")
                .businessKey("header:X-Key")
                .allowUnauthenticated(true)
                .build();
    }

    private static WebhookRoute messageStartRoute() {
        return WebhookRoute.builder("msg")
                .messageName("nobody_starts_on_this")
                .allowUnauthenticated(true)
                .build();
    }

    private static WebhookRequest request(String route) {
        return WebhookRequest.builder(route).header("X-Key", "k").body("x").build();
    }

    /** The original failure is logged at ERROR with the errorId, the query failure attached as suppressed. */
    private void assertOriginalLoggedWithSuppressed(WebhookResponse r) {
        assertThat(r.errorId()).isNotBlank();
        List<ILoggingEvent> withOriginal = log.list.stream()
                .filter(e -> e.getLevel() == Level.ERROR)
                .filter(e -> e.getFormattedMessage().contains(r.errorId()))
                .filter(e -> e.getThrowableProxy() instanceof ThrowableProxy)
                .toList();
        assertThat(withOriginal)
                .as("an ERROR log with the errorId and the failure")
                .isNotEmpty();
        Throwable logged = ((ThrowableProxy) withOriginal.get(0).getThrowableProxy()).getThrowable();
        assertThat(logged.getSuppressed())
                .as("the query failure is attached to the original")
                .anySatisfy(s -> assertThat(s.getMessage()).contains("classification"));
    }

    @Test
    void aFailingClassificationQueryStillYieldsAResponseWithAnErrorId() {
        WebhookHandler h = handler(
                engine.getProcessEngine().getRuntimeService(),
                failing(
                        RepositoryService.class,
                        engine.getProcessEngine().getRepositoryService(),
                        "createProcessDefinitionQuery",
                        () -> new ProcessEngineException("database down during classification")),
                startRoute());

        WebhookResponse r = h.handle(request("ghost"));

        assertThat(r.status()).isEqualTo(500);
        assertThat(r.errorId()).isNotBlank();
        assertOriginalLoggedWithSuppressed(r);
    }

    @Test
    void aNonEngineExceptionFromTheQueryIsHandledTheSame() {
        WebhookHandler h = handler(
                engine.getProcessEngine().getRuntimeService(),
                failing(
                        RepositoryService.class,
                        engine.getProcessEngine().getRepositoryService(),
                        "createProcessDefinitionQuery",
                        () -> new IllegalStateException("pool closed during classification")),
                startRoute());

        WebhookResponse r = h.handle(request("ghost"));

        assertThat(r.status()).isEqualTo(500);
        assertOriginalLoggedWithSuppressed(r);
    }

    @Test
    void aFailingWaitingExecutionsQueryOnTheMismatchPathStillYieldsAResponse() {
        WebhookHandler h = handler(
                failing(
                        RuntimeService.class,
                        engine.getProcessEngine().getRuntimeService(),
                        "createExecutionQuery",
                        () -> new ProcessEngineException("database down during classification")),
                engine.getProcessEngine().getRepositoryService(),
                correlatingRoute());

        WebhookResponse r = h.handle(request("corr"));

        assertThat(r.status()).isEqualTo(500);
        assertThat(r.code()).isEqualTo("engine_failure");
        assertOriginalLoggedWithSuppressed(r);
    }

    @Test
    void aFailingStartingDefinitionsQueryOnTheMismatchPathStillYieldsAResponse() {
        WebhookHandler h = handler(
                engine.getProcessEngine().getRuntimeService(),
                failing(
                        RepositoryService.class,
                        engine.getProcessEngine().getRepositoryService(),
                        "createProcessDefinitionQuery",
                        () -> new IllegalStateException("pool closed during classification")),
                messageStartRoute());

        WebhookResponse r = h.handle(request("msg"));

        assertThat(r.status()).isEqualTo(500);
        assertThat(r.code()).isEqualTo("engine_failure");
        assertOriginalLoggedWithSuppressed(r);
    }
}
