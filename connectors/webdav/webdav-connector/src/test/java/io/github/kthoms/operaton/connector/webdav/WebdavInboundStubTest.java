/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav;

import static io.github.kthoms.operaton.connector.webdav.StubWebdavServer.bareFileEntry;
import static io.github.kthoms.operaton.connector.webdav.StubWebdavServer.collectionEntry;
import static io.github.kthoms.operaton.connector.webdav.StubWebdavServer.fileEntry;
import static io.github.kthoms.operaton.connector.webdav.StubWebdavServer.multistatus;
import static io.github.kthoms.operaton.connector.webdav.StubWebdavServer.respond;
import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.kthoms.operaton.connector.webdav.inbound.WebdavInboundPoller;
import io.github.kthoms.operaton.connector.webdav.inbound.WebdavInboundSettings;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** The inbound poller against a stub of the real protocol for the answers a real server does not give on request. */
@Deployment(resources = "bpmn/inbound-processes.bpmn")
class WebdavInboundStubTest {

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    private static WebdavInboundSettings.Builder settings() {
        return WebdavInboundSettings.builder("stub")
                .directory("/in")
                .stablePolls(1)
                .completion(WebdavInboundSettings.Completion.DELETE)
                .content(WebdavInboundSettings.Content.METADATA);
    }

    @Test
    void aFileWithAnUnusableNameIsLeftOutOnEveryPollWithoutFailuresAndTheOthersAreHandled() {
        try (StubWebdavServer stub = new StubWebdavServer(exchange -> {
                    String path = exchange.getRequestURI().getPath();
                    if (exchange.getRequestMethod().equals("PROPFIND")) {
                        if (path.equals("/dav/in/")) {
                            multistatus(
                                    exchange,
                                    collectionEntry("/dav/in/")
                                            + fileEntry("/dav/in/ok.csv", 1)
                                            + fileEntry("/dav/in/forged%0Aline.csv", 1)
                                            + fileEntry("/dav/in/a%5Cb.csv", 1));
                        } else {
                            multistatus(exchange, fileEntry(path, 1));
                        }
                    } else {
                        respond(exchange, 204, null, "");
                    }
                });
                WebdavServerRegistry registry = new WebdavServerRegistry(Map.of("stub", stub.config()), "stub")) {
            WebdavInboundPoller poller = new WebdavInboundPoller(
                    registry,
                    "stub",
                    settings().processDefinitionKey("order-file").build(),
                    engine.getRuntimeService());

            assertThat(poller.pollOnce()).isEqualTo(1);
            assertThat(poller.pollOnce()).isEqualTo(1); // the stub still lists ok.csv: handled again, nothing else

            assertThat(poller.failedCount())
                    .as("a name that cannot be addressed is not a failure")
                    .isZero();
            assertThat(engine.getRuntimeService()
                            .createProcessInstanceQuery()
                            .processDefinitionKey("order-file")
                            .count())
                    .isEqualTo(2);
            assertThat(stub.requests())
                    .extracting(StubWebdavServer.Request::path)
                    .noneMatch(p -> p.contains("forged") || p.contains("%5C") || p.contains("a\\b"));
        }
    }

    @Test
    void aCorrelatedInstanceDoesNotKeepTheETagAndTimeOfAnEarlierFile() {
        try (StubWebdavServer stub = new StubWebdavServer(exchange -> {
                    String path = exchange.getRequestURI().getPath();
                    if (exchange.getRequestMethod().equals("PROPFIND")) {
                        if (path.equals("/dav/in/")) {
                            multistatus(exchange, collectionEntry("/dav/in/") + bareFileEntry("/dav/in/upd-1", 1));
                        } else {
                            multistatus(exchange, bareFileEntry(path, 1));
                        }
                    } else {
                        respond(exchange, 204, null, "");
                    }
                });
                WebdavServerRegistry registry = new WebdavServerRegistry(Map.of("stub", stub.config()), "stub")) {
            ProcessInstance instance = engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "order-waiting",
                            "upd-1",
                            Map.of("webdavETag", "\"etag-of-the-first-file\"", "webdavModifiedTime", "2026-01-01"));
            WebdavInboundPoller poller = new WebdavInboundPoller(
                    registry, "stub", settings().messageName("file-update").build(), engine.getRuntimeService());

            assertThat(poller.pollOnce()).isEqualTo(1);

            for (String name : new String[] {"webdavETag", "webdavModifiedTime"}) {
                HistoricVariableInstance variable = engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName(name)
                        .singleResult();
                assertThat(variable).as(name).isNotNull();
                assertThat(variable.getValue()).as(name).isNull();
            }
        }
    }

    @Test
    void filesNobodyWaitsForNeitherUseUpTheBatchNorAreDownloaded() {
        try (StubWebdavServer stub = new StubWebdavServer(exchange -> {
                    String path = exchange.getRequestURI().getPath();
                    switch (exchange.getRequestMethod()) {
                        case "PROPFIND" -> {
                            if (path.equals("/dav/in/")) {
                                multistatus(
                                        exchange,
                                        collectionEntry("/dav/in/")
                                                + fileEntry("/dav/in/a1.csv", 1)
                                                + fileEntry("/dav/in/a2.csv", 1)
                                                + fileEntry("/dav/in/a3.csv", 1)
                                                + fileEntry("/dav/in/z-take.csv", 1));
                            } else {
                                multistatus(exchange, fileEntry(path, 1));
                            }
                        }
                        case "GET" -> respond(exchange, 200, "text/plain", "x");
                        default -> respond(exchange, 204, null, "");
                    }
                });
                WebdavServerRegistry registry = new WebdavServerRegistry(Map.of("stub", stub.config()), "stub")) {
            WebdavInboundPoller poller = new WebdavInboundPoller(
                    registry,
                    "stub",
                    settings()
                            .processDefinitionKey(null)
                            .messageName("file-update")
                            .content(WebdavInboundSettings.Content.FILE)
                            .batchSize(2)
                            .build(),
                    engine.getRuntimeService());
            engine.getRuntimeService().startProcessInstanceByKey("order-waiting", "z-take.csv");

            assertThat(poller.pollOnce())
                    .as("a1 and a2 fill the batch, nobody waits")
                    .isZero();
            assertThat(poller.pollOnce())
                    .as("a1 and a2 are parked, so the batch reaches z-take.csv")
                    .isEqualTo(1);

            assertThat(poller.failedCount()).isZero();
            assertThat(stub.requests())
                    .filteredOn(r -> r.method().equals("GET"))
                    .extracting(StubWebdavServer.Request::path)
                    .containsExactly("/dav/in/z-take.csv");
        }
    }

    private static RuntimeService throwingOnce(String method, AtomicInteger calls, int throwOnCall, Throwable error) {
        RuntimeService real = engine.getRuntimeService();
        return (RuntimeService) Proxy.newProxyInstance(
                WebdavInboundStubTest.class.getClassLoader(),
                new Class<?>[] {RuntimeService.class},
                (proxy, m, args) -> {
                    if (m.getName().equals(method) && calls.incrementAndGet() == throwOnCall) {
                        throw error;
                    }
                    try {
                        return m.invoke(real, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    private static StubWebdavServer listing(String... names) {
        return new StubWebdavServer(exchange -> {
            String path = exchange.getRequestURI().getPath();
            switch (exchange.getRequestMethod()) {
                case "PROPFIND" -> {
                    if (path.equals("/dav/in/")) {
                        StringBuilder files = new StringBuilder(collectionEntry("/dav/in/"));
                        for (String name : names) {
                            files.append(fileEntry("/dav/in/" + name, 1));
                        }
                        multistatus(exchange, files.toString());
                    } else {
                        multistatus(exchange, fileEntry(path, 1));
                    }
                }
                case "GET" -> respond(exchange, 200, "text/plain", "x");
                default -> respond(exchange, 204, null, "");
            }
        });
    }

    @Test
    void aStackOverflowWhileAFileIsHandledIsAFailedAttemptOfThatFileAndThePollerGoesOn() {
        try (StubWebdavServer stub = listing("a.csv");
                WebdavServerRegistry registry = new WebdavServerRegistry(Map.of("stub", stub.config()), "stub")) {
            AtomicInteger calls = new AtomicInteger();
            WebdavInboundPoller poller = new WebdavInboundPoller(
                    registry,
                    "stub",
                    settings().processDefinitionKey("order-file").maxAttempts(5).build(),
                    throwingOnce("startProcessInstanceByKey", calls, 1, new StackOverflowError()));

            assertThat(poller.pollOnce()).isZero();
            assertThat(poller.failedCount()).isEqualTo(1);
            assertThat(poller.pollOnce()).as("the next poll handles the file").isEqualTo(1);
        }
    }

    @Test
    void aStackOverflowOutsideAFileHandlingIsLoggedAndTheScheduleKeepsPolling() {
        Logger logger = (Logger) org.slf4j.LoggerFactory.getLogger(WebdavInboundPoller.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try (StubWebdavServer stub = listing("late-1");
                WebdavServerRegistry registry = new WebdavServerRegistry(Map.of("stub", stub.config()), "stub")) {
            AtomicInteger calls = new AtomicInteger();
            // call 1: the file is looked up and parked; call 2 (the parked check of poll 2) overflows the stack
            WebdavInboundPoller poller = new WebdavInboundPoller(
                    registry,
                    "stub",
                    settings()
                            .processDefinitionKey(null)
                            .messageName("file-update")
                            .pollInterval(Duration.ofMillis(50))
                            .build(),
                    throwingOnce("createExecutionQuery", calls, 2, new StackOverflowError("test")));
            poller.start();
            try {
                Awaitility.await()
                        .atMost(Duration.ofSeconds(20))
                        .untilAsserted(() -> assertThat(appender.list)
                                .anyMatch(event -> event.getLevel() == Level.ERROR
                                        && event.getThrowableProxy() != null
                                        && event.getThrowableProxy()
                                                .getClassName()
                                                .equals("java.lang.StackOverflowError")));
                int before = calls.get();
                engine.getRuntimeService().startProcessInstanceByKey("order-waiting", "late-1");
                Awaitility.await()
                        .atMost(Duration.ofSeconds(20))
                        .untilAsserted(() -> assertThat(calls.get())
                                .as("polls go on after the error")
                                .isGreaterThan(before));
                Awaitility.await()
                        .atMost(Duration.ofSeconds(20))
                        .untilAsserted(() -> assertThat(engine.getRuntimeService()
                                        .createProcessInstanceQuery()
                                        .processDefinitionKey("order-waiting")
                                        .count())
                                .as("the file reached the waiting instance")
                                .isZero());
            } finally {
                poller.close();
            }
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void aTransientServerFailureWhileAFileIsReadCountsNoAttemptBelowMaxAttemptsAndTheNextFileIsTried() {
        AtomicBoolean healthy = new AtomicBoolean();
        try (StubWebdavServer stub = new StubWebdavServer(exchange -> {
                    String path = exchange.getRequestURI().getPath();
                    switch (exchange.getRequestMethod()) {
                        case "PROPFIND" -> {
                            if (path.equals("/dav/in/")) {
                                multistatus(
                                        exchange,
                                        collectionEntry("/dav/in/")
                                                + fileEntry("/dav/in/a.csv", 1)
                                                + fileEntry("/dav/in/b.csv", 1));
                            } else {
                                multistatus(exchange, fileEntry(path, 1));
                            }
                        }
                        case "GET" -> {
                            if (healthy.get()) {
                                respond(exchange, 200, "text/plain", "x");
                            } else {
                                respond(exchange, 503, null, "");
                            }
                        }
                        default -> respond(exchange, 204, null, "");
                    }
                });
                WebdavServerRegistry registry = new WebdavServerRegistry(Map.of("stub", stub.config()), "stub")) {
            WebdavInboundPoller poller = new WebdavInboundPoller(
                    registry,
                    "stub",
                    settings()
                            .processDefinitionKey("order-file")
                            .content(WebdavInboundSettings.Content.FILE)
                            .maxAttempts(5)
                            .build(),
                    engine.getRuntimeService());

            for (int i = 0; i < 3; i++) {
                assertThat(poller.pollOnce()).isZero();
            }

            assertThat(poller.failedCount())
                    .as("a 503 is the server's failure, not the file's")
                    .isZero();
            assertThat(stub.requests())
                    .as("nothing was moved, renamed or deleted; both files were tried on every poll")
                    .allSatisfy(r -> assertThat(r.method()).isIn("PROPFIND", "GET"))
                    .filteredOn(r -> r.method().equals("GET"))
                    .extracting(StubWebdavServer.Request::path)
                    .containsOnly("/dav/in/a.csv", "/dav/in/b.csv");

            healthy.set(true);

            assertThat(poller.pollOnce()).isEqualTo(2);
        }
    }

    @Test
    void aFileWhoseDownloadAlwaysTimesOutIsQuarantinedAfterMaxAttemptsAndTheNextFileIsStillHandled() {
        CountDownLatch release = new CountDownLatch(1);
        try (StubWebdavServer stub = new StubWebdavServer(exchange -> {
                    String path = exchange.getRequestURI().getPath();
                    switch (exchange.getRequestMethod()) {
                        case "PROPFIND" -> {
                            if (path.equals("/dav/in/")) {
                                multistatus(
                                        exchange,
                                        collectionEntry("/dav/in/")
                                                + fileEntry("/dav/in/a.csv", 1)
                                                + fileEntry("/dav/in/b.csv", 1));
                            } else {
                                multistatus(exchange, fileEntry(path, 1));
                            }
                        }
                        case "GET" -> {
                            if (path.equals("/dav/in/a.csv")) {
                                try {
                                    release.await(30, TimeUnit.SECONDS);
                                } catch (InterruptedException e) {
                                    Thread.currentThread().interrupt();
                                    return;
                                }
                            }
                            respond(exchange, 200, "text/plain", "x");
                        }
                        default -> respond(exchange, 204, null, "");
                    }
                });
                WebdavServerRegistry registry = serverWithRequestTimeout(stub, Duration.ofSeconds(1))) {
            try {
                WebdavInboundPoller poller = new WebdavInboundPoller(
                        registry,
                        "stub",
                        settings()
                                .processDefinitionKey("order-file")
                                .content(WebdavInboundSettings.Content.FILE)
                                .maxAttempts(3)
                                .build(),
                        engine.getRuntimeService());

                assertThat(poller.pollOnce())
                        .as("b.csv is handled although a.csv hangs")
                        .isEqualTo(1);
                assertThat(poller.failedCount())
                        .as("no attempt for the first timeouts")
                        .isZero();
                assertThat(poller.pollOnce()).isEqualTo(1);
                assertThat(poller.failedCount()).isZero();
                assertThat(poller.pollOnce()).isEqualTo(1);

                assertThat(poller.failedCount())
                        .as("the third timeout in a row is the file's failed attempt")
                        .isEqualTo(1);
                assertThat(stub.requests())
                        .as("a.csv is quarantined by a MOVE, b.csv is deleted after every start")
                        .anyMatch(r -> r.method().equals("MOVE") && r.path().equals("/dav/in/a.csv"))
                        .filteredOn(r -> r.method().equals("DELETE"))
                        .extracting(StubWebdavServer.Request::path)
                        .containsOnly("/dav/in/b.csv");
            } finally {
                release.countDown();
            }
        }
    }

    @Test
    void aWebdavExceptionWithStatus503FromTheEngineCallCountsAnAttemptOfTheFile() {
        try (StubWebdavServer stub = listing("a.csv");
                WebdavServerRegistry registry = new WebdavServerRegistry(Map.of("stub", stub.config()), "stub")) {
            AtomicInteger calls = new AtomicInteger();
            WebdavInboundPoller poller = new WebdavInboundPoller(
                    registry,
                    "stub",
                    settings().processDefinitionKey("order-file").maxAttempts(5).build(),
                    throwingOnce(
                            "startProcessInstanceByKey",
                            calls,
                            1,
                            new WebdavConnectorException("a delegate of the process failed", 503, null)));

            assertThat(poller.pollOnce()).isZero();
            assertThat(poller.failedCount())
                    .as("an exception of the engine call is the file's attempt, never server trouble")
                    .isEqualTo(1);
            assertThat(poller.pollOnce()).isEqualTo(1);
        }
    }

    @Test
    void aPartialOutageWhereEveryDownloadFailsQuarantinesNothingAndAllFilesAreRoutedWhenItEnds() {
        AtomicBoolean healthy = new AtomicBoolean();
        try (StubWebdavServer stub = new StubWebdavServer(exchange -> {
                    String path = exchange.getRequestURI().getPath();
                    switch (exchange.getRequestMethod()) {
                        case "PROPFIND" -> {
                            if (path.equals("/dav/in/")) {
                                multistatus(
                                        exchange,
                                        collectionEntry("/dav/in/")
                                                + fileEntry("/dav/in/a.csv", 1)
                                                + fileEntry("/dav/in/b.csv", 1)
                                                + fileEntry("/dav/in/c.csv", 1));
                            } else {
                                multistatus(exchange, fileEntry(path, 1));
                            }
                        }
                        case "GET" -> {
                            if (healthy.get()) {
                                respond(exchange, 200, "text/plain", "x");
                            } else {
                                respond(exchange, 503, null, "");
                            }
                        }
                        default -> respond(exchange, 204, null, "");
                    }
                });
                WebdavServerRegistry registry = new WebdavServerRegistry(Map.of("stub", stub.config()), "stub")) {
            WebdavInboundPoller poller = new WebdavInboundPoller(
                    registry,
                    "stub",
                    settings()
                            .processDefinitionKey("order-file")
                            .content(WebdavInboundSettings.Content.FILE)
                            .maxAttempts(3)
                            .build(),
                    engine.getRuntimeService());

            for (int i = 0; i < 5; i++) {
                assertThat(poller.pollOnce()).isZero();
            }

            assertThat(poller.failedCount()).isZero();
            assertThat(stub.requests())
                    .as("nothing quarantined, moved or deleted")
                    .allSatisfy(r -> assertThat(r.method()).isIn("PROPFIND", "GET"));

            healthy.set(true);

            assertThat(poller.pollOnce()).isEqualTo(3);
        }
    }

    private static StubWebdavServer twoFilesWhereTheFirstDownloadFails(
            AtomicBoolean secondStatOk, AtomicBoolean secondGetOk, AtomicInteger moveFailures) {
        return new StubWebdavServer(exchange -> {
            String path = exchange.getRequestURI().getPath();
            switch (exchange.getRequestMethod()) {
                case "PROPFIND" -> {
                    if (path.equals("/dav/in/")) {
                        multistatus(
                                exchange,
                                collectionEntry("/dav/in/")
                                        + fileEntry("/dav/in/a.csv", 1)
                                        + fileEntry("/dav/in/b.csv", 1));
                    } else if (path.equals("/dav/in/b.csv") && !secondStatOk.get()) {
                        respond(exchange, 503, null, "");
                    } else {
                        multistatus(exchange, fileEntry(path, 1));
                    }
                }
                case "GET" -> {
                    if (path.equals("/dav/in/b.csv") && secondGetOk.get()) {
                        respond(exchange, 200, "text/plain", "x");
                    } else {
                        respond(exchange, 503, null, "");
                    }
                }
                case "MOVE" -> {
                    if (moveFailures.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
                        respond(exchange, 503, null, "");
                    } else {
                        respond(exchange, 201, null, "");
                    }
                }
                default -> respond(exchange, 204, null, "");
            }
        });
    }

    private static long moves(StubWebdavServer stub) {
        return stub.requests().stream()
                .filter(r -> r.method().equals("MOVE") && r.path().equals("/dav/in/a.csv"))
                .count();
    }

    private static WebdavInboundPoller filePoller(WebdavServerRegistry registry, int maxAttempts) {
        return new WebdavInboundPoller(
                registry,
                "stub",
                settings()
                        .processDefinitionKey("order-file")
                        .content(WebdavInboundSettings.Content.FILE)
                        .maxAttempts(maxAttempts)
                        .build(),
                engine.getRuntimeService());
    }

    @Test
    void aLaterFileThatWasNotDownloadedDoesNotConfirmAHeldTransientFailure() {
        // b.csv is gone when it is looked at (stat answers 404), so no download proves the server serves files
        try (StubWebdavServer stub = new StubWebdavServer(exchange -> {
                    String path = exchange.getRequestURI().getPath();
                    switch (exchange.getRequestMethod()) {
                        case "PROPFIND" -> {
                            if (path.equals("/dav/in/")) {
                                multistatus(
                                        exchange,
                                        collectionEntry("/dav/in/")
                                                + fileEntry("/dav/in/a.csv", 1)
                                                + fileEntry("/dav/in/b.csv", 1));
                            } else if (path.equals("/dav/in/b.csv")) {
                                respond(exchange, 404, null, "");
                            } else {
                                multistatus(exchange, fileEntry(path, 1));
                            }
                        }
                        case "GET" -> respond(exchange, 503, null, "");
                        default -> respond(exchange, 204, null, "");
                    }
                });
                WebdavServerRegistry registry = new WebdavServerRegistry(Map.of("stub", stub.config()), "stub")) {
            WebdavInboundPoller poller = filePoller(registry, 2);

            for (int i = 0; i < 3; i++) {
                assertThat(poller.pollOnce()).isZero();
            }

            assertThat(poller.failedCount()).isZero();
            assertThat(moves(stub)).isZero();
        }
    }

    @Test
    void aLoneFileThatAlwaysTimesOutIsNeverQuarantinedButTheErrorIsLoggedAfterMaxAttempts() {
        Logger logger = (Logger) org.slf4j.LoggerFactory.getLogger(WebdavInboundPoller.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        CountDownLatch release = new CountDownLatch(1);
        try (StubWebdavServer stub = new StubWebdavServer(exchange -> {
                    String path = exchange.getRequestURI().getPath();
                    switch (exchange.getRequestMethod()) {
                        case "PROPFIND" -> {
                            if (path.equals("/dav/in/")) {
                                multistatus(exchange, collectionEntry("/dav/in/") + fileEntry("/dav/in/a.csv", 1));
                            } else {
                                multistatus(exchange, fileEntry(path, 1));
                            }
                        }
                        case "GET" -> {
                            try {
                                release.await(30, TimeUnit.SECONDS);
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                                return;
                            }
                            respond(exchange, 200, "text/plain", "x");
                        }
                        default -> respond(exchange, 204, null, "");
                    }
                });
                WebdavServerRegistry registry = serverWithRequestTimeout(stub, Duration.ofSeconds(1))) {
            try {
                WebdavInboundPoller poller = filePoller(registry, 2);

                assertThat(poller.pollOnce()).isZero();
                assertThat(appender.list).noneMatch(e -> e.getLevel() == Level.ERROR);
                assertThat(poller.pollOnce()).isZero();
                assertThat(poller.pollOnce()).isZero();

                assertThat(poller.failedCount()).isZero();
                assertThat(moves(stub)).as("no evidence, no quarantine").isZero();
                assertThat(appender.list)
                        .filteredOn(e -> e.getLevel() == Level.ERROR)
                        .extracting(ILoggingEvent::getFormattedMessage)
                        .hasSize(2)
                        .allSatisfy(m -> assertThat(m)
                                .contains("/in/a.csv")
                                .contains("not quarantined because the server may be at fault"));
            } finally {
                release.countDown();
            }
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void aHeldFailureFollowedByATransientStatFailureOfTheNextFileIsTakenBack() {
        AtomicBoolean secondStatOk = new AtomicBoolean();
        try (StubWebdavServer stub =
                        twoFilesWhereTheFirstDownloadFails(secondStatOk, new AtomicBoolean(true), new AtomicInteger());
                WebdavServerRegistry registry = new WebdavServerRegistry(Map.of("stub", stub.config()), "stub")) {
            WebdavInboundPoller poller = filePoller(registry, 2);

            for (int i = 0; i < 4; i++) {
                assertThat(poller.pollOnce()).isZero();
            }
            assertThat(moves(stub)).as("the undone polls count nothing").isZero();

            secondStatOk.set(true);

            assertThat(poller.pollOnce())
                    .as("b.csv is handled, a.csv failed once")
                    .isEqualTo(1);
            assertThat(moves(stub)).isZero();
            assertThat(poller.pollOnce()).isEqualTo(1);
            assertThat(moves(stub))
                    .as("quarantined at max-attempts, with evidence")
                    .isEqualTo(1);
            assertThat(poller.failedCount()).isEqualTo(1);
        }
    }

    @Test
    void aCountSurvivesAnUndonePollAndFinishesAtMaxAttemptsWithEvidence() {
        AtomicBoolean secondGetOk = new AtomicBoolean(true);
        try (StubWebdavServer stub =
                        twoFilesWhereTheFirstDownloadFails(new AtomicBoolean(true), secondGetOk, new AtomicInteger());
                WebdavServerRegistry registry = new WebdavServerRegistry(Map.of("stub", stub.config()), "stub")) {
            WebdavInboundPoller poller = filePoller(registry, 2);

            assertThat(poller.pollOnce())
                    .as("a.csv count 1, confirmed by b.csv")
                    .isEqualTo(1);
            secondGetOk.set(false);
            assertThat(poller.pollOnce()).as("outage: both fail, taken back").isZero();
            secondGetOk.set(true);
            assertThat(moves(stub)).isZero();

            assertThat(poller.pollOnce()).isEqualTo(1);

            assertThat(moves(stub)).as("count 2 = max-attempts").isEqualTo(1);
        }
    }

    @Test
    void aQuarantineMoveThatFailsIsTriedAgainOnTheNextPoll() {
        try (StubWebdavServer stub = twoFilesWhereTheFirstDownloadFails(
                        new AtomicBoolean(true), new AtomicBoolean(true), new AtomicInteger(1));
                WebdavServerRegistry registry = new WebdavServerRegistry(Map.of("stub", stub.config()), "stub")) {
            WebdavInboundPoller poller = filePoller(registry, 2);

            poller.pollOnce();
            poller.pollOnce();
            assertThat(moves(stub)).as("the first MOVE answered 503").isEqualTo(1);

            poller.pollOnce();

            assertThat(moves(stub)).as("the next poll moves again").isEqualTo(2);
            assertThat(poller.failedCount()).isEqualTo(2);
        }
    }

    @Test
    void aDownloadThatSucceededEarlierInThePollConfirmsALastFileThatAlwaysTimesOut() {
        CountDownLatch release = new CountDownLatch(1);
        try (StubWebdavServer stub = new StubWebdavServer(exchange -> {
                    String path = exchange.getRequestURI().getPath();
                    switch (exchange.getRequestMethod()) {
                        case "PROPFIND" -> {
                            if (path.equals("/dav/in/")) {
                                multistatus(
                                        exchange,
                                        collectionEntry("/dav/in/")
                                                + fileEntry("/dav/in/a.csv", 1)
                                                + fileEntry("/dav/in/z.csv", 1));
                            } else {
                                multistatus(exchange, fileEntry(path, 1));
                            }
                        }
                        case "GET" -> {
                            if (path.equals("/dav/in/z.csv")) {
                                try {
                                    release.await(30, TimeUnit.SECONDS);
                                } catch (InterruptedException e) {
                                    Thread.currentThread().interrupt();
                                    return;
                                }
                            }
                            respond(exchange, 200, "text/plain", "x");
                        }
                        default -> respond(exchange, 204, null, "");
                    }
                });
                WebdavServerRegistry registry = serverWithRequestTimeout(stub, Duration.ofSeconds(1))) {
            try {
                WebdavInboundPoller poller = filePoller(registry, 2);

                assertThat(poller.pollOnce())
                        .as("a.csv is handled, z.csv failed once")
                        .isEqualTo(1);
                assertThat(poller.failedCount()).isZero();
                assertThat(poller.pollOnce()).isEqualTo(1);

                assertThat(poller.failedCount())
                        .as("z.csv is quarantined at max-attempts")
                        .isEqualTo(1);
                assertThat(stub.requests())
                        .filteredOn(r -> r.method().equals("MOVE"))
                        .extracting(StubWebdavServer.Request::path)
                        .containsExactly("/dav/in/z.csv");
            } finally {
                release.countDown();
            }
        }
    }

    private static WebdavServerRegistry serverWithRequestTimeout(StubWebdavServer stub, Duration timeout) {
        WebdavServerConfig config = stub.config();
        config.setRequestTimeout(timeout);
        return new WebdavServerRegistry(Map.of("stub", config), "stub");
    }

    private static String etagEntry(String href, String etag) {
        return "<d:response><d:href>" + href + "</d:href><d:propstat><d:prop><d:resourcetype/>"
                + "<d:getcontentlength>1</d:getcontentlength>"
                + "<d:getlastmodified>Thu, 24 Dec 2026 10:00:00 GMT</d:getlastmodified>"
                + "<d:getetag>" + etag + "</d:getetag></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat>"
                + "</d:response>";
    }

    @Test
    void aWeakTagThatTurnsStrongWhenTheFileGetsOlderIsTheSameFileAndIsCompletedOnce() {
        // Apache sends W/"x" for a file written within the last second and "x" later; the file did not change
        try (StubWebdavServer stub = new StubWebdavServer(exchange -> {
                    String path = exchange.getRequestURI().getPath();
                    switch (exchange.getRequestMethod()) {
                        case "PROPFIND" -> {
                            if (path.equals("/dav/in/")) {
                                multistatus(
                                        exchange,
                                        collectionEntry("/dav/in/") + etagEntry("/dav/in/a.csv", "W/\"1-abc\""));
                            } else {
                                multistatus(exchange, etagEntry(path, "\"1-abc\""));
                            }
                        }
                        default -> respond(exchange, 204, null, "");
                    }
                });
                WebdavServerRegistry registry = new WebdavServerRegistry(Map.of("stub", stub.config()), "stub")) {
            WebdavInboundPoller poller = new WebdavInboundPoller(
                    registry,
                    "stub",
                    settings().processDefinitionKey("order-file").build(),
                    engine.getRuntimeService());

            assertThat(poller.pollOnce()).isEqualTo(1);

            assertThat(stub.requests()).anyMatch(r -> r.method().equals("DELETE"));
            assertThat(engine.getRuntimeService()
                            .createProcessInstanceQuery()
                            .processDefinitionKey("order-file")
                            .count())
                    .isEqualTo(1);
        }
    }
}
